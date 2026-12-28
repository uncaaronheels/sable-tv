package com.aaron.nasmoviestv.core.livetv

import com.aaron.nasmoviestv.core.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Xtream Codes account (server + username + password). Port of Xtream.swift. */
@Serializable
data class XtreamAccount(val server: String, val username: String, val password: String, val allowInsecureConnection: Boolean = false) {
    /** Respect an explicit HTTP address. Otherwise use HTTPS unless legacy compatibility is enabled. */
    fun candidates(): List<XtreamAccount> {
        val typed = server.trim()
        val lower = typed.lowercase()
        val typedHttp = lower.startsWith("http://")
        val permitsHttp = typedHttp || allowInsecureConnection
        val httpBase = if (baseURL.startsWith("https://", true)) "http://" + baseURL.substring(8) else baseURL
        val httpsBase = if (httpBase.startsWith("http://", true)) "https://" + httpBase.substring(7) else httpBase
        val out = LinkedHashSet<String>()
        out += if (typedHttp) httpBase else httpsBase
        if (!typedHttp && permitsHttp) out += httpBase
        val hostPart = httpBase.substringAfter("://")
        val hostOnly = hostPart.substringBefore('/')
        val hasPort = hostOnly.substringAfterLast(']').contains(':')
        if (!hasPort && permitsHttp) {
            val path = hostPart.removePrefix(hostOnly)
            for (port in PortalConnect.altHttpPorts) out += "http://$hostOnly:$port$path"
            out += httpsBase
            out += "https://$hostOnly:443$path"
        } else if (typedHttp) {
            out += httpsBase
        }
        return out.map { copy(server = it) }
    }

    /** Server URL with scheme, without trailing slash or pasted "/player_api.php". */
    val baseURL: String
        get() {
            var s = server.trim().replace(" ", "")
            if (!s.lowercase().startsWith("http://") && !s.lowercase().startsWith("https://")) s = "https://$s"
            s = s.trimEnd('/')
            for (suffix in listOf("/player_api.php", "/get.php", "/xmltv.php", "/c/", "/live/")) {
                val i = s.indexOf(suffix); if (i >= 0) s = s.substring(0, i)
            }
            return s.trimEnd('/')
        }

    fun apiURL(action: String? = null): String {
        val b = "$baseURL/player_api.php".toHttpUrlOrNull()?.newBuilder() ?: return "$baseURL/player_api.php"
        b.addQueryParameter("username", username.trim()).addQueryParameter("password", password.trim())
        if (action != null) b.addQueryParameter("action", action)
        return b.build().toString()
    }

    /** M3U endpoint some panels serve when player_api.php is blocked or missing. */
    fun playlistURL(type: String = "m3u_plus", output: String = "ts"): String {
        val b = "$baseURL/get.php".toHttpUrlOrNull()?.newBuilder() ?: return "$baseURL/get.php"
        b.addQueryParameter("username", username.trim()).addQueryParameter("password", password.trim())
        b.addQueryParameter("type", type).addQueryParameter("output", output)
        return b.build().toString()
    }

    fun shortEpgURL(streamID: String, limit: Int = 10): String =
        apiURL("get_short_epg") + "&stream_id=" + streamID + "&limit=" + limit

    val epgURL: String
        get() {
            val b = "$baseURL/xmltv.php".toHttpUrlOrNull()?.newBuilder() ?: return "$baseURL/xmltv.php"
            return b.addQueryParameter("username", username).addQueryParameter("password", password).build().toString()
        }

    fun streamURL(streamID: String, ext: String) = "$baseURL/live/${pathEscape(username)}/${pathEscape(password)}/$streamID.$ext"

    companion object {
        fun pathEscape(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}

data class XtreamCategory(val id: String, val name: String?)
data class XtreamStream(
    val num: Int?, val name: String?, val streamType: String?, val streamID: String?, val icon: String?,
    val epgChannelID: String?, val categoryID: String?, val tvArchive: Int?, val tvArchiveDuration: Int?, val directSource: String?,
    val categoryIDs: List<String> = emptyList(), val categoryName: String? = null,
)

data class XtreamAuthInfo(
    val auth: Int?, val status: String?, val expDate: Long?, val maxConnections: Int?, val activeCons: Int?, val allowedOutputFormats: List<String>?,
) {
    val isActive get() = (status ?: "Active").lowercase() == "active"
    val expiry: Instant? get() = expDate?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it) }
    fun summary(channelCount: Int?): String {
        val parts = mutableListOf(if (isActive) "Login OK" else "Account status: ${status ?: "unknown"}")
        if (channelCount != null) parts += "%,d live channels".format(channelCount)
        maxConnections?.let { parts += "$it stream${if (it == 1) "" else "s"} at once" }
        expiry?.let { parts += "expires " + DateTimeFormatter.ofPattern("MMM d, yyyy").withZone(ZoneId.systemDefault()).format(it) }
        return parts.joinToString(" · ")
    }
}

