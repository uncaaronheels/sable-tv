package com.aaron.nasmoviestv.core.realdebrid

import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.IsoInstantSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.time.Instant
import kotlin.coroutines.coroutineContext

// Real-Debrid REST API (same scope as iOS RealDebrid.swift): account files, plus — only when the user picks a
// source on a detail page — POST /torrents/addMagnet and POST /torrents/selectFiles/{id}.

@Serializable data class RdUser(val id: Int, val username: String, val email: String? = null, val type: String? = null, val premium: Long? = null, val expiration: String? = null) {
    val isPremium get() = type == "premium"
}

@Serializable data class RdDownload(
    val id: String, val filename: String, val mimeType: String? = null, val filesize: Long = 0, val link: String, val host: String? = null,
    val download: String, val streamable: Int? = null, val generated: String? = null, val type: String? = null,
)

@Serializable data class RdTorrent(
    val id: String, val filename: String, val hash: String? = null, val bytes: Long = 0, val progress: Double = 0.0, val status: String,
    val added: String? = null, val links: List<String> = emptyList(), val ended: String? = null,
) {
    val isReady get() = status == "downloaded"
    val statusText: String get() = when (status) {
        "downloaded" -> "Ready"
        "downloading" -> "Downloading ${progress.toInt()}%"
        "queued" -> "Queued"
        "waiting_files_selection" -> "Waiting for file selection (on real-debrid.com)"
        "magnet_conversion" -> "Converting"
        "compressing" -> "Compressing ${progress.toInt()}%"
        "uploading" -> "Uploading ${progress.toInt()}%"
        "magnet_error", "error", "virus", "dead" -> "Error (${status.replace('_', ' ')})"
        else -> status.replaceFirstChar { it.uppercase() }
    }
}

@Serializable data class RdTorrentInfo(
    val id: String, val filename: String, @SerialName("original_filename") val originalFilename: String? = null, val bytes: Long = 0,
    val progress: Double = 0.0, val status: String, val files: List<File> = emptyList(), val links: List<String> = emptyList(),
) {
    @Serializable data class File(val id: Int, val path: String, val bytes: Long = 0, val selected: Int = 0) { val name get() = path.substringAfterLast('/') }
    /** Selected files in order; RD returns one link per selected file in the same order. */
    val playableFiles: List<Pair<File, String>> get() = files.filter { it.selected == 1 }.zip(links)
}

@Serializable data class RdUnrestricted(val id: String, val filename: String, val mimeType: String? = null, val filesize: Long = 0, val link: String, val download: String, val streamable: Int? = null)

@Serializable data class RdDeviceCode(
    @SerialName("device_code") val deviceCode: String, @SerialName("user_code") val userCode: String, val interval: Int = 5,
    @SerialName("expires_in") val expiresIn: Int = 600, @SerialName("verification_url") val verificationURL: String,
    @SerialName("direct_verification_url") val directVerificationURL: String? = null,
)

@Serializable data class RdCredentials(@SerialName("client_id") val clientID: String, @SerialName("client_secret") val clientSecret: String)
@Serializable data class RdTokenResponse(@SerialName("access_token") val accessToken: String, @SerialName("expires_in") val expiresIn: Int, @SerialName("token_type") val tokenType: String = "Bearer", @SerialName("refresh_token") val refreshToken: String)
@Serializable private data class RdErrorBody(val error: String, @SerialName("error_code") val errorCode: Int? = null)

/** Saved in EncryptedSharedPreferences. */
@Serializable data class RdAuth(
    val clientID: String? = null, val clientSecret: String? = null, val accessToken: String, val refreshToken: String? = null,
    /** epoch seconds; 0 for a pasted API token (never expires). */
    val expiresAt: Long = 0,
) { val isOAuth get() = refreshToken != null && clientID != null }

