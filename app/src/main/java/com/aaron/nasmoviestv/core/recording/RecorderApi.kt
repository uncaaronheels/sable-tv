package com.aaron.nasmoviestv.core.recording

import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.IsoInstant
import com.aaron.nasmoviestv.core.livetv.ResolvedPlaylist
import fi.iki.elonen.NanoHTTPD
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant

/**
 * The recorder pairing API, wire-compatible with the iOS app's RecorderClient (RecorderAPI.swift):
 * POST /api/v1/pair {code, deviceName} → {token, serverName}; everything else needs "Authorization: Bearer <token>".
 * GET status|overview, POST rules[?dryRun=1], DELETE rules/{id} | jobs/{id} | recorded/{id}[?deleteFile=1],
 * PUT settings, PUT playlists. Errors are {"error": "..."}. Dates are ISO-8601 without fractions.
 *
 * Port: the README documents 8765; the iOS code's RecorderAPI.defaultPort is 52180 (used when the user types an
 * address without a port). The Shield listens on BOTH so either works.
 */
object RecorderApi {
    const val PORT = 8765
    const val IOS_DEFAULT_PORT = 52180
    const val VERSION = 1

    @Serializable data class PairRequest(val code: String, val deviceName: String)
    @Serializable data class PairResponse(val token: String, val serverName: String)
    @Serializable data class Storage(val total: Long, val free: Long)

    /** Same raw values as iOS. The Shield's own USB drive is reported as "macFolder" (a local folder) because the iPhone
     *  app only knows these four values (an unknown value would make its whole response fail to decode). */
    @Serializable
    enum class Destination {
        @SerialName("nas") NAS, @SerialName("mountedNAS") MOUNTED_NAS, @SerialName("macFolder") LOCAL_FOLDER, @SerialName("notSet") NOT_SET
    }

    @Serializable
    data class Status(
        val serverName: String, val apiVersion: Int = VERSION, val recordingNow: Int, val upcoming: Int, val channelCount: Int,
        val lastGuideRefresh: IsoInstant? = null, val settings: RecorderSettings, val storage: Storage? = null, val destination: Destination? = null,
    )

    @Serializable
    data class Overview(
        val upcoming: List<RecordingJob>, val recorded: List<RecordedItem>, val rules: List<RecordingRule>, val conflicts: List<RecordingConflict>,
        val settings: RecorderSettings, val storage: Storage? = null, val destination: Destination? = null,
    )

    @Serializable data class ScheduleResponse(val rule: RecordingRule, val jobs: List<RecordingJob>, val conflictsWith: List<RecordingJob>)
    @Serializable data class PlaylistSync(val playlists: List<ResolvedPlaylist>)
}

class ScheduleException(message: String) : Exception(message)

/** What the API needs from the recording engine. */
interface RecorderBackend {
    fun status(): RecorderApi.Status
    fun overview(): RecorderApi.Overview
    fun addRule(rule: RecordingRule, dryRun: Boolean): RecorderApi.ScheduleResponse
    fun removeRule(id: String): Boolean
    fun cancelJob(id: String): Boolean
    fun deleteRecorded(id: String, deleteFile: Boolean): Boolean
    fun updateSettings(settings: RecorderSettings)
    fun syncPlaylists(playlists: List<ResolvedPlaylist>)
}

/** 6-digit pairing codes and device tokens (PairingManager in RecorderAPI.swift), persisted to a private JSON file. */
class PairingManager(private val file: File?, private val now: () -> Instant = Instant::now) {
    @Serializable data class Device(val name: String, val token: String, val pairedAt: IsoInstant, val lastSeen: IsoInstant? = null,
                                    val tokenHashed: Boolean = false)
    class WrongCode : Exception(); class LockedOut : Exception()

    private val random = SecureRandom()
    private val lock = Any()
    private var devices = mutableListOf<Device>()
    private var code = ""
    private var codeCreated = Instant.EPOCH
    private val failures = mutableListOf<Instant>()
    var codeLifetimeSeconds = 15 * 60L
    var maxFailures = 5
    var lockoutSeconds = 60L

    init {
        file?.takeIf { it.exists() }?.let { f ->
            runCatching {
                val loaded = AppJson.decodeFromString(ListSerializer(Device.serializer()), f.readText())
                devices = loaded.map { if (it.tokenHashed) it else it.copy(token = hash(it.token), tokenHashed = true) }.toMutableList()
                if (loaded.any { !it.tokenHashed }) save(devices)
            }
        }
        regenerateCode()
    }

