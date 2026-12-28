package com.aaron.nasmoviestv.ui.player

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Download
import com.aaron.nasmoviestv.ui.realdebrid.RdDownloadFlow
import com.aaron.nasmoviestv.ui.realdebrid.RdDownloadHost
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.MainActivity
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.TimeFormat
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.livetv.XtreamPortals
import com.aaron.nasmoviestv.data.SmbPlayback
import com.aaron.nasmoviestv.repo.LibraryRepository
import com.aaron.nasmoviestv.storage.Destinations
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.PlayRequest
import com.aaron.nasmoviestv.ui.Route
import com.aaron.nasmoviestv.ui.catalog.StreamPlay
import com.aaron.nasmoviestv.ui.catalog.atPosition
import com.aaron.nasmoviestv.ui.catalog.catalogTarget
import com.aaron.nasmoviestv.ui.catalog.catalogContext
import com.aaron.nasmoviestv.ui.catalog.nextCatalogEpisode
import com.aaron.nasmoviestv.ui.catalog.sourceAttempts
import com.aaron.nasmoviestv.ui.catalog.sourceIdentity
import com.aaron.nasmoviestv.ui.components.AppDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.ChannelLogo
import com.aaron.nasmoviestv.ui.components.LivePill
import com.aaron.nasmoviestv.ui.components.MenuOption
import com.aaron.nasmoviestv.ui.components.OptionsDialog
import com.aaron.nasmoviestv.ui.components.ProgressBar
import com.aaron.nasmoviestv.ui.components.RecordFlowHost
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.rememberRecordFlow
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val DECODER_START_TIMEOUT = "The decoder is taking too long. Choose another stream or close the player."

private data class PlayerTrack(val id: Int, val name: String)
private data class PlayerTrackSnapshot(
    val audio: List<PlayerTrack> = emptyList(), val subtitles: List<PlayerTrack> = emptyList(),
    val audioId: Int = -1, val subtitleId: Int = -1,
)

private data class PlaybackInput(
    val sessionId: Long?,
    val resumeId: String?,
    val title: String,
    val progress: PlaybackProgress,
    var durationMs: Long = 0L,
    var outputCount: Long? = null,
    var stableSinceMs: Long? = null,
)

/**
 * Full-screen libVLC player. libVLC (not ExoPlayer) because it plays everything on the NAS — MKV with
 * DTS/TrueHD/PGS, AVI, raw MPEG-TS recordings, flaky IPTV HLS/TS — and reads smb:// itself, so NAS files
 * stream without a server. ExoPlayer would need FFmpeg extensions + an SMB DataSource and still miss formats.
 */
@Composable
fun PlayerScreen(request: PlayRequest, pb: PlaybackController) {
    // A new playback session gets its own VLC listener, timer and progress state. Docking retains the session.
    key(pb.session?.id) { PlayerSession(request, pb) }
}