/** Lenient JSON helpers: Xtream panels send numbers as strings and vice versa. */
internal object Lenient {
    fun str(e: JsonElement?): String? = when (e) {
        null, is JsonNull -> null
        is JsonPrimitive -> e.content.takeIf { it != "null" }
        else -> null
    }
    fun int(e: JsonElement?): Int? = str(e)?.let { it.toIntOrNull() ?: it.toDoubleOrNull()?.toInt() ?: if (it == "true") 1 else if (it == "false") 0 else null }
    fun long(e: JsonElement?): Long? = str(e)?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }
    fun obj(e: JsonElement?): JsonObject? = e as? JsonObject
}

object XtreamParsing {
    fun auth(json: String): XtreamAuthInfo {
        val root = AppJson.parseToJsonElement(json) as? JsonObject ?: throw IOException("The server sent something unexpected.")
        val u = Lenient.obj(root["user_info"]) ?: JsonObject(emptyMap())
        val formats = (u["allowed_output_formats"] as? JsonArray)?.mapNotNull { Lenient.str(it) }
        return XtreamAuthInfo(Lenient.int(u["auth"]), Lenient.str(u["status"]), Lenient.long(u["exp_date"]),
            Lenient.int(u["max_connections"]), Lenient.int(u["active_cons"]), formats)
    }

    fun categories(json: String): List<XtreamCategory> = runCatching {
        val root = AppJson.parseToJsonElement(json)
        val categories = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["categories"] ?: root["data"]) as? JsonArray ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        categories.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = (Lenient.str(o["category_id"]) ?: Lenient.str(o["id"]))?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val name = (Lenient.str(o["category_name"]) ?: Lenient.str(o["name"]))?.trim()?.takeIf { it.isNotEmpty() }
            XtreamCategory(id, name)
        }
    }.getOrDefault(emptyList())

    fun streams(json: String): List<XtreamStream> {
        val arr = runCatching { AppJson.parseToJsonElement(json).jsonArray }.getOrElse { throw IOException("The server sent something unexpected.") }
        return arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            XtreamStream(Lenient.int(o["num"]), Lenient.str(o["name"]), Lenient.str(o["stream_type"]), Lenient.str(o["stream_id"]),
                Lenient.str(o["stream_icon"]), Lenient.str(o["epg_channel_id"]), Lenient.str(o["category_id"]),
                Lenient.int(o["tv_archive"]), Lenient.int(o["tv_archive_duration"]), Lenient.str(o["direct_source"]),
                (o["category_ids"] as? JsonArray)?.mapNotNull(Lenient::str).orEmpty(),
                sequenceOf(o["category_name"], o["group_title"], o["group"]).mapNotNull(Lenient::str)
                    .map(String::trim).firstOrNull(String::isNotEmpty))
        }
    }

    /** Channels from categories + live streams. Main URL is .ts (best with VLC); .m3u8 kept as hlsURL. */
    fun channels(account: XtreamAccount, playlistID: String, categories: List<XtreamCategory>, streams: List<XtreamStream>, allowedFormats: List<String>? = null): List<LiveChannel> {
        val groups = categories.associate { it.id to it.name }
        val formats = allowedFormats ?: listOf("ts", "m3u8")
        val mainExt = if (formats.contains("ts") || formats.isEmpty()) "ts" else formats.first()
        val hlsOK = formats.isEmpty() || formats.contains("m3u8")
        val used = HashSet<String>()
        return streams.mapIndexedNotNull { index, s ->
            val id = s.streamID?.ifEmpty { null } ?: return@mapIndexedNotNull null
            val t = s.streamType
            if (t != null && t != "live" && t != "created_live" && t != "radio_streams") return@mapIndexedNotNull null
            val name = (s.name ?: "Channel $id").trim()
            var key = "$playlistID|xt$id"
            if (key in used) key += "#$index"
            used.add(key)
            val direct = s.directSource?.ifEmpty { null }
            val categoryIds = (listOfNotNull(s.categoryID) + s.categoryIDs)
                .map(String::trim).filter { it.isNotEmpty() && it != "0" }
            val group = categoryIds.firstNotNullOfOrNull { groups[it] } ?: s.categoryName
                ?: categoryIds.firstOrNull()?.let { "Category $it" }
            LiveChannel(
                key = key, playlistID = playlistID, name = name, tvgID = s.epgChannelID?.ifEmpty { null }, tvgName = name,
                logo = ChannelArtwork.resolve(s.icon, account.baseURL), group = group, number = s.num,
                streamURL = direct ?: account.streamURL(id, mainExt),
                hlsURL = if (direct == null && hlsOK) account.streamURL(id, "m3u8") else null,
                catchup = if ((s.tvArchive ?: 0) > 0) "xc" else null, catchupDays = s.tvArchiveDuration, sortIndex = index,
            )
        }
    }

    /** get_short_epg: titles/descriptions are base64. Used to fill gaps when xmltv.php has nothing for a channel. */
    fun shortEpg(json: String, channelID: String): List<EpgProgramme> {
        val root = runCatching { AppJson.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return emptyList()
        val list = root["epg_listings"] as? JsonArray ?: return emptyList()
        fun b64(s: String?): String? = s?.let { runCatching { String(java.util.Base64.getDecoder().decode(it.trim()), Charsets.UTF_8) }.getOrDefault(it) }
        return list.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val start = Lenient.long(o["start_timestamp"]) ?: return@mapNotNull null
            val stop = Lenient.long(o["stop_timestamp"])
            EpgProgramme(channelID = channelID, start = Instant.ofEpochSecond(start), stop = stop?.let { Instant.ofEpochSecond(it) },
                title = b64(Lenient.str(o["title"]))?.ifEmpty { null } ?: "Untitled", desc = b64(Lenient.str(o["description"]))?.ifEmpty { null })
        }
    }
}

