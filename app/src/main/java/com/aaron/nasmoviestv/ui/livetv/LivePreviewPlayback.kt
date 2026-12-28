package com.aaron.nasmoviestv.ui.livetv

import android.net.Uri
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.livetv.XtreamPortals
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer

/** Resolve the optional compatibility URL only after the configured URL has failed. */
internal fun livePreviewUrls(url: String): Sequence<String> = sequence {
    val primary = XtreamPortals.playbackUrl(url)
    yield(primary)
    XtreamPortals.compatibilityFallback(primary)?.takeIf { it != primary }?.let { yield(it) }
}

/** Guide and sports use the same live media URL, request headers and configurable cache. */
internal fun livePreviewMedia(vlc: LibVLC, channel: LiveChannel, url: String, cacheMs: Int): Media {
    val media = Media(vlc, Uri.parse(url))
    try {
        media.setHWDecoderEnabled(true, false)
        media.addOption(":network-caching=$cacheMs")
        media.addOption(":live-caching=$cacheMs")
        channel.userAgent?.let { media.addOption(":http-user-agent=$it") }
        channel.referrer?.let { media.addOption(":http-referrer=$it") }
        return media
    } catch (e: Exception) {
        media.release()
        throw e
    }
}

/** Some live demuxers never expose a useful media time. VLC output statistics can still report progress. */
internal fun livePreviewOutputCount(player: MediaPlayer): Long? {
    val media = runCatching { player.media }.getOrNull() ?: return null
    return try {
        media.stats?.let { it.displayedPictures.toLong() + it.playedAbuffers }
    } catch (_: Exception) {
        null
    } finally {
        runCatching { media.release() }
    }
}

/** Detect startup failures and sustained buffering or a previously advancing live input that has stopped. */
internal class LivePreviewWatchdog {
    private var startedAt = 0L
    private var playing = false
    private var bufferingSince: Long? = null
    private var previousTime: Long? = null
    private var previousOutput: Long? = null
    private var lastAdvance: Long? = null

    fun start(now: Long) {
        startedAt = now
        playing = false
        bufferingSince = null
        previousTime = null
        previousOutput = null
        lastAdvance = null
    }

    fun playing(now: Long) {
        playing = true
        bufferingSince = null
        if (lastAdvance != null) lastAdvance = now
    }

    fun buffering(percent: Float, now: Long) {
        if (percent >= 100f) bufferingSince = null
        else if (bufferingSince == null) bufferingSince = now
    }

    fun timeChanged(time: Long, now: Long): Boolean {
        if (time < 0L) return false
        val previous = previousTime
        previousTime = time
        return if (previous != null && time != previous) advanced(now) else false
    }

    fun outputChanged(count: Long, now: Long): Boolean {
        if (count < 0L) return false
        val previous = previousOutput
        previousOutput = count
        // A positive first sample also establishes that this input exposes real output counters.
        return if (previous?.let { count > it } ?: (count > 0L)) advanced(now) else false
    }

    private fun advanced(now: Long): Boolean {
        lastAdvance = now
        bufferingSince = null
        return true
    }

    fun expired(now: Long): Boolean =
        !playing && now - startedAt >= 15_000L ||
            bufferingSince?.let { now - it >= 20_000L } == true ||
            lastAdvance?.let { now - it >= 20_000L } == true
}