@Composable
private fun PlayerSession(request: PlayRequest, pb: PlaybackController) {
    val app = LocalApp.current
    DisposableEffect(app.recorder) {
        app.recorder.playerOpened()
        onDispose { app.recorder.playerClosed() }
    }
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    val settings by app.settings.state.collectAsState()
    val focus = remember { FocusRequester() }
    val recordFlow = rememberRecordFlow()
    val downloadFlow = remember { RdDownloadFlow() }
    val download = (request as? PlayRequest.Url)?.nasDownload

    val libVlc = remember {
        LibVLC(ctx, arrayListOf("--network-caching=${settings.networkCachingMs}", "--http-reconnect", "--audio-time-stretch",
            "--sub-autodetect-file", "--avcodec-skiploopfilter=0"))
    }
    val player = remember { MediaPlayer(libVlc) }
    var pfd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }

    val sessionId = pb.session?.id
    val guideLiveRequest = request as? PlayRequest.Live
    var liveRequest by remember(sessionId) { mutableStateOf(guideLiveRequest) }
    val liveIndex = liveRequest?.index ?: 0
    val liveChannels = liveRequest?.channels.orEmpty()
    val liveChannel = liveChannels.getOrNull(liveIndex)
    val failedFeeds = remember(sessionId) { mutableSetOf<String>() }
    val mode = pb.effectiveMode
    val full = mode == PlayerMode.FULL
    val isLive = request is PlayRequest.Live
    val target = request.catalogTarget
    val requestStartAt = when (request) { is PlayRequest.File -> request.startAt; is PlayRequest.Url -> request.startAt; is PlayRequest.Live -> 0.0 }

    var position by remember { mutableLongStateOf(0L) }
    var length by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var intendsPlayback by remember { mutableStateOf(true) }
    var activeInput by remember { mutableStateOf<PlaybackInput?>(null) }
    var buffering by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var overlay by remember { mutableStateOf(true) }
    var overlayAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var tracksMenu by remember { mutableStateOf(false) }
    var playerMenu by remember { mutableStateOf(false) }
    var streamPicker by remember(sessionId) { mutableStateOf(false) }
    var switchPressAt by remember(sessionId) { mutableStateOf<Long?>(null) }
    var downloadFirst by remember { mutableStateOf(false) }
    val downloadKeys = remember(request) { DownloadMenuKeys() }
    var audioSyncOpen by remember { mutableStateOf(false) }
    var triedProxy by remember { mutableStateOf(false) }
    var triedHttp by remember { mutableStateOf(false) }
    var playUrl by remember { mutableStateOf<String?>(null) }
    var liveRetryAttempts by remember { mutableIntStateOf(0) }
    var vodRetryAttempted by remember { mutableStateOf(false) }
    var attemptedRecovery by remember { mutableStateOf(false) }
    var retryEpoch by remember { mutableIntStateOf(0) }
    var inputGeneration by remember { mutableLongStateOf(0L) }
    val nativeGeneration = remember { PlayerWorkGeneration() }
    var nativeStarting by remember { mutableStateOf(false) }
    var nativeStartAtMs by remember { mutableLongStateOf(0L) }
    var tracksRefresh by remember { mutableStateOf(true) }
    var syncRefresh by remember { mutableStateOf(true) }
    var trackSnapshot by remember { mutableStateOf(PlayerTrackSnapshot()) }
    var viewScale by remember { mutableStateOf(MediaPlayer.ScaleType.SURFACE_BEST_FIT) }

    // These operations may block on a hardware decoder or native VLC lock.
    fun command(operation: () -> Unit) {
        val generation = inputGeneration
        PlayerNativeQueue.scope.launch {
            if (nativeGeneration.accepts(generation)) runCatching { operation() }
        }
    }
    val eventSink = remember { java.util.concurrent.atomic.AtomicReference<(MediaPlayer.Event) -> Unit>({}) }
    var ended by remember { mutableStateOf(false) }
    var nextRequested by remember { mutableStateOf(false) }
    var nextStatus by remember { mutableStateOf<String?>(null) }
    var nextJob by remember { mutableStateOf<Job?>(null) }
    val fileNext = (request as? PlayRequest.File)?.queue?.firstOrNull()
    val candidate = request.nextCatalogEpisode
    val nextLabel = fileNext?.second ?: candidate?.label
    val hasNext = nextLabel != null
    fun goNext() { if (hasNext) { nextRequested = true; intendsPlayback = false; command { player.pause() }; ended = true } }
    var nowNext by remember { mutableStateOf<List<EpgProgramme>>(emptyList()) }
    var seekTarget by remember { mutableStateOf<Long?>(null) }
    var subtitlesTouched by remember { mutableStateOf(false) }
    var audioTouched by remember { mutableStateOf(false) }
    var manualAudioId by remember { mutableStateOf<Int?>(null) }
    var manualSubtitleId by remember { mutableStateOf<Int?>(null) }

    fun showOverlay() { overlay = true; overlayAt = System.currentTimeMillis() }
    fun setPlaybackIntent(play: Boolean) {
        intendsPlayback = play
        activeInput?.progress?.deferTimeout(SystemClock.elapsedRealtime())
        command { if (play) player.play() else player.pause() }
    }

    val title: String = when (request) {
        is PlayRequest.File -> request.title
        is PlayRequest.Url -> request.title
        is PlayRequest.Live -> liveChannels.getOrNull(liveIndex)?.name ?: "Live TV"
    }
    val resumeId: String? = when (request) {
        is PlayRequest.File -> request.item.id
        is PlayRequest.Url -> request.resumeId
        else -> null
    }

    fun currentInput() = activeInput?.takeIf { it.sessionId == sessionId && pb.session?.id == sessionId }

    fun savePlaybackProgress(input: PlaybackInput? = activeInput) {
        val id = input?.resumeId ?: return
        val positionMs = input.progress.confirmedPositionMs ?: return
        if (input.durationMs > 0) app.library.saveProgress(id, input.title, positionMs / 1000.0, input.durationMs / 1000.0)
    }

    fun markPlaybackCompleted() {
        val input = currentInput() ?: return
        if (input.progress.confirmedPositionMs == null) return
        input.progress.markCompleted(input.durationMs)
        savePlaybackProgress(input)
    }

    fun mediaFor(item: LibraryItem, proxy: Boolean): Media {
        when (item.sourceId) {
            Destinations.SHIELD_FILE -> return Media(libVlc, item.path)
            Destinations.SHIELD_DOC -> {
                val fd = ctx.contentResolver.openFileDescriptor(Uri.parse(item.path), "r") ?: error("Can't open the file on the Shield drive")
                pfd?.close(); pfd = fd
                return Media(libVlc, fd.fileDescriptor)
            }
        }
        val smb = app.library.client(item.sourceId) ?: error("This NAS isn't set up any more.")
        if (proxy) return Media(libVlc, Uri.parse(app.smbProxy.urlFor(smb, item.path)))
        val m = Media(libVlc, Uri.parse(smb.source.mediaUrl(item.path)))
        if (smb.source.username.isNotBlank()) {
            m.addOption(":smb-user=${smb.source.username}")
            m.addOption(":smb-pwd=${app.secure.get(com.aaron.nasmoviestv.data.SecureStore.smbPassword(smb.source.id)) ?: ""}")
            if (smb.source.domain.isNotBlank()) m.addOption(":smb-domain=${smb.source.domain}")
        }
        return m
    }

    // The setting and Playing events request one paced worker update rather than touching VLC in callbacks.
    LaunchedEffect(settings.audioSyncMs) { syncRefresh = true }

    fun start(media: Media, startMs: Long, httpVod: Boolean = false, liveCacheMs: Int? = null) {
        savePlaybackProgress()
        val generation = nativeGeneration.next()
        inputGeneration = generation
        val cache = liveCacheMs ?: app.settings.value.networkCachingMs
        val audioLanguage = PlayerOptions.audioLanguageOption(app.settings.value.preferredAudioLang)
        val subtitleLanguage = PlayerOptions.subtitleLanguageOption(app.settings.value.preferredSubtitleLang)
        activeInput = PlaybackInput(sessionId, resumeId, title, PlaybackProgress(startMs, SystemClock.elapsedRealtime(), allowClockReset = isLive))
        position = startMs; length = 0L; playing = false; seekTarget = null
        trackSnapshot = PlayerTrackSnapshot(); tracksRefresh = true; syncRefresh = true
        nativeStarting = true; nativeStartAtMs = SystemClock.elapsedRealtime()
        intendsPlayback = true; error = null; buffering = true; ended = false
        PlayerNativeQueue.scope.launch {
            val result = runCatching {
                if (!nativeGeneration.accepts(generation)) return@runCatching
                player.setEventListener(null)
                player.stop()
                if (!nativeGeneration.accepts(generation)) return@runCatching
                media.setHWDecoderEnabled(true, false)
                if (httpVod) PlayerOptions.vodHttpMediaOptions(cache).forEach { media.addOption(it) }
                else media.addOption(":network-caching=$cache")
                if (startMs > 0) media.addOption(":start-time=${startMs / 1000.0}")
                audioLanguage?.let { media.addOption(it) }
                media.addOption(subtitleLanguage)
                player.media = media
                player.setEventListener { event ->
                    if (nativeGeneration.accepts(generation) && pb.session?.id == sessionId) eventSink.get().invoke(event)
                }
                if (nativeGeneration.accepts(generation)) player.play()
            }
            runCatching { media.release() }
            withContext(Dispatchers.Main.immediate) {
                if (nativeGeneration.accepts(generation) && pb.session?.id == sessionId) {
                    nativeStarting = false
                    if (error == DECODER_START_TIMEOUT) { error = null; attemptedRecovery = false }
                    currentInput()?.progress?.deferTimeout(SystemClock.elapsedRealtime())
                    result.onFailure { error = it.message ?: "Couldn't open this file" }
                }
            }
        }
    }

    fun startLive(ch: LiveChannel, url: String, cacheMs: Int) {
        playUrl = url
        val media = Media(libVlc, Uri.parse(url))
        ch.userAgent?.let { media.addOption(":http-user-agent=$it") }
        ch.referrer?.let { media.addOption(":http-referrer=$it") }
        media.addOption(":live-caching=$cacheMs")
        start(media, 0, liveCacheMs = cacheMs)
    }

    fun load(proxy: Boolean = false, restartMs: Long = (requestStartAt * 1000).toLong()) {
        try {
            when (request) {
                is PlayRequest.File -> {
                    playUrl = null
                    val useProxy = proxy || app.settings.value.smbPlayback == SmbPlayback.PROXY
                    triedProxy = useProxy
                    start(mediaFor(request.item, useProxy), restartMs)
                }
                is PlayRequest.Url -> {
                    playUrl = XtreamPortals.playbackUrl(request.url)
                    start(Media(libVlc, Uri.parse(playUrl)), restartMs, httpVod = true)
                }
                is PlayRequest.Live -> {
                    val ch = liveChannel ?: error("No channel selected.")
                    startLive(ch, XtreamPortals.playbackUrl(ch.streamURL),
                        PlayerOptions.liveTuneCacheMs(app.settings.value.networkCachingMs, fast = true))
                }
            }
        } catch (e: Exception) { error = e.message ?: "Couldn't open this file" }
    }

    val onPlayerEvent: (MediaPlayer.Event) -> Unit = { ev ->
        if (pb.session?.id == sessionId) {
            when (ev.type) {
                MediaPlayer.Event.Playing -> { playing = true; buffering = false; tracksRefresh = true; syncRefresh = true }
                MediaPlayer.Event.ESSelected -> {
                    tracksRefresh = true
                    if (ev.esChangedType == org.videolan.libvlc.interfaces.IMedia.Track.Type.Audio) syncRefresh = true
                }
                MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted -> { tracksRefresh = true }
                MediaPlayer.Event.Paused, MediaPlayer.Event.Stopped -> playing = false
                MediaPlayer.Event.Buffering -> { buffering = ev.buffering < 100f }
                MediaPlayer.Event.TimeChanged -> {
                    if (ev.timeChanged >= 0) position = ev.timeChanged
                    val input = currentInput()
                    if (input != null && playing && intendsPlayback && seekTarget == null && error == null && !ended) {
                        val firstAdvance = input.progress.confirmedPositionMs == null
                        input.progress.observe(position, SystemClock.elapsedRealtime())
                        if (input.progress.confirmedPositionMs != null && firstAdvance) {
                            StreamPlay.recordPlayback(request.sourceIdentity, true)
                            val id = input.resumeId
                            val ref = request.catalogContext
                            if (ref != null && id != null) app.catalog.rememberContinue(id, ref)
                        }
                        if (buffering && input.progress.confirmedPositionMs == position) buffering = false
                    }
                }
                MediaPlayer.Event.LengthChanged -> {
                    length = ev.lengthChanged
                    if (length > 0) currentInput()?.durationMs = length
                }
                MediaPlayer.Event.EndReached -> {
                    playing = false
                    when {
                        isLive -> error = "The live stream ended."
                        currentInput()?.let { !it.progress.reachedEnd(it.durationMs) } != false -> error = "The stream ended early."
                        else -> ended = true
                    }
                }
                MediaPlayer.Event.EncounteredError -> {
                    playing = false
                    if (error == null) error = "Playback failed."
                }
            }
        }
    }
    SideEffect { eventSink.set(onPlayerEvent) }
    DisposableEffect(Unit) {
        (ctx as? MainActivity)?.keepScreenOn(true)
        onDispose {
            // Pending work observes the changed generation. Release after the serialized native commands have finished.
            nativeGeneration.next()
            (ctx as? MainActivity)?.keepScreenOn(false)
            savePlaybackProgress()
            val descriptor = pfd
            PlayerNativeQueue.scope.launch {
                runCatching { player.setEventListener(null); player.stop() }
                withContext(Dispatchers.Main.immediate) { runCatching { player.detachViews() } }
                runCatching { player.release() }; runCatching { libVlc.release() }
                runCatching { descriptor?.close() }
            }
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, sessionId) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && pb.session?.id == sessionId) pb.requestClose()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(sessionId, liveChannel?.key, liveChannel?.streamURL) {
        if (isLive) {
            liveRetryAttempts = 0; triedHttp = false; attemptedRecovery = false; audioTouched = false; subtitlesTouched = false; manualAudioId = null; manualSubtitleId = null
            pb.currentLiveKey = liveChannel?.key
            pb.currentLiveChannel = liveChannel
        }
        load(); showOverlay()
        if (pb.effectiveMode == PlayerMode.FULL) { delay(80); runCatching { focus.requestFocus() } }
    }

    // Periodic resume save + overlay auto-hide + live now/next.
    LaunchedEffect(sessionId) {
        var n = 0
        while (isActive) {
            delay(1000); n++
            if (overlay && !tracksMenu && !playerMenu && !streamPicker && !audioSyncOpen && System.currentTimeMillis() - overlayAt > 5000 && playing) overlay = false
            if (n % 10 == 0 && playing && !ended && error == null) savePlaybackProgress(currentInput())
        }
    }
    if (isLive) LaunchedEffect(liveChannel?.key) {
        val ch = liveChannel ?: return@LaunchedEffect
        nowNext = emptyList()
        val now = Instant.now()
        nowNext = withContext(Dispatchers.IO) {
            var m = app.liveTv.programmes(listOf(ch), now, now.plusSeconds(6 * 3600))
            if (m[ch.key].isNullOrEmpty()) { app.liveTv.fillShortEpg(ch); m = app.liveTv.programmes(listOf(ch), now, now.plusSeconds(6 * 3600)) }
            m[ch.key].orEmpty().filter { it.end.isAfter(now) }.take(2)
        }
    }
    var countDown by remember { mutableIntStateOf(0) }
    var nextCancelled by remember { mutableStateOf(false) }
    val cancelNext: () -> Unit = remember { { nextCancelled = true; countDown = 0; nextJob?.cancel(); pb.requestClose() } }
    val nextFocus = remember { FocusRequester() }
    var recoveringSource by remember { mutableStateOf(false) }
    var waitingForStream by remember { mutableStateOf(false) }
    SideEffect {
        if (pb.session?.id == sessionId) {
            pb.dockedNextEpisode = nextLabel?.takeIf { countDown > 0 }?.let { DockedNextEpisode(it, countDown, cancelNext) }
            pb.dockedMessage = nextStatus ?: when {
                recoveringSource -> "Reconnecting…"
                error != null -> error
                buffering || waitingForStream -> "Loading…"
                !intendsPlayback && !ended -> "Paused"
                else -> null
            }
        }
    }
    LaunchedEffect(sessionId) {
        while (isActive) {
            delay(250L)
            val input = currentInput() ?: continue
            if (error != null || ended) { waitingForStream = false; continue }
            val now = SystemClock.elapsedRealtime()
            if (nativeStarting) {
                input.progress.deferTimeout(now)
                val elapsed = now - nativeStartAtMs
                waitingForStream = elapsed >= 12_000L
                if (elapsed >= 20_000L) { attemptedRecovery = true; error = DECODER_START_TIMEOUT; buffering = false }
                continue
            }
            if (!intendsPlayback || streamPicker || seekTarget != null) {
                input.progress.deferTimeout(now)
                waitingForStream = false
                continue
            }
            if (isLive && playing) {
                val generation = inputGeneration
                val output = withContext(PlayerNativeQueue.dispatcher) {
                    if (!nativeGeneration.accepts(generation)) null else runCatching {
                        val media = player.media
                        try { media?.stats?.let { it.displayedPictures.toLong() + it.playedAbuffers } } finally { media?.release() }
                    }.getOrNull()
                }
                if (!nativeGeneration.accepts(generation) || currentInput() !== input) continue
                if (output != null) {
                    if (input.outputCount?.let { output > it } == true) input.progress.observeOutput(now)
                    input.outputCount = output
                }
                if (!input.progress.waitingForPlayback(now)) {
                    val since = input.stableSinceMs ?: now.also { input.stableSinceMs = it }
                    if (now - since >= 60_000) liveRetryAttempts = 0
                } else input.stableSinceMs = null
            }
            waitingForStream = input.progress.waitingForPlayback(now)
            when (input.progress.timeout(now)) {
                PlaybackProgress.Timeout.STARTUP -> error = "Playback did not start in time."
                PlaybackProgress.Timeout.STALLED -> error = "Playback stopped advancing."
                null -> Unit
            }
        }
    }
    LaunchedEffect(error, sessionId, liveChannel?.key, streamPicker, intendsPlayback, retryEpoch) {
        val failure = error ?: return@LaunchedEffect
        if (ended || streamPicker || attemptedRecovery || !intendsPlayback) return@LaunchedEffect
        recoveringSource = true; buffering = true
        try {
            val progress = currentInput()?.progress
            val restartMs = progress?.confirmedPositionMs ?: progress?.startAtMs ?: (requestStartAt * 1000).toLong()
            savePlaybackProgress()
            val generation = inputGeneration
            withContext(PlayerNativeQueue.dispatcher) {
                if (nativeGeneration.accepts(generation)) runCatching { player.setEventListener(null); player.stop() }
            }
            if (!nativeGeneration.accepts(generation)) return@LaunchedEffect
            playing = false
            when {
                isLive -> {
                    val ch = liveChannel ?: return@LaunchedEffect
                    val url = playUrl ?: XtreamPortals.playbackUrl(ch.streamURL)
                    if (liveRetryAttempts >= 2) {
                        failedFeeds += ch.streamURL
                        val alternate = app.finder.alternatives(ch.key).firstOrNull { it.streamURL !in failedFeeds }
                        if (alternate != null && pb.session?.id == sessionId) {
                            val queue = (liveChannels + alternate).distinctBy { it.key }
                            liveRequest = liveRequest?.copy(channels = queue, index = queue.indexOfFirst { it.key == alternate.key })
                            android.widget.Toast.makeText(ctx, "Trying " + alternate.name, android.widget.Toast.LENGTH_SHORT).show()
                        } else { attemptedRecovery = true; buffering = false }
                        return@LaunchedEffect
                    }
                    liveRetryAttempts++
                    delay(liveRetryAttempts * 750L)
                    if (pb.session?.id != sessionId || liveRequest?.channels?.getOrNull(liveRequest?.index ?: 0)?.key != ch.key) return@LaunchedEffect
                    val fallback = url.takeIf { XtreamPortals.isPortal(it) && !triedHttp }?.let(XtreamPortals::httpFallback)
                    if (fallback != null) triedHttp = true
                    startLive(ch, fallback ?: url, app.settings.value.networkCachingMs)
                }
                request is PlayRequest.File && !triedProxy && request.item.sourceId != Destinations.SHIELD_FILE && request.item.sourceId != Destinations.SHIELD_DOC -> {
                    triedProxy = true
                    load(proxy = true, restartMs = restartMs)
                    if (error != null) retryEpoch++
                }
                request is PlayRequest.Url && !triedHttp && XtreamPortals.isPortal(request.url) -> {
                    triedHttp = true
                    val url = playUrl ?: request.url
                    val fallback = XtreamPortals.httpFallback(url)
                    start(Media(libVlc, Uri.parse(fallback ?: url)), restartMs, httpVod = true)
                }
                target != null -> {
                    StreamPlay.recordPlayback(request.sourceIdentity, false)
                    val replacement = withTimeout(55_000) {
                        StreamPlay.streamEpisode(app, target, request.sourceAttempts, {}, force = true, savedPosition = restartMs / 1000.0)
                    }
                    if (!streamPicker) pb.replace(sessionId, replacement)
                }
                request is PlayRequest.Url && !vodRetryAttempted -> {
                    vodRetryAttempted = true
                    start(Media(libVlc, Uri.parse(playUrl ?: request.url)), restartMs, httpVod = true)
                }
                else -> { attemptedRecovery = true; buffering = false }
            }
        } catch (e: TimeoutCancellationException) {
            attemptedRecovery = true; buffering = false; error = "No working stream opened in time."
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            attemptedRecovery = true; buffering = false; error = if (target != null) "No working stream for this title." else failure
        } finally { recoveringSource = false }
    }
    val canChangeStream = target != null && !ended
    val switchPrompt = canChangeStream && (waitingForStream || recoveringSource || error != null)
    val switchFocus = remember { FocusRequester() }
    LaunchedEffect(full, switchPrompt) {
        if (full && !streamPicker && !tracksMenu && !playerMenu && !audioSyncOpen && !ended) {
            if (switchPrompt) runCatching { switchFocus.requestFocus() } else runCatching { focus.requestFocus() }
        }
    }
    if (candidate != null && settings.autoplayNextEpisode) LaunchedEffect(sessionId) {
        delay(4500)
        try { StreamPlay.preflight(app, com.aaron.nasmoviestv.ui.StreamTarget(candidate.ref, candidate.season, candidate.episode)) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { }
    }
    LaunchedEffect(sessionId, ended, nextRequested, nextCancelled, settings.autoplayNextEpisode,
        settings.streamBestQualityOnly, settings.streamHdOnly) {
        if (!ended || isLive) return@LaunchedEffect
        if (!nextRequested) markPlaybackCompleted()
        if (!hasNext || !nextRequested && (!settings.autoplayNextEpisode || nextCancelled)) {
            countDown = 0; pb.requestClose(); return@LaunchedEffect
        }
        if (!nextRequested) {
            for (remaining in 8 downTo 1) { countDown = remaining; delay(1000) }
            countDown = 0
        }
        if (!nextRequested && (!app.settings.value.autoplayNextEpisode || nextCancelled)) return@LaunchedEffect
        nextJob = this.coroutineContext[Job]
        nextStatus = "Starting the next episode…"
        try {
            val next = if (request is PlayRequest.File && fileNext != null) {
                val r = app.library.resumeFor(fileNext.first.id)
                PlayRequest.File(fileNext.first, fileNext.second, if (LibraryRepository.shouldOffer(r)) r!!.position else 0.0, request.queue.drop(1))
            } else if (candidate != null) withTimeout(60_000) {
                StreamPlay.episodeRequest(app, candidate.ref, candidate.season, candidate.episode) { nextStatus = it }
            } else return@LaunchedEffect
            if (nextRequested || app.settings.value.autoplayNextEpisode && !nextCancelled) pb.replace(sessionId, next)
        } catch (e: TimeoutCancellationException) { error = "The next episode couldn’t start."; buffering = false }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "The next episode isn’t playable right now."; buffering = false }
        finally { countDown = 0; nextStatus = null; nextJob = null }
    }
    LaunchedEffect(settings.preferredAudioLang, settings.preferredSubtitleLang, tracksMenu) { tracksRefresh = true }
    // One bounded/coalesced request at a time. Repeated VLC events just set a dirty bit.
    LaunchedEffect(inputGeneration) {
        val generation = inputGeneration
        var initialPasses = 6
        while (isActive && nativeGeneration.accepts(generation)) {
            delay(700L)
            if (nativeStarting || (!playing && !tracksMenu)) continue
            val refreshTracks = tracksRefresh || initialPasses > 0
            val refreshSync = syncRefresh
            if (!refreshTracks && !refreshSync) continue
            tracksRefresh = false; syncRefresh = false
            if (initialPasses > 0) initialPasses--
            val preferredAudio = settings.preferredAudioLang
            val preferredSubtitles = settings.preferredSubtitleLang
            val chosenAudio = manualAudioId.takeIf { audioTouched }
            val chosenSubtitles = manualSubtitleId.takeIf { subtitlesTouched }
            val audioDelay = PlayerOptions.audioDelayMicros(settings.audioSyncMs)
            val snapshot = withContext(PlayerNativeQueue.dispatcher) {
                if (!nativeGeneration.accepts(generation)) return@withContext null
                runCatching {
                    if (refreshSync && player.audioDelay != audioDelay) player.setAudioDelay(audioDelay)
                    if (refreshTracks) refreshNativeTracks(player, preferredAudio, preferredSubtitles, chosenAudio, chosenSubtitles)
                    else null
                }.getOrNull()
            }
            if (nativeGeneration.accepts(generation) && snapshot != null) trackSnapshot = snapshot
        }
    }
    // Live: channel picked in the Guide while the preview plays.
    LaunchedEffect(pb.liveSwitch) {
        val sw = pb.liveSwitch ?: return@LaunchedEffect
        if (!isLive) return@LaunchedEffect
        liveRequest = PlayRequest.Live(sw.first, sw.second)
    }
    LaunchedEffect(full) { if (full) { showOverlay(); runCatching { focus.requestFocus() } } }

    var cuts by remember(sessionId, request) { mutableStateOf(emptyList<Commercial>()) }
    val cutPrefs = remember { ctx.getSharedPreferences("sable_commercials", 0) }
    var automatic by remember { mutableStateOf(cutPrefs.getBoolean("auto", false)) }
    LaunchedEffect(sessionId, request) {
        val file = (request as? PlayRequest.File)?.item ?: return@LaunchedEffect
        if (file.sourceId == Destinations.SHIELD_DOC || !file.path.endsWith(".ts", true)) return@LaunchedEffect
        cuts = withContext(Dispatchers.IO) {
            runCatching {
                val path = file.path.dropLast(3) + ".edl"
                val input = if (file.sourceId == Destinations.SHIELD_FILE) java.io.File(path).inputStream()
                    else app.library.client(file.sourceId)?.openInput(path) ?: return@runCatching emptyList<Commercial>()
                input.bufferedReader().useLines { commercialRanges(it) }
            }.getOrDefault(emptyList())
        }
    }
    val segment = cuts.firstOrNull { position >= it.from && position < it.until && it.until <= length - 1000 }
    fun seekBy(deltaMs: Long) {
        if (isLive || length <= 1_000L) return
        val base = seekTarget ?: position
        val t = (base + deltaMs).coerceIn(0, length - 1000)
        currentInput()?.progress?.seek(SystemClock.elapsedRealtime(), t)
        seekTarget = t
        command { player.time = t }
        position = t
        showOverlay()
    }
    var lastCut by remember(sessionId, request) { mutableStateOf<Commercial?>(null) }
    LaunchedEffect(automatic, segment, playing, seekTarget, error) {
        val ad = segment ?: return@LaunchedEffect
        if (automatic && playing && seekTarget == null && error == null && lastCut != ad) {
            lastCut = ad
            seekBy(ad.until - position)
        }
    }
    LaunchedEffect(seekTarget) { if (seekTarget != null) { delay(900); seekTarget = null } }

    fun zap(delta: Int) {
        val active = liveRequest ?: return
        if (active.channels.isEmpty()) return
        liveRequest = active.copy(index = Math.floorMod(active.index + delta, active.channels.size))
    }

    fun backFromFullScreen() {
        if (ended || error != null) { pb.requestClose(); return }
        if (pb.backFromLive()) return
        pb.dock()
    }

    val stopPlayback = rememberUpdatedState<() -> Unit> {
        if (nextStatus != null) nextJob?.cancel()
        val wasFull = pb.effectiveMode == PlayerMode.FULL
        // Disposing the player saves current VOD progress before stopping and releasing VLC.
        pb.close()
        if (!wasFull) nav.refocusTick++
    }
    DisposableEffect(pb, ctx) {
        val close: () -> Unit = { stopPlayback.value() }
        pb.explicitCloseHandler = close
        onDispose {
            if (pb.explicitCloseHandler === close) pb.explicitCloseHandler = null
        }
    }
    val playerMenuActive = tracksMenu || playerMenu || streamPicker || audioSyncOpen
    val handlesPlaybackBack = full && !playerMenuActive && countDown == 0 && nextStatus == null
    val handlesHeldBack = !playerMenuActive
    DisposableEffect(pb, ctx, sessionId, handlesHeldBack) {
        val activity = ctx as? MainActivity
        val hold: () -> Unit = { if (pb.session?.id == sessionId) pb.requestClose() }
        if (handlesHeldBack) activity?.stopActivePlayback = hold
        onDispose { activity?.let { if (it.stopActivePlayback === hold) it.stopActivePlayback = null } }
    }

    // Back while "Getting the playable link…" cancels the resolve and clears the overlay.
    BackHandler(enabled = nextStatus != null && full) { nextJob?.cancel(); nextJob = null; nextStatus = null; pb.requestClose() }
    BackHandler(enabled = countDown > 0) { cancelNext() }
    // Back: live returns to its origin or the Guide preview. VOD first shows controls, then docks.
    BackHandler(enabled = handlesPlaybackBack) {
        backFromFullScreen()
    }
    // In preview the Guide, not video, owns Back (Guide → Categories → menu).

    val density = androidx.compose.ui.platform.LocalDensity.current
    fun boundsMod(r: androidx.compose.ui.geometry.Rect) = with(density) {
        Modifier.offset { androidx.compose.ui.unit.IntOffset(r.left.toInt(), r.top.toInt()) }.size(r.width.toDp(), r.height.toDp())
    }
    val boxModifier = when (mode) {
        PlayerMode.FULL -> Modifier.fillMaxSize()
        PlayerMode.PREVIEW -> pb.previewBounds?.let { boundsMod(it) } ?: Modifier.size(1.dp)
        PlayerMode.DOCK -> pb.dockBounds?.let { boundsMod(it) } ?: Modifier.size(1.dp)
    }

    Box(
        boxModifier.background(Color.Black)
            .onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent
                if (!full || tracksMenu || playerMenu || streamPicker || audioSyncOpen || countDown > 0) return@onPreviewKeyEvent false
                // Some TV remotes deliver a hardware Back key directly instead of the dispatcher.
                // Consume the matching key-up before changing focus, so one press steps back once.
                if (k.keyCode == KeyEvent.KEYCODE_BACK || k.keyCode == KeyEvent.KEYCODE_ESCAPE) return@onPreviewKeyEvent false
                val ok = when (k.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> true
                    else -> false
                }
                if (canChangeStream && (k.keyCode == KeyEvent.KEYCODE_DPAD_UP || ok && (switchPrompt || switchPressAt == k.downTime))) {
                    if (k.action == KeyEvent.ACTION_DOWN && k.repeatCount == 0) switchPressAt = k.downTime
                    if (k.action == KeyEvent.ACTION_UP && switchPressAt == k.downTime) {
                        switchPressAt = null
                        if (!k.isCanceled) { showOverlay(); streamPicker = true }
                    }
                    return@onPreviewKeyEvent true
                }
                if (download != null && ok) {
                    val heldMs = k.eventTime - k.downTime
                    val outcome = when (k.action) {
                        KeyEvent.ACTION_DOWN -> downloadKeys.down(k.repeatCount, k.isLongPress, heldMs)
                        KeyEvent.ACTION_UP -> downloadKeys.up(k.isCanceled, heldMs)
                        else -> DownloadMenuKeys.Outcome.WAIT
                    }
                    if (outcome != DownloadMenuKeys.Outcome.WAIT) {
                        showOverlay()
                        downloadFirst = outcome == DownloadMenuKeys.Outcome.DOWNLOAD_FIRST
                        playerMenu = true
                    }
                    return@onPreviewKeyEvent true
                }
                if (k.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                val step = settings.skipSeconds * 1000L * if (k.repeatCount > 3) 3 else 1
                when (k.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (k.repeatCount > 0) return@onPreviewKeyEvent true
                        showOverlay()
                        playerMenu = true
                        true
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                        if (k.repeatCount > 0) return@onPreviewKeyEvent true
                        setPlaybackIntent(!intendsPlayback); showOverlay()
                        true
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> { setPlaybackIntent(true); showOverlay(); true }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> { setPlaybackIntent(false); showOverlay(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { if (isLive) showOverlay() else seekBy(-step); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (isLive) showOverlay() else seekBy(step * 3); true }
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { zap(-1); true }
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { zap(1); true }
                    KeyEvent.KEYCODE_DPAD_UP -> { if (isLive) zap(-1) else showOverlay(); true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { if (isLive) zap(1) else { showOverlay(); audioSyncOpen = true }; true }
                    KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { showOverlay(); playerMenu = true; true }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> { if (hasNext) goNext(); true }
                    KeyEvent.KEYCODE_BACK -> false
                    else -> true // no focus escapes from the full-screen player
                }
            }
            .focusRequester(focus)
            .focusable(enabled = full),
    ) {
        AndroidView(factory = { context ->
            VLCVideoLayout(context).apply {
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                player.attachViews(this, null, true, false)
            }
        }, modifier = Modifier.fillMaxSize())

        if (!full) return@Box
        nextStatus?.let { st ->
            androidx.compose.foundation.layout.Column(
                Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(12.dp)).padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            ) {
                Text(st, style = MaterialTheme.typography.titleMedium)
                if (!st.startsWith("Couldn't") && !st.startsWith("That took")) {
                    Text("Back to cancel", style = MaterialTheme.typography.labelMedium, color = c.muted, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        if (countDown > 0 && nextLabel != null) {
            LaunchedEffect(Unit) { runCatching { nextFocus.requestFocus() } }
            Column(Modifier.align(Alignment.BottomEnd).padding(end = 26.dp, bottom = 23.dp).width(310.dp)
                .background(Color(0xF3122536), RoundedCornerShape(12.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                candidate?.thumbnail?.takeIf { it.startsWith("https://") }?.let { thumb ->
                    coil.compose.AsyncImage(thumb, null, Modifier.fillMaxWidth().height(79.dp), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                }
                Text("NEXT EPISODE", color = c.accent, style = MaterialTheme.typography.labelLarge)
                Text(nextLabel, style = MaterialTheme.typography.titleMedium)
                Text("Starts in $countDown seconds", color = c.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Play Now", { countDown = 0; nextRequested = true }, Modifier.focusRequester(nextFocus), primary = true)
                    PillButton("Cancel", cancelNext)
                }
            }
        }
        if (switchPrompt) {
            Column(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.82f), RoundedCornerShape(16.dp)).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(when {
                    recoveringSource -> "Trying another stream…"
                    error != null -> "Stream unavailable"
                    else -> "Waiting for playback…"
                }, style = MaterialTheme.typography.titleLarge)
                error?.takeUnless { recoveringSource }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.muted) }
                PillButton("Change Stream", { streamPicker = true }, Modifier.focusRequester(switchFocus), primary = true)
                Text("Press OK to pick another stream, or Back to leave.", style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
        } else if (buffering && error == null && !ended) Text("Loading…", Modifier.align(Alignment.Center), style = MaterialTheme.typography.titleLarge, color = Color.White.copy(alpha = 0.8f))
        error?.takeUnless { recoveringSource || switchPrompt }?.let { msg ->
            Column(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.7f)).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Can't play", style = MaterialTheme.typography.headlineSmall)
                Text(msg, style = MaterialTheme.typography.bodyLarge, color = c.muted)
                Text(if (isLive) "Press ▲/▼ for another channel, BACK to leave" else "Press BACK to go back", style = MaterialTheme.typography.bodySmall, color = c.dim)
            }
        }

        AnimatedVisibility(overlay && countDown == 0 && !ended && !playerMenu && !tracksMenu && !streamPicker && !audioSyncOpen, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))).padding(start = 64.dp, end = 64.dp, top = 80.dp, bottom = 40.dp)) {
                if (isLive) {
                    val ch: LiveChannel? = liveChannels.getOrNull(liveIndex)
                    val fmt = remember { DateTimeFormatter.ofPattern("h:mm a").withZone(ZoneId.systemDefault()) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (ch != null) ChannelLogo(ch.name, ch.logo, 56.dp)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                LivePill(); Spacer(Modifier.width(10.dp))
                                Text(listOfNotNull(ch?.number?.toString(), ch?.name).joinToString("  "), style = MaterialTheme.typography.titleMedium, color = c.muted)
                            }
                            val now = nowNext.firstOrNull()
                            Text(now?.title ?: "No guide information", style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (now != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${fmt.format(now.start)} – ${fmt.format(now.end)}", style = MaterialTheme.typography.bodyMedium, color = c.muted)
                                    Spacer(Modifier.width(12.dp))
                                    ProgressBar(now.progress(Instant.now()).toFloat(), Modifier.width(240.dp), c.accent)
                                }
                                now.desc?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                            }
                            nowNext.getOrNull(1)?.let { Text("Next: ${it.title} · ${fmt.format(it.start)}", style = MaterialTheme.typography.bodySmall, color = c.dim) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("▲▼ / CH± change channel · OK: playback options · BACK to guide · Hold BACK to close", style = MaterialTheme.typography.bodySmall, color = c.dim)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        request.catalogContext?.resolutionRank?.let { Text(qualityLabel(it), style = MaterialTheme.typography.titleMedium, color = c.accent) }
                    }
                    Spacer(Modifier.height(14.dp))
                    val frac = if (length > 0) position.toFloat() / length else 0f
                    ProgressBar(frac, Modifier.fillMaxWidth(), c.accent)
                    if (cuts.isNotEmpty() && length > 0L) {
                        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                            for (ad in cuts) if (ad.until <= length) drawRect(
                                color = androidx.compose.ui.graphics.Color(0xFFFFC15B),
                                topLeft = androidx.compose.ui.geometry.Offset(size.width * ad.from.toFloat() / length, 0f),
                                size = androidx.compose.ui.geometry.Size(size.width * (ad.until - ad.from).toFloat() / length, size.height))
                        }
                        if (segment != null) Text("Commercial · OK to open skip controls", color = c.accent)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Text(TimeFormat.clock(position / 1000.0), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.weight(1f))
                        Text(if (playing) "" else "Paused", style = MaterialTheme.typography.bodyMedium, color = c.muted)
                        Spacer(Modifier.weight(1f))
                        Text("-" + TimeFormat.clock((length - position).coerceAtLeast(0) / 1000.0), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (hasNext) {
                        val label = nextLabel.orEmpty()
                        Spacer(Modifier.height(10.dp))
                        Text("Up next: $label  ·  ⏭ or OK → Next Episode", style = MaterialTheme.typography.bodyMedium, color = c.accent)
                    }
                    Text(if (canChangeStream) "OK: playback options · ▲ Change Stream · ◀ ▶ skip · ▼ Audio Sync"
                        else "OK: playback options · ◀ ▶ skip · ▼ Audio Sync", style = MaterialTheme.typography.bodySmall, color = c.dim)
                }
            }
        }

        if (tracksMenu) TracksDialog(trackSnapshot, viewScale,
            skipAd = if (segment == null) null else ({ seekBy(segment.until - position) }),
            automatic = automatic,
            changeAuto = if (cuts.isEmpty()) null else ({ enabled ->
                automatic = enabled
                cutPrefs.edit().putBoolean("auto", enabled).apply()
            }),
            onDismiss = {
            tracksMenu = false; showOverlay()
        }, onNext = if (hasNext) ({ goNext() }) else null, onSubtitle = { id ->
            subtitlesTouched = true; manualSubtitleId = id
            trackSnapshot = trackSnapshot.copy(subtitleId = id)
            command { player.setSpuTrack(id) }; tracksRefresh = true
        }, onAudio = { id ->
            audioTouched = true; manualAudioId = id
            trackSnapshot = trackSnapshot.copy(audioId = id)
            command { player.setAudioTrack(id) }; tracksRefresh = true
        }, onScale = { scale ->
            viewScale = scale
            // The VideoHelper changes Android View bounds, so this specific UI operation stays on the UI thread.
            runCatching { player.videoScale = scale }
        })
        if (audioSyncOpen) AudioSyncDialog(
            settings.audioSyncMs,
            { transform -> app.settings.update { it.copy(audioSyncMs = transform(it.audioSyncMs)) } },
            onDismiss = { audioSyncOpen = false; showOverlay() },
            inPlayer = true,
        )
        if (playerMenu) {
            val ch = liveChannels.getOrNull(liveIndex)
            val favs = if (isLive) app.liveTv.favorites.collectAsState().value else emptySet()
            val now = nowNext.firstOrNull()
            val save = download?.let { file -> MenuOption("Download to NAS", Icons.Filled.Download) {
                downloadFlow.request(file.url, file.fileName, file.direct, nasOnly = true)
            } }
            val options = buildList {
                if (downloadFirst && save != null) add(save)
                if (canChangeStream) add(MenuOption("Change Stream / Quality") { streamPicker = true })
                add(MenuOption("Audio tracks, subtitles & picture", Icons.Filled.Subtitles) { tracksMenu = true })
                add(MenuOption("Audio Sync", Icons.Filled.Audiotrack) { audioSyncOpen = true })
                if (!isLive) {
                    add(MenuOption(if (intendsPlayback) "Pause" else "Play", if (intendsPlayback) Icons.Filled.Pause else Icons.Filled.PlayArrow) {
                        setPlaybackIntent(!intendsPlayback)
                    })
                    if (hasNext) add(MenuOption("Next episode", Icons.Filled.SkipNext) { goNext() })
                }
                add(MenuOption("Close Player") { pb.requestClose() })
                if (!downloadFirst && save != null) add(save)
                if (ch != null) {
                    add(MenuOption(if (ch.key in favs) "Remove from Favorites" else "Add to Favorites", Icons.Filled.Star, c.favorite) {
                        app.liveTv.toggleFavorite(ch.key)
                        toast(ctx, if (ch.key in favs) "Removed from Favorites" else "Added to Favorites")
                    })
                    if (now != null) {
                        add(MenuOption("Record \"${now.title}\"", Icons.Filled.FiberManualRecord, c.record) { recordFlow.record(now, ch, false) })
                        add(MenuOption("Record series", Icons.Filled.FiberManualRecord, c.record) { recordFlow.record(now, ch, true) })
                    }
                }
            }
            OptionsDialog(ch?.name ?: title, now?.title, options, onDismiss = {
                downloadFirst = false; playerMenu = false; showOverlay()
            }, inPlayer = true)
        }
        if (streamPicker && target != null) StreamSwitchDialog(app, request,
            onDismiss = { streamPicker = false; showOverlay() },
            inPlayer = true,
            onSwitch = { replacement ->
                val at = currentInput()?.progress?.confirmedPositionMs ?: -1L
                val resumeAt = bestSwitchPosition(at, requestStartAt)
                streamPicker = false
                pb.replace(sessionId, replacement.atPosition(resumeAt))
            })
        RecordFlowHost(recordFlow)
        RdDownloadHost(downloadFlow)
    }
    LaunchedEffect(full, countDown > 0, playerMenuActive) {
        if (full && countDown == 0 && !playerMenuActive) {
            androidx.compose.runtime.withFrameNanos { }
            runCatching { focus.requestFocus() }
        }
    }
}

@Composable
private fun TracksDialog(snapshot: PlayerTrackSnapshot, scale: MediaPlayer.ScaleType, onDismiss: () -> Unit,
                         skipAd: (() -> Unit)?, automatic: Boolean, changeAuto: ((Boolean) -> Unit)? ,
                         onNext: (() -> Unit)?, onSubtitle: (Int) -> Unit, onAudio: (Int) -> Unit,
                         onScale: (MediaPlayer.ScaleType) -> Unit) {
    val c = LocalAppColors.current
    val first = remember { FocusRequester() }
    val scales = listOf("Fit" to MediaPlayer.ScaleType.SURFACE_BEST_FIT, "Fill (crop)" to MediaPlayer.ScaleType.SURFACE_FILL,
        "16:9" to MediaPlayer.ScaleType.SURFACE_16_9, "4:3" to MediaPlayer.ScaleType.SURFACE_4_3)
    AppDialog(onDismiss, "Playback settings", width = 560.dp, inPlayer = true) {
        LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (skipAd != null) item(key = "skip-ad") {
                TrackRow("Skip commercial", false, Icons.Filled.SkipNext) { onDismiss(); skipAd() }
            }
            if (changeAuto != null) item(key = "auto-ad") {
                TrackRow("Auto-skip commercials · " + (if (automatic) "On" else "Off"), automatic, Icons.Filled.SkipNext) { changeAuto(!automatic) }
            }
            if (onNext != null) item(key = "next") { TrackRow("Next episode", false, Icons.Filled.SkipNext, Modifier.focusRequester(first)) { onDismiss(); onNext() } }
            item(key = "audio") { Text("Audio", style = MaterialTheme.typography.titleMedium, color = c.muted) }
            items(snapshot.audio, key = { "audio:${it.id}" }) { track ->
                TrackRow(track.name, track.id == snapshot.audioId, Icons.Filled.Audiotrack, if (onNext == null && track == snapshot.audio.firstOrNull()) Modifier.focusRequester(first) else Modifier) { onAudio(track.id) }
            }
            item(key = "subtitles") { Text("Subtitles / closed captions", style = MaterialTheme.typography.titleMedium, color = c.muted) }
            item(key = "subtitle-off") { TrackRow("Off", snapshot.subtitleId < 0, Icons.Filled.Subtitles, if (onNext == null && snapshot.audio.isEmpty()) Modifier.focusRequester(first) else Modifier) { onSubtitle(-1) } }
            items(snapshot.subtitles, key = { "subtitle:${it.id}" }) { track ->
                TrackRow(track.name, track.id == snapshot.subtitleId, Icons.Filled.Subtitles) { onSubtitle(track.id) }
            }
            item(key = "picture") { Text("Picture", style = MaterialTheme.typography.titleMedium, color = c.muted) }
            items(scales, key = { "scale:${it.first}" }) { (label, type) ->
                TrackRow(label, scale == type, Icons.Filled.AspectRatio) { onScale(type) }
            }
            item(key = "done") { PillButton("Done", onDismiss, Modifier.fillMaxWidth()) }
        }
    }
    LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; runCatching { first.requestFocus() } }
}