class HttpError(val code: Int, val body: String? = null, val url: String? = null) : IOException(
    if (code == 401 || code == 403) "The server refused the login (HTTP $code). Check the user name and password." else "The server answered HTTP $code.",
)

/** Small OkHttp wrapper used by the live-TV code. Dedicated IPTV client (60s connect, all A/AAAA, no proxy, no Socket preflight). */
class HttpFetcher(
    val client: OkHttpClient = defaultClient,
    private val userAgent: String = DEFAULT_UA,
    private val lenientHosts: () -> Set<String> = { XtreamPortals.snapshot() },
) {
    private val strict = PortalConnect.client(lenientTls = false)
    private val lenient = PortalConnect.client(lenientTls = true)

    private fun mayUseCompatibility(url: String): Boolean = url.toHttpUrlOrNull()?.host?.lowercase()?.let { it in lenientHosts() || XtreamPortals.contains(it) } == true

    private fun clientFor(url: String, connectTimeoutMs: Int = PortalConnect.CONNECT_TIMEOUT_MS, unverifiedTls: Boolean = false): OkHttpClient {
        val base = if (unverifiedTls && mayUseCompatibility(url)) lenient else strict
        if (connectTimeoutMs == PortalConnect.CONNECT_TIMEOUT_MS) return base
        return base.newBuilder().connectTimeout(connectTimeoutMs.toLong(), java.util.concurrent.TimeUnit.MILLISECONDS).build()
    }

    suspend fun text(url: String, ua: String? = null, connectTimeoutMs: Int = PortalConnect.CONNECT_TIMEOUT_MS): String = withContext(Dispatchers.IO) {
        execute(url, ua, connectTimeoutMs).use { r ->
            val body = r.body?.string() ?: ""
            if (!r.isSuccessful) throw HttpError(r.code, body, url)
            body.removePrefix("﻿")
        }
    }

    /** Opens a streaming body (caller closes). */
    fun open(url: String, ua: String? = null): Pair<InputStream, () -> Unit> {
        val r = execute(url, ua, PortalConnect.CONNECT_TIMEOUT_MS)
        if (!r.isSuccessful) { val b = runCatching { r.body?.string() }.getOrNull(); r.close(); throw HttpError(r.code, b, url) }
        val body = r.body ?: run { r.close(); throw IOException("Empty response") }
        return body.byteStream() to { r.close() }
    }

    /**
     * Follows redirects itself so an http→https bounce on a portal host can use the lenient
     * TLS client. If https fails with an SSL / hostname error on a known portal host, retries http.
     */
    private fun execute(url: String, ua: String?, connectTimeoutMs: Int = PortalConnect.CONNECT_TIMEOUT_MS): okhttp3.Response {
        var current = url
        val seen = LinkedHashSet<String>()
        var last: Exception? = null
        var unverifiedTls = false
        repeat(10) {
            if (!seen.add("$current|$unverifiedTls")) throw IOException("The server returned a redirect loop.")
            try {
                val req = request(current, ua)
                val r = clientFor(current, connectTimeoutMs, unverifiedTls).newCall(req).execute()
                if (r.code in REDIRECT_CODES) {
                    val loc = r.header("Location")
                    r.close()
                    if (loc.isNullOrBlank()) throw IOException("The server returned a redirect without an address.")
                    val destination = req.url.resolve(loc) ?: throw IOException("The server returned an invalid redirect.")
                    if (req.url.isHttps && !destination.isHttps &&
                        (destination.host != req.url.host || !mayUseCompatibility(current))) {
                        throw IOException("The server attempted an insecure redirect. Enable compatibility only for a trusted provider.")
                    }
                    current = destination.toString()
                    unverifiedTls = false
                    return@repeat
                }
                return r
            } catch (e: HttpError) {
                throw e
            } catch (e: Exception) {
                last = e
                PortalConnect.evict(strict, lenient)
                if (mayUseCompatibility(current) && XtreamPortals.isSslError(e) && current.toHttpUrlOrNull()?.isHttps == true) {
                    if (!unverifiedTls) { unverifiedTls = true; return@repeat }
                    val http = XtreamPortals.httpFallback(current)
                    if (http != null && "$http|false" !in seen) { current = http; unverifiedTls = false; return@repeat }
                }
                throw e
            }
        }
        throw last ?: IOException("The server returned too many redirects.")
    }

    private fun request(url: String, ua: String?): Request {
        val u = url.toHttpUrlOrNull() ?: throw IOException("That address isn't a valid URL.")
        return Request.Builder().url(u)
            .header("User-Agent", ua?.ifBlank { null } ?: userAgent)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
    }

    fun withUserAgent(ua: String?): HttpFetcher = if (ua.isNullOrBlank() || ua == userAgent) this else HttpFetcher(client, ua, lenientHosts)

    fun withCompatibilityHost(url: String): HttpFetcher {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return this
        return HttpFetcher(client, userAgent) { lenientHosts() + host }
    }

    /** User-typed agent first (if any), then a TiviMate-like default, then a plain OkHttp UA some CDNs accept. */
    fun userAgentsToTry(): List<String> {
        val out = LinkedHashSet<String>()
        if (userAgent.isNotBlank()) out += userAgent
        out += DEFAULT_UA
        out += IPHONE_UA
        out += FALLBACK_UA
        return out.toList()
    }

    companion object {
        /**
         * Default when the playlist UA field is blank. TiviMate is what most IPTV providers already
         * allow; "NASMovies/1.0" is unknown to some firewalls. Fallback is a generic OkHttp UA.
         */
        const val DEFAULT_UA = "TiviMate/5.1.6 (Android 11)"
        const val IPHONE_UA = "NASMovies/1.0"
        const val FALLBACK_UA = "okhttp/4.12.0"
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        val defaultClient: OkHttpClient by lazy { PortalConnect.client(lenientTls = false) }
    }
}