    fun regenerateCode() = synchronized(lock) { code = "%06d".format(random.nextInt(1_000_000)); codeCreated = now() }

    val currentCode: String
        get() = synchronized(lock) {
            if (now().epochSecond - codeCreated.epochSecond > codeLifetimeSeconds) regenerateCode()
            code
        }

    fun pair(attempt: String, deviceName: String): String {
        currentCode
        synchronized(lock) {
            val t = now()
            failures.removeAll { t.epochSecond - it.epochSecond >= lockoutSeconds }
            if (failures.size >= maxFailures) throw LockedOut()
            val clean = attempt.filterNot(Char::isWhitespace)
            if (!clean.matches(Regex("[0-9]{6}")) || !constantTimeEquals(clean, code)) { failures += t; throw WrongCode() }
            val bytes = ByteArray(32).also { random.nextBytes(it) }
            val token = bytes.joinToString("") { "%02x".format(it) }
            val name = deviceName.take(60)
            val next = (devices.filterNot { it.name == name } + Device(name, hash(token), t, t, tokenHashed = true)).toMutableList()
            save(next)
            devices = next
            code = "%06d".format(random.nextInt(1_000_000)); codeCreated = t
            return token
        }
    }

    fun authorize(header: String?): Device? {
        if (header == null || !header.startsWith("Bearer ")) return null
        val token = header.substring(7).trim()
        if (token.length != 64) return null
        val digest = hash(token)
        synchronized(lock) {
            val i = devices.indexOfFirst { constantTimeEquals(it.token, digest) }
            if (i < 0) return null
            devices[i] = devices[i].copy(lastSeen = now())
            return devices[i]
        }
    }

    val pairedDevices: List<Device> get() = synchronized(lock) { devices.toList() }
    fun unpair(name: String) = synchronized(lock) {
        val next = devices.filterNot { it.name == name }.toMutableList()
        save(next)
        devices = next
    }