sealed class RdException(message: String) : IOException(message) {
    class NotSignedIn : RdException("Sign in to Real-Debrid in Settings first.")
    class BadToken : RdException("Real-Debrid didn't accept the sign-in. Sign in again in Settings.")
    class Pending : RdException("Waiting for you to approve on real-debrid.com…")
    class Expired : RdException("The code expired. Start again.")
    class Api(val msg: String, val code: Int?) : RdException(
        when (code) {
            24 -> "That file isn't available any more on Real-Debrid."
            23, 36 -> "Your Real-Debrid traffic limit is reached."
            20 -> "This needs a Real-Debrid premium account."
            34 -> "Too many requests — wait a moment and try again."
            35 -> "Real-Debrid refused this release (it blocks WEB-DL/WEBRip-type names, and pauses adds for a few minutes after several tries). Pick another source or wait a few minutes."
            else -> "Real-Debrid: ${msg.replace('_', ' ')}"
        },
    )
}

class RealDebridClient(
    auth: RdAuth?,
    private val client: OkHttpClient = OkHttpClient(),
    private val apiBase: String = "https://api.real-debrid.com/rest/1.0/",
    private val oauthBase: String = "https://api.real-debrid.com/oauth/v2/",
    private val now: () -> Long = { Instant.now().epochSecond },
    private val onAuthChange: (RdAuth?) -> Unit = {},
) {
    companion object {
        /** Public client id for open-source apps, from the official API docs. */
        const val OPEN_SOURCE_CLIENT_ID = "X245A4XAIBGVM"
        const val DEVICE_GRANT = "http://oauth.net/grant_type/device/1.0"
    }

    var auth: RdAuth? = auth; private set
    private val mutex = Mutex()
    fun setAuth(a: RdAuth?) { auth = a; onAuthChange(a) }

    private suspend fun exec(r: Request): Pair<Int, String> = withContext(Dispatchers.IO) {
        val call = client.newCall(r)
        try {
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { call.cancel() }
                try {
                    val pair = call.execute().use { it.code to (it.body?.string() ?: "") }
                    if (cont.isActive) cont.resume(pair)
                } catch (e: IOException) {
                    if (!cont.isActive) return@suspendCancellableCoroutine
                    if (call.isCanceled()) cont.cancel()
                    else cont.resumeWithException(IOException("Couldn't reach Real-Debrid (${e.message})."))
                }
            }
        } catch (e: java.util.concurrent.CancellationException) { throw e }
        catch (e: IOException) { throw if (e.message?.startsWith("Couldn't reach Real-Debrid") == true) e else IOException("Couldn't reach Real-Debrid (${e.message}).") }
    }

    private fun apiError(body: String, status: Int): RdException {
        val e = runCatching { AppJson.decodeFromString(RdErrorBody.serializer(), body) }.getOrNull()
        if (e != null) return if (e.errorCode == 8 || status == 401) RdException.BadToken() else RdException.Api(e.error, e.errorCode)
        return if (status == 401) RdException.BadToken() else RdException.Api("HTTP $status", null)
    }

    // Device sign-in (OAuth2 "opensource apps" flow)
    suspend fun startDeviceSignIn(): RdDeviceCode {
        val url = (oauthBase + "device/code").toHttpUrl().newBuilder().addQueryParameter("client_id", OPEN_SOURCE_CLIENT_ID).addQueryParameter("new_credentials", "yes").build()
        val (code, body) = exec(Request.Builder().url(url).build())
        if (code != 200) throw apiError(body, code)
        return AppJson.decodeFromString(RdDeviceCode.serializer(), body)
    }

    suspend fun pollCredentials(deviceCode: String): RdCredentials {
        val url = (oauthBase + "device/credentials").toHttpUrl().newBuilder().addQueryParameter("client_id", OPEN_SOURCE_CLIENT_ID).addQueryParameter("code", deviceCode).build()
        val (code, body) = exec(Request.Builder().url(url).build())
        if (code == 200) runCatching { return AppJson.decodeFromString(RdCredentials.serializer(), body) }
        if (code >= 500) throw apiError(body, code)
        throw RdException.Pending()
    }

    private suspend fun tokenRequest(clientID: String, secret: String, code: String): RdTokenResponse {
        val form = FormBody.Builder().add("client_id", clientID).add("client_secret", secret).add("code", code).add("grant_type", DEVICE_GRANT).build()
        val (status, body) = exec(Request.Builder().url(oauthBase + "token").post(form).build())
        if (status != 200) throw apiError(body, status)
        return AppJson.decodeFromString(RdTokenResponse.serializer(), body)
    }

    suspend fun finishDeviceSignIn(c: RdCredentials, deviceCode: String): RdAuth {
        val t = tokenRequest(c.clientID, c.clientSecret, deviceCode)
        val a = RdAuth(c.clientID, c.clientSecret, t.accessToken, t.refreshToken, now() + t.expiresIn)
        setAuth(a)
        return a
    }

    /** Polls until approved or expired. Cancel the coroutine to stop. */
    suspend fun waitForApproval(code: RdDeviceCode): RdAuth {
        val deadline = now() + code.expiresIn
        while (now() < deadline) {
            coroutineContext.ensureActive()
            try { return finishDeviceSignIn(pollCredentials(code.deviceCode), code.deviceCode) }
            catch (e: RdException.Pending) { delay(maxOf(1, code.interval) * 1000L) }
        }
        throw RdException.Expired()
    }

    suspend fun refresh() {
        val a = auth ?: return
        if (!a.isOAuth) return
        val t = tokenRequest(a.clientID!!, a.clientSecret!!, a.refreshToken!!)
        setAuth(RdAuth(a.clientID, a.clientSecret, t.accessToken, t.refreshToken, now() + t.expiresIn))
    }

    private suspend fun authorized(method: String, path: String, query: Map<String, String> = emptyMap(), form: Map<String, String>? = null): Pair<Int, String> {
        if (auth == null) throw RdException.NotSignedIn()
        mutex.withLock { val a = auth!!; if (a.isOAuth && a.expiresAt < now() + 60) refresh() }
        fun build(): Request {
            val url = (apiBase + path).toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            val b = Request.Builder().url(url).header("Authorization", "Bearer ${auth?.accessToken ?: ""}")
            if (form != null) b.post(FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()) else if (method != "GET") b.method(method, null)
            return b.build()
        }
        var (status, body) = exec(build())
        if (status == 401 && auth?.isOAuth == true) { refresh(); exec(build()).let { status = it.first; body = it.second } }
        if (status !in 200..299) throw apiError(body, status)
        return status to body
    }

    suspend fun user(): RdUser = AppJson.decodeFromString(RdUser.serializer(), authorized("GET", "user").second)

    suspend fun downloads(limit: Int = 500): List<RdDownload> {
        val (s, b) = authorized("GET", "downloads", mapOf("limit" to "$limit", "page" to "1"))
        return if (s == 204 || b.isBlank()) emptyList() else AppJson.decodeFromString(ListSerializer(RdDownload.serializer()), b)
    }

    suspend fun torrents(limit: Int = 500): List<RdTorrent> {
        val (s, b) = authorized("GET", "torrents", mapOf("limit" to "$limit", "page" to "1"))
        return if (s == 204 || b.isBlank()) emptyList() else AppJson.decodeFromString(ListSerializer(RdTorrent.serializer()), b)
    }

    suspend fun torrentInfo(id: String): RdTorrentInfo = AppJson.decodeFromString(RdTorrentInfo.serializer(), authorized("GET", "torrents/info/$id").second)

    /** Hoster link (from a torrent's links) → direct streamable/downloadable URL. */
    suspend fun unrestrict(link: String): RdUnrestricted = AppJson.decodeFromString(RdUnrestricted.serializer(), authorized("POST", "unrestrict/link", form = mapOf("link" to link)).second)

    @Serializable private data class AddResult(val id: String)

    /** Adds a magnet for this info hash to the account; returns the torrent id. */
    suspend fun addMagnet(hash: String): String =
        AppJson.decodeFromString(AddResult.serializer(), authorized("POST", "torrents/addMagnet", form = mapOf("magnet" to "magnet:?xt=urn:btih:$hash")).second).id

    suspend fun selectFiles(id: String, fileIDs: List<Int>) {
        authorized("POST", "torrents/selectFiles/$id", form = mapOf("files" to fileIDs.joinToString(",").ifEmpty { "all" }))
    }

    fun parseDate(s: String?): Instant? = s?.let { IsoInstantSerializer.parse(it) }
}
