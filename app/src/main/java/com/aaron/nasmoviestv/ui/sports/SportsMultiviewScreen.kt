package com.aaron.nasmoviestv.ui.sports

import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.zIndex
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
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
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.recording.JobStatus
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.components.AppDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.TvTextField
import com.aaron.nasmoviestv.ui.livetv.LivePreviewWatchdog
import com.aaron.nasmoviestv.ui.livetv.livePreviewMedia
import com.aaron.nasmoviestv.ui.livetv.livePreviewUrls
import com.aaron.nasmoviestv.ui.livetv.livePreviewOutputCount
import com.aaron.nasmoviestv.ui.player.LocalPlayback
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

internal fun multiviewCapacity(limit: Int, recording: Int): Int =
    (limit.coerceIn(2, 4) - recording.coerceAtLeast(0)).coerceAtLeast(0)

@Composable
fun SportsMultiviewScreen(initial: LiveChannel?, onExit: () -> Unit) {
    val app = LocalApp.current
    DisposableEffect(app.recorder) {
        app.recorder.playerOpened()
        onDispose { app.recorder.playerClosed() }
    }
    val ctx = LocalContext.current
    val colors = LocalAppColors.current
    val playback = LocalPlayback.current
    val settings by app.settings.state.collectAsState()
    val recordings by app.recorder.state.collectAsState()
    val channels by app.liveTv.channels.collectAsState()
    val candidates by produceState(emptyList<LiveChannel>(), channels, settings.sports, settings.englishLiveCategoriesOnly,
        settings.shownEnglishCategoryIds, settings.hiddenGuideCategoryIds) {
        val sports = app.sports.candidates(app.sports.visibleChannels(channels, settings), settings.sports)
        value = withContext(Dispatchers.Default) {
            (sports.networks.map { it.second } + sports.entries.map { it.channel }).distinctBy { it.key }
        }
    }
    val activeRecordings = recordings.jobs.count { it.status == JobStatus.RECORDING }
    val primaryOpen = playback.session != null
    val prefs = remember(ctx) { ctx.getSharedPreferences("sable_sports_multiview", android.content.Context.MODE_PRIVATE) }
    var limit by remember(prefs) { mutableIntStateOf(prefs.getInt("connection_limit", 2).coerceIn(2, 4)) }
    fun setLimit(value: Int) {
        limit = value.coerceIn(2, 4)
        prefs.edit().putInt("connection_limit", limit).apply()
    }
    var stacked by remember { mutableStateOf(prefs.getBoolean("stacked", false)) }
    var locked by remember { mutableStateOf<String?>(null) }
    var proposedLimit by remember { mutableIntStateOf(0) }
    val capacity = multiviewCapacity(limit, activeRecordings)
    var selected by remember { mutableStateOf(initial?.key) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var tiles by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    var waitingInitial by remember(initial?.key) { mutableStateOf(initial != null) }
    var add by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var focusAddedTile by remember { mutableStateOf<String?>(null) }
    val players = remember { TileAudio() }
    val firstControl = remember { FocusRequester() }
    val tileFocus = remember { mutableMapOf<String, FocusRequester>() }
    val owner = LocalLifecycleOwner.current
    var foreground by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START) foreground = true
            else if (e == Lifecycle.Event.ON_STOP || e == Lifecycle.Event.ON_DESTROY) foreground = false
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    fun select(key: String?) {
        selected = key
        players.select(locked ?: key)
    }
    fun focus(key: String?) {
        runCatching { (tileFocus[key] ?: firstControl).requestFocus() }
    }
    val playingTiles = if (primaryOpen || !foreground) emptyList() else tiles.take(capacity)
    LaunchedEffect(tiles, locked, selected) {
        if (tiles.none { it.key == locked }) locked = null
        players.select(locked ?: selected)
    }
    LaunchedEffect(capacity, primaryOpen, foreground) {
        if (tiles.size > capacity) {
            tiles = tiles.take(capacity)
            notice = if (activeRecordings > 0) "A recording needs a connection. The most recently added tile was removed."
                else "Extra tiles were removed to stay inside the connection limit."
        }
        if (primaryOpen || !foreground || expanded != null && tiles.none { it.key == expanded }) expanded = null
        if (tiles.none { it.key == selected }) select(tiles.firstOrNull()?.key)
        if (waitingInitial && !primaryOpen && foreground) {
            waitingInitial = false
            if (initial != null && capacity > 0) { tiles = listOf(initial); select(initial.key) }
            else if (initial != null) notice = "All configured connections are in use by recordings."
        }
        withFrameNanos { }
        if (foreground) focus(selected)
    }

    BackHandler(enabled = !add && proposedLimit == 0) {
        if (expanded != null) {
            expanded = null
            focusAddedTile = selected
        } else onExit()
    }

    fun removeSelected() {
        val key = selected ?: return
        tiles = tiles.filterNot { it.key == key }
        select(tiles.firstOrNull()?.key)
        focus(selected)
    }

    Row(Modifier.fillMaxSize().background(colors.bgBottom).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(if (expanded == null) 12.dp else 0.dp)) {
        if (expanded == null) {
            Column(Modifier.width(186.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sports Multiview", style = MaterialTheme.typography.titleLarge)
                if (primaryOpen) {
                    Text("The current player uses a connection.", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    PillButton("Close current player", { playback.requestClose() }, Modifier.focusRequester(firstControl), primary = true)
                } else {
                    Text("${playingTiles.size} / $capacity video tiles" + if (activeRecordings > 0) " · $activeRecordings recording" else "",
                        style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    PillButton("Add channel", {
                        notice = null
                        if (tiles.size >= capacity) notice = "No connections available. Remove a tile or wait for a recording to finish."
                        else add = true
                    }, Modifier.focusRequester(firstControl).focusProperties {
                        tileFocus[selected]?.let { right = it }
                    }, primary = true)
                    if (tiles.isNotEmpty()) {
                        PillButton(if (stacked) "Layout: stacked" else "Layout: grid", {
                            stacked = !stacked
                            prefs.edit().putBoolean("stacked", stacked).apply()
                        })
                        PillButton(if (locked == null) "Lock audio" else "Unlock audio", {
                            locked = if (locked == null) selected else null
                            players.select(locked ?: selected)
                        })
                        PillButton("Remove selected", ::removeSelected)
                    }
                    PillButton("Connection limit: $limit", {
                        if (limit == 4) { setLimit(2); notice = null }
                        else proposedLimit = limit + 1
                    })
                }
                PillButton("Exit", onExit)
                notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.muted) }
                if (!primaryOpen) Text(if (locked == null) "Arrows select audio. OK enlarges. Back restores layout." else "Audio locked. Arrows move focus. OK enlarges.", style = MaterialTheme.typography.bodySmall, color = colors.muted)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            if (playingTiles.isEmpty()) Text(
                if (primaryOpen) "Close the current player first." else "Choose Add channel to start.",
                Modifier.align(Alignment.Center), color = colors.muted,
            )
            val split = playingTiles.size > 2
            val columns = if (stacked || playingTiles.size == 1) 1 else 2
            val rows = if (stacked) playingTiles.size.coerceAtLeast(1) else if (split) 2 else 1
            playingTiles.forEachIndexed { index, ch ->
                key(ch.key) {
                    val requester = remember { FocusRequester() }
                    DisposableEffect(ch.key) {
                        tileFocus[ch.key] = requester
                        onDispose { tileFocus.remove(ch.key) }
                    }
                    val isLarge = expanded == ch.key
                    val suppressed = expanded != null && !isLarge
                    // Keep these keyed players alive so Back changes layout, not stream sessions.
                    val w = if (isLarge) maxWidth else maxWidth / columns
                    val h = if (isLarge) maxHeight else maxHeight / rows
                    val x = if (isLarge) 0.dp else w * (index % columns)
                    val y = if (isLarge) 0.dp else h * (index / columns)
                    SportsVideoTile(ch, settings.networkCachingMs, selected == ch.key, (locked ?: selected) == ch.key, suppressed,
                        onSelected = { select(ch.key) }, onExpand = { expanded = if (isLarge) null else ch.key },
                        modifier = Modifier.zIndex(if (isLarge) 1f else 0f).offset(x, y).size(w, h)
                            .padding(3.dp).focusRequester(requester)
                            .onPreviewKeyEvent { e ->
                                val event = e.nativeKeyEvent
                                if (event.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                                val direction = event.keyCode
                                val target = when (direction) {
                                    KeyEvent.KEYCODE_DPAD_LEFT -> if (index % columns == 0) null else index - 1
                                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (index % columns + 1 == columns) index else index + 1
                                    KeyEvent.KEYCODE_DPAD_UP -> index - columns
                                    KeyEvent.KEYCODE_DPAD_DOWN -> index + columns
                                    else -> return@onPreviewKeyEvent false
                                }
                                if (expanded != null) {
                                    val change = when (direction) {
                                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> -1
                                        else -> 1
                                    }
                                    playingTiles.getOrNull(index + change)?.let { next ->
                                        select(next.key)
                                        expanded = next.key
                                        focusAddedTile = next.key
                                    }
                                } else if (target == null) focus(null)
                                else playingTiles.getOrNull(target)?.let { focus(it.key) }
                                true
                            }, players = players,
                    )
                }
            }
        }
    }

    if (add) {
        val options = candidates.filterNot { option -> tiles.any { it.key == option.key } }
        SportsMultiviewPicker(options, onDismiss = { add = false; focus(selected) }) { ch ->
            add = false
            if (!primaryOpen && tiles.size < capacity && tiles.none { it.key == ch.key }) {
                tiles = tiles + ch
                select(ch.key)
                focusAddedTile = ch.key
            }
        }
    }
    LaunchedEffect(focusAddedTile) {
        val key = focusAddedTile ?: return@LaunchedEffect
        withFrameNanos { }
        focus(key)
        focusAddedTile = null
    }
    if (proposedLimit > 0) {
        val confirm = remember { FocusRequester() }
        AppDialog({ proposedLimit = 0; focus(selected) }, "Increase connection limit?") {
            Text("Only allow $proposedLimit total connections if your IPTV provider permits them. Recordings count toward this limit.")
            PillButton("Keep $limit", { proposedLimit = 0; focus(selected) }, Modifier.focusRequester(confirm), primary = true)
            PillButton("Allow $proposedLimit", { setLimit(proposedLimit); proposedLimit = 0; focus(selected) })
            LaunchedEffect(Unit) { delay(100); runCatching { confirm.requestFocus() } }
        }
    }
}

@Composable
private fun SportsMultiviewPicker(channels: List<LiveChannel>, onDismiss: () -> Unit, onChoose: (LiveChannel) -> Unit) {
    var filter by remember { mutableStateOf("") }
    val cancel = remember { FocusRequester() }
    val firstTile = remember { FocusRequester() }
    val shown = remember(channels, filter) {
        channels.asSequence().filter { it.name.contains(filter.trim(), ignoreCase = true) }.take(160).toList()
    }
    AppDialog(onDismiss, "Choose a sports channel") {
        TvTextField(filter, { filter = it }, "Search sports channels")
        if (shown.isEmpty()) Text("No selectable sports channels. Check your Sports categories and IPTV playlist.")
        else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            itemsIndexed(shown, key = { _, ch -> ch.key }) { i, ch ->
                PillButton(safeLabel(ch.name), { onChoose(ch) }, Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(firstTile) else Modifier))
            }
        }
        PillButton("Cancel", onDismiss, Modifier.focusRequester(cancel))
        LaunchedEffect(Unit) { delay(100); runCatching { if (shown.isEmpty()) cancel.requestFocus() else firstTile.requestFocus() } }
    }
}

/** All commands go through this group; mute previous players before enabling the new one. */
private class TileAudio {
    private val players = linkedMapOf<String, MediaPlayer>()
    private var audible: String? = null

    fun attach(key: String, player: MediaPlayer) { players[key] = player; enforce() }
    fun detach(key: String, player: MediaPlayer) { if (players[key] === player) players.remove(key) }
    fun select(key: String?) { audible = key; enforce() }
    fun enforce() {
        players.forEach { (key, player) -> if (key != audible) runCatching { player.setVolume(0) } }
        players[audible]?.let { runCatching { it.setVolume(100) } }
    }
}

@Composable
private fun SportsVideoTile(
    channel: LiveChannel, cacheMs: Int, selected: Boolean, audible: Boolean, suppressed: Boolean, onSelected: () -> Unit, onExpand: () -> Unit,
    modifier: Modifier, players: TileAudio,
) {
    val ctx = LocalContext.current
    val alive = remember { AtomicBoolean(false) }
    val vlc = remember { runCatching { LibVLC(ctx, arrayListOf("--no-video-title-show", "--http-reconnect")) }.getOrNull() }
    val player = remember(vlc) { vlc?.let { runCatching { MediaPlayer(it) }.getOrNull() } }
    var state by remember { mutableStateOf(if (player == null) "Player unavailable" else "Connecting…") }
    var retry by remember { mutableIntStateOf(0) }
    var ready by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(player == null) }
    val watchdog = remember { LivePreviewWatchdog() }

    DisposableEffect(player) {
        alive.set(true)
        if (player != null) {
            players.attach(channel.key, player)
            player.setEventListener { event ->
                if (!alive.get()) return@setEventListener
                when (event.type) {
                    MediaPlayer.Event.Playing -> if (!failed) {
                        ready = true; buffering = false
                        watchdog.playing(SystemClock.elapsedRealtime())
                        players.enforce()
                    }
                    MediaPlayer.Event.ESSelected -> players.enforce()
                    MediaPlayer.Event.Buffering -> if (!failed) {
                        buffering = event.buffering < 100f
                        watchdog.buffering(event.buffering, SystemClock.elapsedRealtime())
                    }
                    MediaPlayer.Event.TimeChanged -> if (!failed && watchdog.timeChanged(event.timeChanged, SystemClock.elapsedRealtime())) buffering = false
                    MediaPlayer.Event.EncounteredError, MediaPlayer.Event.EndReached -> {
                        failed = true; ready = false; buffering = false; state = "Stream unavailable · OK to retry"
                    }
                }
            }
        }
        onDispose {
            alive.set(false)
            if (player != null) {
                players.detach(channel.key, player)
                runCatching { player.setEventListener(null); player.stop(); player.detachViews() }
                runCatching { player.release() }
            }
            runCatching { vlc?.release() }
        }
    }

    LaunchedEffect(retry, player, channel.streamURL, channel.userAgent, channel.referrer, cacheMs) {
        if (player == null || vlc == null) return@LaunchedEffect
        for (url in livePreviewUrls(channel.streamURL)) {
            runCatching { player.stop() }
            ready = false; failed = false; buffering = false; state = "Connecting…"
            watchdog.start(SystemClock.elapsedRealtime())
            val started = runCatching {
                val media = livePreviewMedia(vlc, channel, url, cacheMs)
                try {
                    player.media = media
                    players.enforce()
                    player.play()
                    true
                } finally { media.release() }
            }.getOrDefault(false)
            if (!started) {
                failed = true; state = "Stream unavailable · OK to retry"
            }
            while (isActive && !failed) {
                delay(500L)
                val now = SystemClock.elapsedRealtime()
                livePreviewOutputCount(player)?.let { if (watchdog.outputChanged(it, now)) buffering = false }
                if (watchdog.expired(now)) {
                    state = if (ready) "Stream stalled · OK to retry" else "Stream unavailable · OK to retry"
                    ready = false; buffering = false; failed = true
                }
            }
            if (!isActive) break
            runCatching { player.stop() }
        }
    }

    val border = if (selected) Color(0xFF58BCFF) else Color(0xFF3B4D63)
    TvCard({ if (failed && player != null) retry++ else onExpand() },
        modifier.focusProperties { canFocus = !suppressed }.onFocusChanged { if (it.isFocused) onSelected() }, focusedScale = 1f, radius = 0.dp) {
        Box(Modifier.fillMaxSize().background(Color.Black).border(if (selected) 3.dp else 1.dp, border).padding(3.dp)) {
            if (player != null) AndroidView(factory = { context ->
                VLCVideoLayout(context).apply {
                    isFocusable = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    player.attachViews(this, null, false, true)
                }
            }, update = { it.alpha = if (suppressed) 0f else 1f }, modifier = Modifier.fillMaxSize())
            if ((!ready || buffering) && !suppressed) Text(if (ready) "Buffering…" else state, Modifier.align(Alignment.Center).background(Color.Black).padding(5.dp),
                style = MaterialTheme.typography.labelMedium, color = Color.White)
            Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.80f)).padding(7.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(safeLabel(channel.name), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (audible) Text("AUDIO", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
