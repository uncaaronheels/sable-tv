package com.aaron.nasmoviestv.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.ui.PlayRequest

/** Where the one libVLC player is drawn: full screen, the Guide's live preview, or the docked tile at the top of a tab. */
enum class PlayerMode { FULL, PREVIEW, DOCK }

data class DockedNextEpisode(val label: String, val seconds: Int, val cancel: () -> Unit)

/**
 * The single playback session, hosted above the screens (AppRoot) so video keeps playing while browsing.
 * Live TV shrinks into the Guide's preview window on Back; movies/episodes dock at the top of the current tab.
 */
class PlaybackController {
    data class Session(val id: Long, val request: PlayRequest)
    private var nextId = 1L

    var session by mutableStateOf<Session?>(null); private set
    var mode by mutableStateOf(PlayerMode.FULL)
    /** Root-coordinates rectangle of the Guide's preview window, when the Guide is showing. */
    var previewBounds by mutableStateOf<Rect?>(null)
    /** Root-coordinates rectangle of the docked "now playing" video tile at the top of the content area. */
    var dockBounds by mutableStateOf<Rect?>(null)
    var dockedNextEpisode by mutableStateOf<DockedNextEpisode?>(null)
    var dockedMessage by mutableStateOf<String?>(null)
    val dockFocus = FocusRequester()
    val previewFocus = FocusRequester()
    var liveSwitch by mutableStateOf<Triple<List<LiveChannel>, Int, Long>?>(null); private set
    var currentLiveKey by mutableStateOf<String?>(null)
    var currentLiveChannel by mutableStateOf<LiveChannel?>(null)
    var showGuide: () -> Unit = {}
    var explicitCloseHandler: (() -> Unit)? = null
    var explicitCloseTick by mutableStateOf(0); private set
    var previewSuppressed by mutableStateOf(false); private set

    /** A remote or on-screen command, distinct from navigating Back out of full screen. */
    fun requestClose() {
        if (session == null) return
        explicitCloseTick++
        previewSuppressed = true
        explicitCloseHandler?.invoke() ?: close()
    }


    val isLive get() = session?.request is PlayRequest.Live
    val title: String
        get() = when (val r = session?.request) {
            is PlayRequest.File -> r.title
            is PlayRequest.Url -> r.title
            is PlayRequest.Live -> currentLiveChannel?.name ?: currentLiveKey?.let { k -> r.channels.firstOrNull { it.key == k }?.name } ?: r.channels.getOrNull(r.index)?.name ?: "Live TV"
            null -> ""
        }

    val effectiveMode: PlayerMode get() = when (mode) {
        PlayerMode.FULL -> PlayerMode.FULL
        PlayerMode.PREVIEW -> if (previewBounds != null) PlayerMode.PREVIEW else PlayerMode.DOCK
        PlayerMode.DOCK -> if (previewBounds != null) PlayerMode.PREVIEW else PlayerMode.DOCK
    }

    val docked get() = session != null && effectiveMode == PlayerMode.DOCK

    fun play(r: PlayRequest) {
        previewSuppressed = false
        setSession(r)
        mode = PlayerMode.FULL
    }
    fun close() {
        setSession(null)
        mode = PlayerMode.FULL
    }

    /** Replace only the originating session, preserving the user's current presentation. */
    internal fun replace(expectedId: Long?, request: PlayRequest): Boolean {
        if (expectedId == null || session?.id != expectedId) return false
        setSession(request)
        return true
    }

    private fun setSession(request: PlayRequest?) {
        liveSwitch = null
        currentLiveKey = null
        currentLiveChannel = null
        dockedNextEpisode = null
        dockedMessage = null
        session = request?.let { Session(nextId++, it) }
    }
    fun switchLive(channels: List<LiveChannel>, index: Int) { liveSwitch = Triple(channels, index, nextId++) }
    fun backFromLive(): Boolean {
        val live = session?.request as? PlayRequest.Live ?: return false
        if (mode != PlayerMode.FULL) return false
        if (live.returnToOriginOnBack) {
            // The originating screen stayed mounted behind playback; closing restores its focus and scroll.
            requestClose()
            return true
        }
        return showLivePreview()
    }
    fun showLivePreview(): Boolean {
        if (!isLive || mode != PlayerMode.FULL) return false
        mode = PlayerMode.PREVIEW
        showGuide()
        return true
    }
    fun expandLivePreview(): Boolean {
        if (!isLive || mode != PlayerMode.PREVIEW) return false
        mode = PlayerMode.FULL
        return true
    }
    fun dock() { if (session != null) mode = PlayerMode.DOCK }
}

val LocalPlayback = staticCompositionLocalOf<PlaybackController> { error("No playback") }