class XtreamClient(account: XtreamAccount, http: HttpFetcher = HttpFetcher()) {
    private val http = if (account.allowInsecureConnection) http.withCompatibilityHost(account.baseURL) else http
    var account: XtreamAccount = account; private set
    private var firstError: Exception? = null
    private val attempts = mutableListOf<String>()

    /** Signs in via OkHttp (typed URL first, 60s). Extra ports only after that HTTP attempt, with a short connect timeout. */
    suspend fun authenticate(): XtreamAuthInfo {
        firstError = null
        attempts.clear()
        val tried = LinkedHashSet<String>()
        val list = account.candidates()
        for ((i, candidate) in list.withIndex()) {
            val timeout = if (i == 0) PortalConnect.CONNECT_TIMEOUT_MS else PortalConnect.ALT_CONNECT_TIMEOUT_MS
            tryCandidate(candidate, tried, timeout)?.let { return it }
        }
        // Login rejected is a credential error; connection problems list every attempt.
        val login = firstError as? HttpError
        if (login != null && (login.code == 401 || login.code == 403)) throw login
        throw IOException(failureMessage())
    }

    fun failureMessage(): String {
        val host = account.baseURL
        val tried = if (attempts.isEmpty()) "nothing reached the server" else attempts.joinToString("; ")
        return "Couldn't reach $host. Tried: $tried."
    }