@Composable
private fun TrackRow(label: String, selected: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalAppColors.current
    TvCard(onClick, modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.tv.material3.Icon(icon, null, tint = if (selected) c.accent else Color.White)
            Spacer(Modifier.width(14.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, color = if (selected) c.accent else Color.White, modifier = Modifier.weight(1f))
            if (selected) Text("✓", color = c.accent, style = MaterialTheme.typography.titleMedium)
        }
    }
}


/** Called only on PlayerNativeQueue. The UI consumes labels and IDs, never native handles. */
private fun refreshNativeTracks(player: MediaPlayer, audioLanguage: String?, subtitleLanguage: String?,
                                manualAudio: Int?, manualSubtitle: Int?): PlayerTrackSnapshot {
    val audio = player.audioTracks?.filter { it.id >= 0 }.orEmpty()
    val subtitles = player.spuTracks?.filter { it.id >= 0 }.orEmpty()
    var audioId = player.audioTrack
    var subtitleId = player.spuTrack
    val media = if ((manualAudio == null && !audioLanguage.isNullOrBlank()) ||
        (manualSubtitle == null && !subtitleLanguage.isNullOrBlank())) player.media else null
    val metadata = try {
        if (media == null) emptyMap() else buildMap<Pair<Int, Int>, String?> {
            for (i in 0 until media.trackCount) {
                val track = media.getTrack(i) ?: continue
                put(track.type to track.id, track.language)
            }
        }
    } finally { media?.release() }
    fun match(tracks: List<MediaPlayer.TrackDescription>, language: String?, type: Int): Int? {
        if (language.isNullOrBlank()) return null
        val aliases = PlayerOptions.languageAliases(language)
        return tracks.firstOrNull { track ->
            val code = metadata[type to track.id]?.lowercase()?.substringBefore('-')
            (code != null && code in aliases) || track.name.orEmpty().lowercase().split(Regex("[^a-z]+")).any { it in aliases }
        }?.id
    }
    val wantedAudio = manualAudio ?: match(audio, audioLanguage, org.videolan.libvlc.interfaces.IMedia.Track.Type.Audio)
    if (wantedAudio != null && wantedAudio != audioId && player.setAudioTrack(wantedAudio)) audioId = wantedAudio
    val wantedSubtitle = manualSubtitle ?: match(subtitles, subtitleLanguage, org.videolan.libvlc.interfaces.IMedia.Track.Type.Text) ?: -1
    if (wantedSubtitle != subtitleId && player.setSpuTrack(wantedSubtitle)) subtitleId = wantedSubtitle
    return PlayerTrackSnapshot(audio.map { PlayerTrack(it.id, it.name.orEmpty()) }, subtitles.map { PlayerTrack(it.id, it.name.orEmpty()) }, audioId, subtitleId)
}
