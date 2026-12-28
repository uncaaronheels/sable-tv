package com.aaron.nasmoviestv.core.recording

import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import com.aaron.nasmoviestv.core.livetv.PortalTls
import com.aaron.nasmoviestv.core.livetv.XtreamPortals
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Just enough HLS (RFC 8216) to capture a live stream (HLSPlaylist.swift). */
data class HlsPlaylist(
    val variants: List<Variant> = emptyList(),
    val segments: List<Segment> = emptyList(),
    val targetDuration: Double = 6.0,
    val mediaSequence: Int = 0,
    val endList: Boolean = false,
    val mapURL: String? = null,
    val keyMethod: String? = null,
) {
    data class Variant(val url: String, val bandwidth: Int, val resolution: String?)
    data class Segment(val url: String, val duration: Double, val sequence: Int)

    val isMaster get() = variants.isNotEmpty()
    val isEncrypted get() = keyMethod?.uppercase()?.let { it != "NONE" } ?: false
    val bestVariant get() = variants.maxByOrNull { it.bandwidth }

    companion object {
        fun looksLikeHls(bytes: ByteArray, len: Int = bytes.size): Boolean =
            String(bytes, 0, minOf(len, 64), Charsets.UTF_8).trim().startsWith("#EXTM3U")

        fun resolve(base: String, ref: String): String = base.toHttpUrlOrNull()?.resolve(ref)?.toString() ?: ref

        fun parse(text: String, baseURL: String): HlsPlaylist {
            val variants = mutableListOf<Variant>(); val segments = mutableListOf<Segment>()
            var target = 6.0; var mediaSeq = 0; var end = false; var map: String? = null; var key: String? = null
            var pendingDur: Double? = null; var pendingVar: Pair<Int, String?>? = null; var seq: Int? = null
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                when {
                    line.startsWith("#EXT-X-STREAM-INF:") -> { val a = attributes(line.substring(18)); pendingVar = (a["BANDWIDTH"]?.toIntOrNull() ?: 0) to a["RESOLUTION"] }
                    line.startsWith("#EXTINF:") -> pendingDur = line.substring(8).split(',').first().trim().toDoubleOrNull() ?: 0.0
                    line.startsWith("#EXT-X-TARGETDURATION:") -> target = line.substring(22).trim().toDoubleOrNull() ?: 6.0
                    line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> mediaSeq = line.substring(22).trim().toIntOrNull() ?: 0
                    line.startsWith("#EXT-X-ENDLIST") -> end = true
                    line.startsWith("#EXT-X-MAP:") -> attributes(line.substring(11))["URI"]?.let { map = resolve(baseURL, it) }
                    line.startsWith("#EXT-X-KEY:") -> key = attributes(line.substring(11))["METHOD"]
                    line.startsWith("#") -> {}
                    else -> {
                        val url = resolve(baseURL, line)
                        val v = pendingVar
                        if (v != null) { variants += Variant(url, v.first, v.second); pendingVar = null } else {
                            val s = seq ?: mediaSeq
                            segments += Segment(url, pendingDur ?: target, s)
                            seq = s + 1; pendingDur = null
                        }
                    }
                }
            }
            return HlsPlaylist(variants, segments, target, mediaSeq, end, map, key)
        }

        fun attributes(s: String): Map<String, String> {
            val out = HashMap<String, String>()
            val key = StringBuilder(); val value = StringBuilder(); var inKey = true; var inQuotes = false
            fun commit() { val k = key.toString().trim(); if (k.isNotEmpty()) out[k] = value.toString(); key.setLength(0); value.setLength(0); inKey = true }
            for (c in s) {
                if (inKey) { if (c == '=') inKey = false else if (c == ',') commit() else key.append(c) }
                else { if (c == '"') inQuotes = !inQuotes else if (c == ',' && !inQuotes) commit() else value.append(c) }
            }
            commit()
            return out
        }
    }
}

/**
 * Captures a live IPTV stream to an OutputStream until a deadline (StreamRecorder.swift).
 * Raw MPEG-TS is written unchanged (lossless, plays in VLC); HLS of TS segments is concatenated; fMP4 HLS → .mp4.
 * Reconnects when providers drop long connections.
 */