    private suspend fun tryCandidate(candidate: XtreamAccount, tried: MutableSet<String>, connectTimeoutMs: Int = PortalConnect.CONNECT_TIMEOUT_MS): XtreamAuthInfo? {
        if (!tried.add(candidate.baseURL)) return null
        for (ua in http.userAgentsToTry()) {
            try {
                val body = http.text(candidate.apiURL(), ua, connectTimeoutMs)
                val info = parseAuthOrPlaylist(candidate, body, ua)
                if (info != null) return info
                tryGetPhp(candidate, ua, connectTimeoutMs)?.let { return it }
                note(candidate.baseURL, "not an Xtream API")
            } catch (e: HttpError) {
                if (e.code == 404 || e.code == 405 || e.code == 501) {
                    tryGetPhp(candidate, ua, connectTimeoutMs)?.let { return it }
                }
                if (e.code == 401) {
                    firstError = e
                    note(candidate.baseURL, "login refused")
                    return null
                }
                if (e.code == 403) {
                    note(candidate.baseURL, "forbidden ($ua)")
                    if (firstError == null) firstError = e
                    continue
                }
                note(candidate.baseURL, "HTTP ${e.code}")
                if (firstError == null) firstError = e
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                note(candidate.baseURL, PortalConnect.shortError(e))
                if (firstError == null) firstError = IOException("${candidate.baseURL}: ${e.message ?: e.javaClass.simpleName}")
                // Connection closed after TCP can be a UA filter — try the next agent.
                if (ua != http.userAgentsToTry().last()) continue
            }
        }
        return null
    }

    private fun parseAuthOrPlaylist(candidate: XtreamAccount, body: String, ua: String): XtreamAuthInfo? {
        val trimmed = body.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (trimmed.startsWith("#EXTM3U")) {
            if (M3UParser.parse(trimmed, "authentication").channels.isEmpty()) return null
            account = candidate
            return XtreamAuthInfo(1, "Active", null, null, null, null)
        }
        val info = try { XtreamParsing.auth(body) } catch (_: Exception) {
            return null
        }
        if (info.auth == 0) throw HttpError(401, body)
        account = candidate
        return info
    }

    private suspend fun tryGetPhp(candidate: XtreamAccount, ua: String, connectTimeoutMs: Int = PortalConnect.CONNECT_TIMEOUT_MS): XtreamAuthInfo? {
        return try {
            val body = http.text(candidate.playlistURL(), ua, connectTimeoutMs)
            val info = parseAuthOrPlaylist(candidate, body, ua)
            if (info != null) info else null
        } catch (e: HttpError) {
            note("${candidate.baseURL}/get.php", "HTTP ${e.code}")
            if (e.code == 401) { firstError = e }
            null
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            note("${candidate.baseURL}/get.php", PortalConnect.shortError(e))
            null
        }
    }

    private fun note(url: String, result: String) {
        val short = url.removePrefix("http://").removePrefix("https://").substringBefore("/")
        val scheme = if (url.startsWith("https", true)) "https" else "http"
        attempts += "$scheme://$short ($result)"
    }

    suspend fun channels(playlistID: String): List<LiveChannel> = lineup(playlistID).channels

    suspend fun lineup(playlistID: String): M3UPlaylist {
        val auth = try { authenticate() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        val cats = try { XtreamParsing.categories(http.text(account.apiURL("get_live_categories"))) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
        val channels = try {
            val streams = XtreamParsing.streams(http.text(account.apiURL("get_live_streams")))
            XtreamParsing.channels(account, playlistID, cats, streams, auth?.allowedOutputFormats).filter { M3UParser.isStreamUrl(it.streamURL) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
        if (channels.isNotEmpty()) return M3UPlaylist(listOf(account.epgURL), channels)

        // Some providers authenticate through get.php but do not expose get_live_streams.
        val fallback = M3UParser.parse(http.text(account.playlistURL()), playlistID)
        if (fallback.channels.isEmpty()) throw IOException("The provider returned no valid channels. The previous lineup was retained.")
        return fallback.copy(epgURLs = (listOf(account.epgURL) + fallback.epgURLs).distinct())
    }

    suspend fun shortEpg(streamID: String, channelID: String, limit: Int = 10): List<EpgProgramme> =
        XtreamParsing.shortEpg(http.text(account.shortEpgURL(streamID, limit.coerceIn(1, 96))), channelID)
}