    private fun save(values: List<Device>) {
        val f = file ?: return
        val temp = File(f.parentFile, "${f.name}.tmp")
        try {
            FileOutputStream(temp).use { out ->
                out.write(AppJson.encodeToString(ListSerializer(Device.serializer()), values).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            try { Files.move(temp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        } finally { temp.delete() }
    }

    companion object {
        private fun hash(token: String): String = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.isEmpty() || a.length != b.length) return false
            return MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
        }
    }
}

/** Pure HTTP routing (unit-tested without sockets). */
class RecorderApiRouter(val pairing: PairingManager, var backend: RecorderBackend?, val serverName: () -> String) {
    data class Response(val status: Int, val body: String? = null)

    private fun error(status: Int, msg: String) = Response(status, AppJson.encodeToString(JsonObject.serializer(), JsonObject(mapOf("error" to JsonPrimitive(msg)))))

    fun handle(method: String, path: String, query: Map<String, String>, authorization: String?, body: String): Response {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.size < 3 || parts[0] != "api" || parts[1] != "v1") return error(404, "Not found")
        val route = parts.drop(2)
        if (route == listOf("pair") && method == "POST") {
            val req = runCatching { AppJson.decodeFromString(RecorderApi.PairRequest.serializer(), body) }.getOrNull() ?: return error(400, "Bad request")
            return try {
                val token = pairing.pair(req.code, req.deviceName)
                Response(200, AppJson.encodeToString(RecorderApi.PairResponse.serializer(), RecorderApi.PairResponse(token, serverName())))
            } catch (e: PairingManager.LockedOut) {
                error(429, "Too many wrong codes. Wait a minute and try again.")
            } catch (e: PairingManager.WrongCode) {
                error(403, "That pairing code isn't right. Check the code shown on the Shield (Settings → Recording → iPhone pairing).")
            }
        }
        val device = pairing.authorize(authorization)
        if (device?.name == RemotePage.DEVICE) return error(403, "Remote access only")
        if (device == null) return error(401, "This iPhone isn't paired with the Shield recorder (or was removed). Pair again.")
        val b = backend ?: return error(503, "Recorder not ready")
        val head = route.firstOrNull() ?: ""
        return when {
            method == "GET" && head == "status" && route.size == 1 -> Response(200, AppJson.encodeToString(RecorderApi.Status.serializer(), b.status()))
            method == "GET" && head == "overview" && route.size == 1 -> Response(200, AppJson.encodeToString(RecorderApi.Overview.serializer(), b.overview()))
            method == "POST" && head == "rules" && route.size == 1 -> {
                val rule = runCatching { AppJson.decodeFromString(RecordingRule.serializer(), body) }.getOrNull() ?: return error(400, "Bad rule")
                try { Response(201, AppJson.encodeToString(RecorderApi.ScheduleResponse.serializer(), b.addRule(rule, query["dryRun"] == "1"))) }
                catch (e: Exception) { error(409, e.message ?: "Couldn't schedule that.") }
            }
            method == "DELETE" && head == "rules" && route.size == 2 -> if (b.removeRule(route[1])) Response(204) else error(404, "No such rule")
            method == "DELETE" && head == "jobs" && route.size == 2 -> if (b.cancelJob(route[1])) Response(204) else error(404, "No such recording")
            method == "DELETE" && head == "recorded" && route.size == 2 -> if (b.deleteRecorded(route[1], query["deleteFile"] == "1")) Response(204) else error(404, "No such recording")
            method == "PUT" && head == "settings" && route.size == 1 -> {
                val s = runCatching { AppJson.decodeFromString(RecorderSettings.serializer(), body) }.getOrNull() ?: return error(400, "Bad settings")
                b.updateSettings(s)
                Response(200, AppJson.encodeToString(RecorderApi.Status.serializer(), b.status()))
            }
            method == "PUT" && head == "playlists" && route.size == 1 -> {
                val s = runCatching { AppJson.decodeFromString(RecorderApi.PlaylistSync.serializer(), body) }.getOrNull() ?: return error(400, "Bad playlists")
                b.syncPlaylists(s.playlists)
                Response(204)
            }
            else -> error(404, "Not found")
        }
    }
}

/** NanoHTTPD adapter around the router (listens on all interfaces, incl. Tailscale if installed on the Shield). */
class RecorderHttpServer(port: Int, private val router: RecorderApiRouter, private val page: RemotePage? = null) : NanoHTTPD(port) {
    override fun serve(session: IHTTPSession): Response {
        if (!trustedNetworkAddress(session.remoteIpAddress)) return response(RecorderApiRouter.Response(403, """{"error":"Recorder access is limited to a private or VPN network."}"""))
        val headerLength = session.headers["content-length"]
        val len = headerLength?.toLongOrNull() ?: if (headerLength == null) 0L else -1L
        if (len < 0) return response(RecorderApiRouter.Response(400, """{"error":"Invalid request length."}"""))
        if (len > 8L * 1024 * 1024) return response(RecorderApiRouter.Response(413, """{"error":"Request too large."}"""))
        val body = if (len > 0) {
            val buf = ByteArray(len.toInt())
            var read = 0
            while (read < buf.size) { val n = session.inputStream.read(buf, read, buf.size - read); if (n < 0) break; read += n }
            if (read != buf.size) return response(RecorderApiRouter.Response(400, """{"error":"Incomplete request."}"""))
            String(buf, 0, read, Charsets.UTF_8)
        } else ""
        if (page != null && session.uri in setOf("/", "/remote")) {
            return page.serve(session, body)
        }
        val query = session.parameters.mapValues { it.value.firstOrNull() ?: "" }
        val r = runCatching { router.handle(session.method.name, session.uri, query, session.headers["authorization"], body) }
            .getOrElse { RecorderApiRouter.Response(500, AppJson.encodeToString(JsonObject.serializer(), JsonObject(mapOf("error" to JsonPrimitive("The recorder could not save or process this request."))))) }
        return response(r)
    }

    private fun response(r: RecorderApiRouter.Response): Response {
        val status = object : Response.IStatus {
            override fun getDescription() = "${r.status} ${reason(r.status)}"
            override fun getRequestStatus() = r.status
        }
        return if (r.body == null) newFixedLengthResponse(status, "application/json", "").also { it.addHeader("Content-Length", "0") }
        else newFixedLengthResponse(status, "application/json", r.body)
    }

    private fun reason(code: Int) = when (code) {
        200 -> "OK"; 201 -> "Created"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"
        404 -> "Not Found"; 409 -> "Conflict"; 413 -> "Payload Too Large"; 429 -> "Too Many Requests"; 503 -> "Service Unavailable"; else -> "Error"
    }
}

internal fun trustedNetworkAddress(address: String): Boolean = runCatching {
    val ip = InetAddress.getByName(address)
    val bytes = ip.address.map { it.toInt() and 0xff }
    ip.isLoopbackAddress || ip.isLinkLocalAddress || ip.isSiteLocalAddress ||
        (bytes.size == 4 && bytes[0] == 100 && bytes[1] in 64..127) ||
        (bytes.size == 16 && bytes[0] in 0xfc..0xfd)
}.getOrDefault(false)