class StreamRecorder(
    private val url: String,
    private val userAgent: String?,
    deadline: Instant,
    private val client: OkHttpClient = defaultClient,
    private val openOutput: (Format) -> OutputStream,
) {
    enum class Format(val ext: String) { TS("ts"), MP4("mp4") }
    data class Outcome(val bytes: Long, val format: Format?, val reconnects: Int, val error: String?, val report: String? = null)
    private class OutputFailure(cause: Exception) : IOException("Couldn't write the recording: ${cause.message}", cause)

    private val cancelled = AtomicBoolean(false)
    @Volatile private var deadline = deadline
    @Volatile private var call: Call? = null
    private var output: OutputStream? = null
    private var format: Format? = null
    @Volatile var bytes = 0L; private set
    private var reconnects = 0
    private var lastError: String? = null
    private var detectedHls = false
    private var missingSegments = 0

    private data class Feed(val link: String, val agent: String?, val label: String)
    private val feeds = mutableListOf(Feed(url, userAgent, "Primary"))
    private var index = 0
    private var accepted = -1
    private var changes = 0
    private var rejected = 0
    private var tries = 0
    private var signature: String? = null
    private var permitted: () -> Boolean = { false }
    @Volatile private var standby: WarmFeed? = null
    @Volatile private var usingWarm: WarmFeed? = null
    private var warmIndex = -1
    private var warmStarted = false
    private var pendingCheck = true
    private var finishedList = false
    private var beganMs = 0L
    private var lastData = 0L
    private var longestPause = 0L
    private val rotating get() = feeds.size > 1 && format != Format.MP4
    private val playUrl get() = XtreamPortals.playbackUrl(feeds[index].link)
    private class BadFeed : IOException("Backup format could not be verified.")
    fun configureFeeds(name: String, backups: List<com.aaron.nasmoviestv.core.livetv.LiveChannel>, allow: () -> Boolean) {
        feeds[0] = Feed(url, userAgent, name)
        for (ch in backups) if (feeds.none { it.link == ch.streamURL })
            feeds.add(Feed(ch.streamURL, ch.userAgent, ch.name))
        permitted = allow
    }

    @Synchronized fun releaseStandby() {
        standby?.close()
        standby = null
    }

    @Synchronized private fun prepareStandby() {
        if (warmStarted || !rotating || signature == null || !permitted() || cancelled.get()) return
        warmStarted = true
        val next = (index + 1) % feeds.size
        val feed = feeds[next]
        if (!feed.link.substringBefore('?').endsWith(".ts", true)) return
        val req = request(feed.link, feed.agent)
        val c = fast.newCall(req)
        warmIndex = next
        standby = WarmFeed({
            val r = c.execute()
            if (!r.isSuccessful || r.body == null) { r.close(); throw IOException("Standby unavailable") }
            r.body!!.byteStream()
        }, { c.cancel() })
    }

    @Synchronized private fun claimStandby(): WarmFeed? {
        val warm = standby ?: return null
        standby = null
        if (warmIndex == index && permitted() && warm.take()) {
            usingWarm = warm
            return warm
        }
        warm.close()
        return null
    }

    fun cancel() { cancelled.set(true); call?.cancel(); usingWarm?.close(); releaseStandby() }
    fun updateDeadline(end: Instant) { deadline = end }
    private val timeLeftMs get() = deadline.toEpochMilli() - System.currentTimeMillis()

    private val fast by lazy { client.newBuilder().connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS).followSslRedirects(false).build() }
    private val network get() = if (rotating) fast else client
    private val strictHttps by lazy { network.newBuilder().followSslRedirects(false).build() }
    private val lenient by lazy { PortalTls.lenient(network) }
    private val noFollow by lazy { PortalTls.noFollow(network) }
    private val relaxedHosts = mutableSetOf<String>()
    private val httpHosts = mutableSetOf<String>()
    private fun request(u: String, agent: String? = feeds[index].agent) = Request.Builder().url(XtreamPortals.playbackUrl(u)).header("User-Agent", agent ?: "VLC/3.0.20 LibVLC/3.0.20").build()

    private fun execute(u: String): Response {
        val host = XtreamPortals.hostOf(u)
        fun open(using: OkHttpClient, target: String): Response {
            if (cancelled.get() || timeLeftMs <= 0) throw IOException("Recording ended")
            val c = using.newCall(request(target)); call = c
            return c.execute()
        }
        val fallback = XtreamPortals.compatibilityFallback(u)
        if (host != null && fallback != null) {
            if (host in httpHosts) return open(noFollow, fallback)
            if (host in relaxedHosts) return open(lenient, u)
        }
        try { return open(if (u.startsWith("https://", ignoreCase = true)) strictHttps else network, u) }
        catch (e: IOException) {
            if (host == null || fallback == null || !XtreamPortals.isSslError(e)) throw e
            try { return open(lenient, u).also { relaxedHosts += host } }
            catch (relaxed: IOException) {
                if (!XtreamPortals.isSslError(relaxed)) throw relaxed
                return open(noFollow, fallback).also { httpHosts += host }
            }
        }
    }

    /** Blocking capture: call from Dispatchers.IO. Problems are in Outcome.error; coroutine cancellation propagates. */
    suspend fun run(): Outcome {
        var outputError: String? = null
        val timer = java.util.Timer(true)
        timer.schedule(object : java.util.TimerTask() {
            override fun run() {
                if (timeLeftMs <= 0 || cancelled.get()) { call?.cancel(); usingWarm?.close(); releaseStandby() }
                else if (standby != null && !permitted()) releaseStandby()
            }
        }, 0, 500)
        try {
            beganMs = System.currentTimeMillis()
            var emptyAttempts = 0
            while (!cancelled.get() && timeLeftMs > 0 && currentCoroutineContext().isActive) {
                val path = playUrl.substringBefore('?').lowercase()
                val before = bytes
                detectedHls = false
                pendingCheck = true
                try {
                    if (path.endsWith(".m3u8") || path.endsWith(".m3u")) runHls(playUrl)
                    else {
                        runRaw()
                        if (detectedHls) runHls(playUrl)
                    }
                } catch (e: BadFeed) {
                    rejected++
                    lastError = e.message
                }
                if (finishedList || !rotating || cancelled.get() || timeLeftMs <= 1000 || !currentCoroutineContext().isActive) break
                if (bytes == before) emptyAttempts++ else emptyAttempts = 0
                if (lastError == null) lastError = "Feed ended early."
                if (emptyAttempts == 0) delay(200L)
                index = (index + 1) % feeds.size
                tries++
                reconnects++
                if (emptyAttempts >= feeds.size) delay(minOf(5000L, emptyAttempts * 500L, timeLeftMs.coerceAtLeast(0)))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            outputError = e.message ?: "Recording failed."
        } finally {
            timer.cancel()
            usingWarm?.close()
            releaseStandby()
            runCatching { output?.flush() }.onFailure { outputError = "Couldn't flush the recording: ${it.message}" }
            runCatching { output?.close() }.onFailure { outputError = "Couldn't close the recording: ${it.message}" }
            output = null
        }
        val error = listOfNotNull(outputError, lastError,
            if (missingSegments > 0) "Missing $missingSegments HLS segment(s)." else null)
            .distinct().joinToString(" ").ifEmpty { if (bytes == 0L) "No data received" else "" }
        val seconds = (System.currentTimeMillis() - beganMs).coerceAtLeast(1) / 1000.0
        val rate = java.lang.String.format(java.util.Locale.ROOT, "%.1f", bytes * 8.0 / seconds / 1e6)
        val report = if (feeds.size <= 1) null else buildString {
            append("$rate Mbps average · $tries retries · $changes feed changes")
            if (accepted >= 0) append(" · Last: " + feeds[accepted].label.substringBefore("://").take(64))
            if (rejected > 0) append(" · $rejected incompatible attempts")
            if (tries > 0 && longestPause > 0) append(" · Longest write gap ${longestPause / 1000}s")
        }
        return Outcome(bytes, format, reconnects, error.ifEmpty { null }, report)
    }

    private fun write(buf: ByteArray, len: Int, fmt: Format) {
        if (format != null && format != fmt) throw BadFeed()
        if (pendingCheck && feeds.size > 1) {
            if (fmt == Format.TS) {
                val layout = FeedPolicy.layout(buf, len)
                if (accepted != index && (index != 0 || accepted >= 0) &&
                    (layout == null || (accepted >= 0 && layout != signature))) throw BadFeed()
                if (layout == null && (len < 188 || buf[0] != 0x47.toByte())) throw BadFeed()
                if (accepted < 0) signature = layout
            } else if (accepted >= 0 && index != accepted) throw BadFeed()
            pendingCheck = false
        }
        try {
            if (output == null) { output = openOutput(fmt); format = fmt }
            output!!.write(buf, 0, len)
            if (accepted >= 0 && accepted != index) changes++
            accepted = index
            val now = System.currentTimeMillis()
            if (lastData > 0) longestPause = maxOf(longestPause, now - lastData)
            lastData = now
            bytes += len
            lastError = null
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw OutputFailure(e) }
    }

    private fun readRaw(input: java.io.InputStream) {
        val buf = ByteArray(188 * if (rotating) 1400 else 350)
        var used = 0
        var first = true
        val started = System.nanoTime()
        while (!cancelled.get() && timeLeftMs > 0) {
            val n = input.read(buf, used, buf.size - used)
            if (n < 0) break
            if (n == 0) continue
            used += n
            if (first && used >= 7 && HlsPlaylist.looksLikeHls(buf, used)) { detectedHls = true; return }
            if (first && rotating && used < buf.size && System.nanoTime() - started < 2_000_000_000L &&
                (used < 188 * 16 || FeedPolicy.layout(buf, used) == null)) continue
            val count = if (rotating) used - used % 188 else used
            if (count == 0) continue
            write(buf, count, Format.TS)
            if (first) { first = false; runCatching { prepareStandby() } }
            used -= count
            if (used > 0) buf.copyInto(buf, 0, count, count + used)
        }
        val whole = used - used % 188
        if (whole > 0 && !cancelled.get()) write(buf, whole, Format.TS)
    }

    private suspend fun runRaw() {
        var attempts = 0
        while (!cancelled.get() && timeLeftMs > 1000 && !detectedHls && currentCoroutineContext().isActive) {
                try {
                    val warm = claimStandby()
                    if (warm != null) {
                        try { warm.use { readRaw(it) } } finally { usingWarm = null }
                    } else execute(playUrl).use { r ->
                        if (!r.isSuccessful) { lastError = "The stream answered HTTP ${r.code}."; return@use }
                        if (r.header("Content-Type")?.contains("mpegurl", true) == true) { detectedHls = true; return@use }
                        readRaw(r.body!!.byteStream())
                    }
                } catch (e: BadFeed) { throw e }
                catch (e: OutputFailure) { throw e }
                catch (e: IOException) {
                    if (!cancelled.get() && timeLeftMs > 0) lastError = e.message ?: e.javaClass.simpleName
                }
                if (detectedHls || cancelled.get() || timeLeftMs <= 1000) break
                if (lastError == null) lastError = "The stream stopped before the scheduled end."
                if (rotating) return
                attempts++; reconnects++
                delay(minOf(10, attempts) * 1000L)
        }
    }

    private fun fetch(u: String): ByteArray {
        if (cancelled.get() || timeLeftMs <= 0) throw IOException("Recording ended")
        execute(u).use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body!!.bytes()
        }
    }

    private suspend fun runHls(start: String) {
        var playlistURL = start
        var lastSeq: Int? = null
        var first = true
        var failures = 0
        var fmt = Format.TS
        var progressAt = System.nanoTime()
        while (!cancelled.get() && timeLeftMs > 0 && currentCoroutineContext().isActive) {
            try {
                var pl = HlsPlaylist.parse(String(fetch(playlistURL), Charsets.UTF_8), playlistURL)
                if (pl.isMaster) pl.bestVariant?.let { best ->
                    playlistURL = best.url
                    pl = HlsPlaylist.parse(String(fetch(playlistURL), Charsets.UTF_8), playlistURL)
                }
                if (rotating && pl.mapURL != null && format == Format.TS) throw BadFeed()
                if (bytes > 0 && rotating && pl.endList) throw BadFeed()
                if (pl.isEncrypted) { lastError = "This channel's stream is encrypted (HLS AES), which the recorder can't save."; return }
                var segs = pl.segments
                if (first) {
                    pl.mapURL?.let { fmt = Format.MP4; val d = fetch(it); write(d, d.size, fmt) }
                    if (!pl.endList) segs = segs.takeLast(if (bytes > 0) 1 else 3)
                    lastSeq = segs.firstOrNull()?.sequence?.minus(1)
                    first = false
                }
                val oldest = segs.firstOrNull()?.sequence
                if (oldest != null && lastSeq != null && oldest > lastSeq + 1) {
                    missingSegments += oldest - lastSeq - 1
                    lastSeq = oldest - 1
                }
                for (seg in segs) {
                    if (lastSeq != null && seg.sequence <= lastSeq) continue
                    if (cancelled.get() || timeLeftMs <= 0) break
                    var data: ByteArray? = null
                    repeat(if (rotating) 1 else 3) {
                        if (data == null && !cancelled.get() && timeLeftMs > 0) {
                            try { data = fetch(seg.url).takeIf { it.isNotEmpty() } } catch (_: IOException) { }
                        }
                    }
                    if (data == null) {
                        if (cancelled.get() || timeLeftMs <= 0) break
                        lastError = "Couldn't retrieve an HLS segment."
                        if (rotating) return
                        if (!pl.endList) break // retry while it is still in the live playlist window
                        missingSegments++
                        lastSeq = seg.sequence
                    } else {
                        val segmentData = requireNotNull(data)
                        write(segmentData, segmentData.size, fmt)
                        progressAt = System.nanoTime()
                        lastSeq = seg.sequence
                    }
                }
                failures = 0
                if (pl.endList) { finishedList = true; return }
                if (rotating && (System.nanoTime() - progressAt) / 1e9 > maxOf(12.0, pl.targetDuration * 3)) {
                    lastError = "HLS playlist stopped advancing."
                    return
                }
                delay((maxOf(1.0, minOf(pl.targetDuration / 2, 5.0)) * 1000).toLong())
            } catch (e: BadFeed) { throw e }
            catch (e: OutputFailure) { throw e }
            catch (e: IOException) {
                if (cancelled.get() || timeLeftMs <= 0) return
                if (rotating) { lastError = "HLS stream unavailable."; return }
                failures++; reconnects++; lastError = e.message
                if (failures > 30) return
                delay(minOf(10, failures * 2) * 1000L)
            }
        }
    }

    companion object {
        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()
        }
    }
}
