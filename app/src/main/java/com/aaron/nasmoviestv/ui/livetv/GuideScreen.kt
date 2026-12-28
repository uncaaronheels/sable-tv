package com.aaron.nasmoviestv.ui.livetv

import com.aaron.nasmoviestv.ui.tabEntry
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import com.aaron.nasmoviestv.ui.Tab
import androidx.compose.foundation.lazy.items
import com.aaron.nasmoviestv.ui.components.AppDialog
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.TvTextField
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.GuideTime
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.livetv.ChannelCategories
import com.aaron.nasmoviestv.core.recording.JobStatus
import com.aaron.nasmoviestv.core.recording.RecordingRule
import com.aaron.nasmoviestv.core.recording.RecordingScheduler
import com.aaron.nasmoviestv.repo.Category
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.PlayRequest
import com.aaron.nasmoviestv.ui.Route
import com.aaron.nasmoviestv.ui.components.ChannelLogo
import com.aaron.nasmoviestv.ui.components.EmptyState
import com.aaron.nasmoviestv.ui.components.LivePill
import com.aaron.nasmoviestv.ui.components.MenuOption
import com.aaron.nasmoviestv.ui.components.OptionsDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.ProgressBar
import com.aaron.nasmoviestv.ui.components.RecordFlowHost
import com.aaron.nasmoviestv.ui.components.onMenuKey
import com.aaron.nasmoviestv.ui.components.rememberRecordFlow
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter


private const val GUIDE_WINDOW_SECONDS = 6 * 3600L
private val midnightFmt = DateTimeFormatter.ofPattern("EEE h a").withZone(ZoneId.systemDefault())
private val timeFmt = DateTimeFormatter.ofPattern("h:mm a").withZone(ZoneId.systemDefault())
private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM · h:mm a").withZone(ZoneId.systemDefault())

/** What the long-press menu is for. */
private data class GuideGridFocus(val channelKey: String, val start: Instant? = null)
private data class GuidePageFocus(val channelKey: String, val start: Instant, val last: Boolean)
private data class CachedGuideRow(val programmes: List<EpgProgramme>, val lastRefresh: Instant?)

// A provider can omit programmes. Keep gaps navigable and their grid width stable as data loads.
private fun guideCells(programmes: List<EpgProgramme>, from: Instant, to: Instant): List<GuideTime.Cell> =
    GuideTime.cells(programmes, from, to).flatMap { cell ->
        if (cell.programme != null) listOf(cell) else buildList {
            var start = cell.start
            while (start.isBefore(cell.end)) {
                val end = minOf(cell.end, GuideTime.floorToHalfHour(start).plusSeconds(1800))
                add(GuideTime.Cell(null, start, end))
                start = end
            }
        }
    }


private sealed interface GuideMenu {
    data class Prog(val ch: LiveChannel, val p: EpgProgramme) : GuideMenu
    data class Chan(val ch: LiveChannel) : GuideMenu
    data class Match(val ch: LiveChannel) : GuideMenu
}

/**
 * TV guide: categories (Favorites first) | preview pane over a time grid with a wide channel column, starting at the
 * current half hour (no past), now-line, D-pad navigation, CH+/CH− paging, long-press/MENU for Record / Series / Favorite.
 */
@Composable
fun GuideScreen(railFocused: Boolean = false, entryRequest: Int = 0) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val settings by app.settings.state.collectAsState()
    val channels by app.liveTv.channels.collectAsState()
    val favorites by app.liveTv.favorites.collectAsState()
    val status by app.liveTv.status.collectAsState()
    val guideLogos by produceState(emptyMap<String, List<String>>(), app.liveTv, status.lastRefresh) {
        try {
            value = app.liveTv.guideLogos()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // The programme guide can still open even if artwork lookup fails.
        }
    }
    val recState by app.recorder.state.collectAsState()
    val recordFlow = rememberRecordFlow()
    val owner = LocalLifecycleOwner.current
    var foreground by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) foreground = true
            else if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) foreground = false
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val bookmarkStore = remember(ctx) { GuideBookmarkStore(ctx.applicationContext) }
    val savedBrowse = remember(bookmarkStore) { bookmarkStore.read() }
    var restoreBrowse by remember { mutableStateOf(savedBrowse != null) }
    var categoryId by rememberSaveable { mutableStateOf(savedBrowse?.category?.takeIf { it.isNotBlank() } ?: Category.ALL) }
    val categories by produceState(emptyList<Category>(), channels, favorites) { value = withContext(Dispatchers.IO) { app.liveTv.categories() } }
    val hiddenGroups = settings.hiddenGuideCategoryIds
    val englishOnly = settings.englishLiveCategoriesOnly
    val shownGroups = settings.shownEnglishCategoryIds
    LaunchedEffect(hiddenGroups, categoryId, englishOnly, shownGroups) {
        if (categoryId != Category.ALL && categoryId != Category.FAVORITES &&
            !ChannelCategories.visible(categoryId, englishOnly, shownGroups, hiddenGroups)) categoryId = Category.ALL
    }
    val lineup by produceState(GuideLineup.EMPTY, channels, favorites, hiddenGroups, englishOnly, shownGroups) {
        val inputChannels = channels
        val inputFavorites = favorites
        val inputHidden = hiddenGroups
        value = withContext(Dispatchers.Default) { GuideLineup.of(inputChannels, inputFavorites, inputHidden, englishOnly, shownGroups) }
    }
    val selectedLineup = lineup.view(categoryId)
    val list = selectedLineup.channels
    val positions = selectedLineup.positions
    val favoriteKeys = lineup.favoriteKeys
    val shortEpgReads = remember { Semaphore(2) }

    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) { while (isActive) { delay(30_000); now = Instant.now(); app.liveTv.refreshIfStale() } }
    val days = com.aaron.nasmoviestv.core.livetv.GuideCatalog.days(settings.guideDays)
    val zone = ZoneId.systemDefault()
    val today = now.atZone(zone).toLocalDate()
    val liveStart = GuideTime.floorToHalfHour(now)
    val horizonEnd = now.plusSeconds(days * 86400L)
    val lastDay = java.time.temporal.ChronoUnit.DAYS.between(today, horizonEnd.minusSeconds(1).atZone(zone).toLocalDate()).toInt().coerceAtLeast(0)
    // Persist an absolute anchor instead of a date page; a visible six-hour slice can straddle midnight.
    var timelineStart by rememberSaveable { mutableStateOf<Long?>(null) }
    val windowStart = timelineStart?.let(Instant::ofEpochSecond)?.coerceIn(liveStart, maxOf(liveStart, horizonEnd.minusSeconds(1))) ?: liveStart
    val windowEnd = minOf(windowStart.plusSeconds(GUIDE_WINDOW_SECONDS), horizonEnd)
    val selectedDate = java.time.temporal.ChronoUnit.DAYS.between(today, windowStart.atZone(zone).toLocalDate()).toInt().coerceIn(0, lastDay)
    val readFrom = GuideTime.browseCacheStart(windowStart)
    val readTo = GuideTime.browseCacheEnd(readFrom)
    val lastRefresh = status.lastRefresh
    // Keep showing the previous rows until the current refresh's rows have been read from Room.
    val caches = remember(app.liveTv) { LinkedHashMap<Instant, SnapshotStateMap<String, CachedGuideRow>>() }
    val cache = remember(caches, readFrom) { caches.getOrPut(readFrom) { mutableStateMapOf() } }
    fun isCurrent(row: CachedGuideRow?): Boolean = row != null && row.lastRefresh == lastRefresh

    suspend fun readGuideRows(rows: List<LiveChannel>, from: Instant, to: Instant): Map<String, CachedGuideRow>? {
        val loaded = app.liveTv.programmes(rows, from, to).mapValues { (_, programmes) ->
            CachedGuideRow(programmes, lastRefresh)
        }
        currentCoroutineContext().ensureActive()
        return loaded.takeIf { app.liveTv.status.value.lastRefresh == lastRefresh }
    }

    var focusedCh by remember { mutableStateOf<LiveChannel?>(null) }
    var focusedProg by remember { mutableStateOf<EpgProgramme?>(null) }
    var lastGridFocus by remember { mutableStateOf<GuideGridFocus?>(null) }
    // Keep the user's logical grid selection even when a refreshed EPG removes its focus node.
    var gridFocusIntent by remember { mutableStateOf(false) }
    var restoredProgramme by remember { mutableStateOf<Instant?>(null) }
    var menu by remember { mutableStateOf<GuideMenu?>(null) }
    LaunchedEffect(list, categoryId) {
        if (focusedCh == null || focusedCh?.key !in positions) {
            focusedCh = list.firstOrNull()
            focusedProg = null
        }
    }
    val focusedProgrammes = focusedCh?.let { cache[it.key]?.programmes }
    val focusedTime = lastGridFocus?.takeIf { it.channelKey == focusedCh?.key }?.start
    LaunchedEffect(focusedCh?.key, focusedProgrammes, windowStart, restoredProgramme, focusedTime) {
        val anchor = restoredProgramme ?: focusedTime ?: focusedProg?.start ?: if (timelineStart == null) now else windowStart
        focusedProg = focusedProgrammes?.firstOrNull { p -> !p.start.isAfter(anchor) && p.end.isAfter(anchor) }
    }

    val listState = rememberLazyListState()
    // Query the visible rows together; a few hundred cached rows and two adjacent blocks
    // are enough to keep the remote responsive without retaining the whole channel catalog.
    LaunchedEffect(app.liveTv, list, readFrom, lastRefresh) {
        snapshotFlow {
            val visible = listState.layoutInfo.visibleItemsInfo
            val first = visible.firstOrNull()?.index ?: 0
            val last = visible.lastOrNull()?.index ?: 7
            (first / 8 * 8) to (last / 8 * 8 + 7)
        }.collectLatest { (first, last) ->
            val start = (first - 12).coerceIn(0, list.size)
            val end = (last + 17).coerceIn(start, list.size)
            val visible = list.subList(first.coerceIn(start, end), (last + 1).coerceIn(first.coerceIn(start, end), end))
            val nearby = list.subList(start, end)
            suspend fun fill(
                rows: List<LiveChannel>,
                anchor: Instant,
                target: SnapshotStateMap<String, CachedGuideRow>,
            ) {
                val stale = rows.filterNot { isCurrent(target[it.key]) }
                if (stale.isEmpty()) return
                val loaded = readGuideRows(stale, anchor, GuideTime.browseCacheEnd(anchor)) ?: return
                Snapshot.withMutableSnapshot {
                    loaded.forEach { (key, row) -> if (!isCurrent(target[key])) target[key] = row }
                }
            }
            fill(visible, readFrom, cache)
            fill(nearby, readFrom, cache)
            if (cache.size > 160) {
                val keep = nearby.mapTo(HashSet()) { it.key }
                Snapshot.withMutableSnapshot {
                    cache.keys.filterNot { it in keep }.forEach { cache.remove(it) }
                }
            }
            delay(225)
            val next = GuideTime.browseCacheStart(readFrom.plusSeconds(12 * 3600L))
            val ahead = caches.getOrPut(next) { mutableStateMapOf() }
            caches.keys.filter { it != readFrom && it != next && it != readFrom.minusSeconds(12 * 3600L) }
                .forEach { caches.remove(it) }
            if (ahead.size > 160) ahead.clear()
            if (next.isBefore(horizonEnd)) fill(nearby, next, ahead)
        }
    }
    val hScroll = rememberScrollState()
    val dateState = rememberLazyListState()
    val categoryState = rememberLazyListState()
    val categoryOptions = remember(categories, hiddenGroups, englishOnly, shownGroups) {
        listOf(
            Category(Category.ALL, "All channels", 0),
            Category(Category.FAVORITES, "Favorites", 0),
        ) + categories.filter { it.id != Category.ALL && it.id != Category.FAVORITES &&
            ChannelCategories.visible(it.id, englishOnly, shownGroups, hiddenGroups) }
            .sortedWith(ChannelCategories.order({ it.name }))
    }
    val gridRequesters = remember { HashMap<GuideGridFocus, FocusRequester>() }
    val categoryRequesters = remember { HashMap<String, FocusRequester>() }
    // 0 is pinned Now; dates and utility controls scroll, ending at Refresh.
    val lastToolbarIndex = lastDay + 4
    val toolbarRequesters = remember(lastToolbarIndex) { List(lastToolbarIndex + 1) { FocusRequester() } }
    val nowRequester = toolbarRequesters.first()
    val setupRequester = remember { FocusRequester() }
    val setupSearchRequester = remember { FocusRequester() }
    var lastToolbar by rememberSaveable { mutableStateOf(0) }
    var restoreSearch by rememberSaveable { mutableStateOf(false) }
    var pageFocus by remember { mutableStateOf<GuidePageFocus?>(null) }
    var scrollToPlaying by remember { mutableStateOf<String?>(null) }
    var focusPlayingOnReturn by remember { mutableStateOf<String?>(null) }
    // Keep the board mounted while changing its width; the lazy row and timeline retain their scroll.
    var drawerOpen by remember { mutableStateOf(false) }
    var pendingFocus by remember { mutableStateOf<Job?>(null) }
    var hoverPreviewAllowed by remember { mutableStateOf(false) }
    var savedOnThisVisit by remember { mutableStateOf(savedBrowse) }
    LaunchedEffect(savedOnThisVisit) {
        val mark = savedOnThisVisit ?: return@LaunchedEffect
        if (mark != savedBrowse) {
            delay(250)
            withContext(Dispatchers.IO) { bookmarkStore.write(mark) }
        }
    }
    fun saveBrowse(target: GuideGridFocus, index: Int) {
        restoreBrowse = false
        restoredProgramme = null
        hoverPreviewAllowed = true
        val bookmark = GuideBookmark(target.channelKey, categoryId, timelineStart, target.start?.epochSecond,
            (index - listState.firstVisibleItemIndex).coerceIn(0, 32), hScroll.value)
        if (savedOnThisVisit != bookmark) {
            savedOnThisVisit = bookmark
        }
    }
    fun request(fr: FocusRequester?): Boolean = runCatching { fr?.requestFocus() }.getOrNull() == true
    fun focusChannel(index: Int, preferred: GuideGridFocus? = null, at: Instant? = null): Boolean {
        val key = list.getOrNull(index)?.key ?: return false
        gridFocusIntent = true
        val channelTarget = GuideGridFocus(key)
        fun exactTarget(): GuideGridFocus {
            val loaded = cache[key]?.programmes
            val cell = if (at != null && loaded != null) {
                guideCells(loaded, windowStart, windowEnd).firstOrNull { !at.isBefore(it.start) && at.isBefore(it.end) }
            } else null
            return cell?.let { GuideGridFocus(key, it.start) }
                ?: preferred?.takeIf { it.channelKey == key } ?: channelTarget
        }
        if ((at == null || cache[key] != null) && request(gridRequesters[exactTarget()])) return true
        if (pendingFocus?.isActive != true) {
            pendingFocus = scope.launch {
                val visible = listState.layoutInfo.visibleItemsInfo
                if (visible.none { it.index == index }) {
                    val first = if (index == visible.lastOrNull()?.index?.plus(1)) {
                        (listState.firstVisibleItemIndex + 1).coerceAtMost(index)
                    } else index
                    listState.scrollToItem(first)
                }
                if (at != null && cache[key] == null) {
                    withTimeoutOrNull(120) { snapshotFlow { cache[key] }.filterNotNull().first() }
                }
                repeat(4) {
                    withFrameNanos { }
                    if (request(gridRequesters[exactTarget()])) return@launch
                }
                request(gridRequesters[channelTarget])
            }
        }
        return true
    }
    fun focusGrid(): Boolean {
        val previous = lastGridFocus
        val previousIndex = previous?.let { positions[it.channelKey] } ?: -1
        return if (previousIndex >= 0) focusChannel(previousIndex, previous, at = restoredProgramme)
        else focusChannel(listState.firstVisibleItemIndex.coerceAtMost(list.lastIndex))
    }
    fun focusToolbar(index: Int): Boolean {
        gridFocusIntent = false
        val i = index.coerceIn(0, lastToolbarIndex)
        pendingFocus?.cancel()
        if (request(toolbarRequesters[i])) return true
        pendingFocus = scope.launch {
            if (i in 1..lastToolbarIndex) dateState.scrollToItem(i - 1)
            repeat(4) {
                withFrameNanos { }
                if (request(toolbarRequesters[i])) return@launch
            }
            request(nowRequester)
        }
        return true
    }
    fun focusDate() = focusToolbar(selectedDate)
    fun focusCategory(index: Int): Boolean {
        val id = categoryOptions.getOrNull(index)?.id ?: return false
        gridFocusIntent = false
        pendingFocus?.cancel()
        if (request(categoryRequesters[id])) return true
        pendingFocus = scope.launch {
            withFrameNanos { }
            if (request(categoryRequesters[id])) return@launch
            categoryState.scrollToItem(index)
            repeat(4) {
                withFrameNanos { }
                if (request(categoryRequesters[id])) return@launch
            }
        }
        return true
    }
    fun openCategories(force: Boolean = false, selected: String = categoryId): Boolean {
        if (drawerOpen && !force) return true
        drawerOpen = true
        return focusCategory(categoryOptions.indexOfFirst { it.id == selected }.coerceAtLeast(0))
    }
    fun closeCategoriesToGrid(): Boolean {
        pendingFocus?.cancel()
        pendingFocus = null
        drawerOpen = false
        // Existing program nodes stay mounted; focus back immediately to restore the exact cell.
        if (!focusGrid()) request(nowRequester)
        return true
    }
    fun returnToRail(): Boolean {
        gridFocusIntent = false
        pendingFocus?.cancel()
        // Keep the drawer and board visible and mounted behind the main menu.
        nav.focusRail()
        return true
    }

    val recordedKeys = remember(recState) {
        recState.jobs.filter { it.status == JobStatus.SCHEDULED || it.status == JobStatus.RECORDING }.map { it.channelKey + "@" + it.programmeStart.epochSecond }.toSet()
    }
    val recordingNowKeys = remember(recState) { recState.jobs.filter { it.status == JobStatus.RECORDING }.map { it.channelKey + "@" + it.programmeStart.epochSecond }.toSet() }
    val seriesRules = remember(recState) { recState.rules.filter { it.kind == RecordingRule.Kind.SERIES } }
    fun seriesRuleFor(ch: LiveChannel, p: EpgProgramme) = seriesRules.firstOrNull { it.channelKey == ch.key && RecordingScheduler.normalizeTitle(it.title) == RecordingScheduler.normalizeTitle(p.title) }

    val pb = com.aaron.nasmoviestv.ui.player.LocalPlayback.current
    fun play(ch: LiveChannel) {
        val idx = positions[ch.key] ?: -1
        val inPreview = pb.isLive && pb.mode == com.aaron.nasmoviestv.ui.player.PlayerMode.PREVIEW
        when {
            // The preview is already this channel: OK goes back to full screen.
            inPreview && pb.currentLiveKey == ch.key -> pb.expandLivePreview()
            // Preview playing: OK on another channel switches it (stays in the preview window).
            inPreview -> if (idx >= 0) pb.switchLive(list, idx) else pb.switchLive(listOf(ch), 0)
            else -> nav.play(if (idx >= 0) PlayRequest.Live(list, idx) else PlayRequest.Live(listOf(ch), 0))
        }
    }

    val fullPlayback = pb.session != null && pb.effectiveMode == com.aaron.nasmoviestv.ui.player.PlayerMode.FULL
    val miniPlaying = pb.isLive && pb.mode == com.aaron.nasmoviestv.ui.player.PlayerMode.PREVIEW
    var handledClose by remember { mutableStateOf(pb.explicitCloseTick) }
    LaunchedEffect(pb.explicitCloseTick) {
        if (pb.explicitCloseTick == handledClose) return@LaunchedEffect
        handledClose = pb.explicitCloseTick
        if (!railFocused) {
            withFrameNanos { }
            if (drawerOpen) openCategories(force = true)
            else if (!focusGrid()) focusToolbar(lastToolbar)
        }
    }
    BackHandler(enabled = !railFocused && !fullPlayback && menu == null) {
        if (drawerOpen || settings.playlists.isEmpty()) returnToRail() else openCategories()
    }

    val actualPlaying = if (pb.isLive) pb.currentLiveKey ?: (pb.session?.request as? PlayRequest.Live)
        ?.let { it.channels.getOrNull(it.index)?.key } else null
    var wasFull by remember { mutableStateOf(false) }
    var initializedPlayback by remember { mutableStateOf(false) }
    var handledEntry by remember { mutableStateOf(entryRequest) }
    val recordingDialog = recordFlow.request != null || recordFlow.pickingFor != null || recordFlow.conflict != null
    var restoreAfterMenu by remember { mutableStateOf(false) }

    LaunchedEffect(lastGridFocus, focusedProgrammes, windowStart, windowEnd, railFocused, fullPlayback, menu, recordingDialog, gridFocusIntent) {
        if (!gridFocusIntent || railFocused || fullPlayback || drawerOpen || menu != null || recordingDialog || pageFocus != null ||
            restoreBrowse || nav.guideJump != null || focusPlayingOnReturn != null || pendingFocus?.isActive == true) return@LaunchedEffect
        val previous = lastGridFocus ?: return@LaunchedEffect
        val time = previous.start ?: return@LaunchedEffect
        val index = positions[previous.channelKey] ?: return@LaunchedEffect
        val cells = guideCells(cache[previous.channelKey]?.programmes.orEmpty(), windowStart, windowEnd)
        val replacement = coveringGuideCellStart(cells, time) ?: return@LaunchedEffect
        if (replacement == time) return@LaunchedEffect
        withFrameNanos { }
        if (gridFocusIntent && lastGridFocus == previous) focusChannel(index, GuideGridFocus(previous.channelKey, replacement))
    }

    fun enterGuide() {
        if (settings.playlists.isEmpty()) {
            scope.launch { withFrameNanos { }; request(setupRequester) }
            return
        }
        if (miniPlaying && actualPlaying != null) {
            val selected = if (actualPlaying in positions) categoryId else Category.ALL
            categoryId = selected
            timelineStart = null
            pageFocus = null
            focusedProg = null
            lastGridFocus = GuideGridFocus(actualPlaying)
            scrollToPlaying = actualPlaying
            scope.launch { hScroll.scrollTo(0) }
            openCategories(force = true, selected = selected)
        } else openCategories(force = true)
    }
    LaunchedEffect(Unit) {
        // Home/Favorites can navigate directly into Guide content without touching its rail tab.
        if (!railFocused && !fullPlayback && !miniPlaying && !restoreSearch && nav.guideJump == null) enterGuide()
    }
    LaunchedEffect(entryRequest, fullPlayback) {
        if (entryRequest != handledEntry && !fullPlayback) {
            handledEntry = entryRequest
            if (!restoreSearch && (entryRequest > 0 || !railFocused)) enterGuide()
        }
    }
    LaunchedEffect(fullPlayback, miniPlaying) {
        val returning = miniPlaying && (wasFull && !fullPlayback || !initializedPlayback && !railFocused)
        initializedPlayback = true
        wasFull = fullPlayback
        if (returning && !restoreSearch && nav.guideJump == null) {
            if (actualPlaying == null || settings.playlists.isEmpty()) enterGuide()
            else {
                pendingFocus?.cancel()
                pendingFocus = null
                scrollToPlaying = null
                drawerOpen = false
                pageFocus = null
                timelineStart = null
                restoredProgramme = null
                focusedProg = null
                focusPlayingOnReturn = actualPlaying
            }
        }
    }
    LaunchedEffect(focusPlayingOnReturn, lineup, categoryId, fullPlayback, railFocused, nav.guideJump) {
        val key = focusPlayingOnReturn ?: return@LaunchedEffect
        if (fullPlayback || nav.guideJump != null) {
            focusPlayingOnReturn = null
            return@LaunchedEffect
        }
        if (railFocused || lineup.byKey.isEmpty()) return@LaunchedEffect
        val targetCategory = lineup.playbackReturnCategory(categoryId, key)
        if (targetCategory == null) {
            focusPlayingOnReturn = null
            if (!focusGrid()) focusDate()
            return@LaunchedEffect
        }
        if (targetCategory != categoryId) {
            categoryId = targetCategory
            return@LaunchedEffect
        }
        val index = positions[key] ?: return@LaunchedEffect
        val target = GuideGridFocus(key)
        drawerOpen = false
        lastGridFocus = target
        focusedCh = list[index]
        hScroll.scrollTo(0)
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
        // Allow the full-screen overlay to detach and the lazy row to appear.
        withFrameNanos { }
        focusChannel(index, target)
        focusPlayingOnReturn = null
    }
    LaunchedEffect(restoreBrowse, lineup, categoryId, fullPlayback, miniPlaying, nav.guideJump) {
        val bookmark = savedBrowse ?: return@LaunchedEffect
        if (!restoreBrowse || lineup.byKey.isEmpty()) return@LaunchedEffect
        if (fullPlayback || miniPlaying || nav.guideJump != null) {
            restoreBrowse = false
            return@LaunchedEffect
        }
        val visible = lineup.view(categoryId)
        val index = visible.positions[bookmark.channel]
        if (index == null && categoryId != Category.ALL) {
            categoryId = Category.ALL
            if (drawerOpen && !railFocused) openCategories(force = true, selected = Category.ALL)
            return@LaunchedEffect
        }
        if (index != null) {
            timelineStart = bookmark.validTimeline(liveStart, horizonEnd)
            val start = timelineStart?.let(Instant::ofEpochSecond) ?: liveStart
            val end = minOf(start.plusSeconds(GUIDE_WINDOW_SECONDS), horizonEnd)
            restoredProgramme = bookmark.validProgramme(start, end)
            focusedCh = visible.channels[index]
            focusedProg = null
            lastGridFocus = GuideGridFocus(bookmark.channel, restoredProgramme)
            listState.requestScrollToItem((index - bookmark.rowOffset).coerceAtLeast(0))
            val sameWindow = start.epochSecond == bookmark.timeline || (bookmark.timeline == null && restoredProgramme != null)
            if (sameWindow && bookmark.timeOffset > 0) {
                withFrameNanos { }
                hScroll.scrollTo(bookmark.timeOffset.coerceAtMost(hScroll.maxValue))
            }
        }
        restoreBrowse = false
    }
    LaunchedEffect(nav.guideJump, lineup, categoryId, windowStart, railFocused, fullPlayback, hiddenGroups, englishOnly, shownGroups) {
        val jump = nav.guideJump ?: return@LaunchedEffect
        if (railFocused || fullPlayback) return@LaunchedEffect
        val target = lineup.byKey[jump.channelKey]
        if (target != null && !ChannelCategories.visible(target.group, englishOnly, shownGroups, hiddenGroups)) {
            nav.guideJump = null
            enterGuide()
            toast(ctx, "This channel’s category is hidden. Show it in Settings → Live TV / IPTV → Guide categories.")
            return@LaunchedEffect
        }
        if (target == null) {
            if (lineup.byKey.isNotEmpty()) { nav.guideJump = null; enterGuide() }
            return@LaunchedEffect
        }
        val targetTime = maxOf(now, jump.at ?: now).coerceAtMost(horizonEnd.minusSeconds(1))
        val anchor = GuideTime.floorToHalfHour(targetTime)
        if (categoryId != Category.ALL || windowStart != anchor) {
            categoryId = Category.ALL
            timelineStart = if (anchor == liveStart) null else anchor.epochSecond
            focusedProg = null
            return@LaunchedEffect
        }
        val index = positions[jump.channelKey] ?: -1
        if (index < 0) return@LaunchedEffect
        pendingFocus?.cancel()
        pendingFocus = null
        drawerOpen = false
        pageFocus = null
        scrollToPlaying = null
        focusedCh = list[index]
        lastGridFocus = GuideGridFocus(jump.channelKey)
        hScroll.scrollTo(0)
        listState.scrollToItem(index)
        withFrameNanos { }
        focusChannel(index, at = targetTime)
        nav.guideJump = null
    }
    LaunchedEffect(scrollToPlaying, list, drawerOpen) {
        val key = scrollToPlaying ?: return@LaunchedEffect
        val index = positions[key] ?: -1
        if (index >= 0 && drawerOpen) {
            listState.scrollToItem(index)
            focusedCh = list[index]
            lastGridFocus = GuideGridFocus(key)
            scrollToPlaying = null
        }
    }
    LaunchedEffect(restoreSearch) {
        if (restoreSearch && nav.restoreFocus) {
            nav.restoreFocus = false
            restoreSearch = false
            withFrameNanos { }
            if (!request(setupSearchRequester)) focusDate()
        }
    }
    LaunchedEffect(menu, recordingDialog, fullPlayback) {
        if (menu != null) restoreAfterMenu = true
        else if (fullPlayback) restoreAfterMenu = false
        else if (restoreAfterMenu && !recordingDialog) {
            // Give a recording picker/conflict dialog time to take over after Record/Record Series.
            withFrameNanos { }
            withFrameNanos { }
            if (recordFlow.request == null && recordFlow.pickingFor == null && recordFlow.conflict == null) {
                restoreAfterMenu = false
                focusGrid()
            }
        }
    }

    fun openSearch() {
        gridFocusIntent = false
        nav.restoreFocus = false
        restoreSearch = true
        nav.push(Route.Search)
    }

    if (settings.playlists.isEmpty()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.End) {
            PillButton("Search", { openSearch() },
                Modifier.focusRequester(setupSearchRequester), icon = Icons.Filled.Search)
        }
        EmptyState("Set up Live TV", "Sign in with your IPTV provider's Xtream Codes login (or add an M3U link) in Settings → Live TV.", Modifier.padding(top = 80.dp)) {
            PillButton("Add Xtream login", { nav.push(Route.EditPlaylist(null)) }, Modifier.tabEntry().focusRequester(setupRequester), primary = true)
        }
        return
    }

    fun selectCategory(id: String) {
        restoreBrowse = false
        restoredProgramme = null
        if (categoryId == id) return
        pendingFocus?.cancel()
        categoryId = id
        lastGridFocus = null
        focusedCh = null
        focusedProg = null
        listState.requestScrollToItem(0)
    }
    fun jumpToDate(date: Int) {
        gridFocusIntent = false
        restoreBrowse = false
        restoredProgramme = null
        val key = lastGridFocus?.channelKey
        lastGridFocus = key?.let { GuideGridFocus(it) }
        pageFocus = null
        timelineStart = if (date == 0) null else today.plusDays(date.toLong()).atStartOfDay(zone).toEpochSecond()
        focusedProg = null
        scope.launch { hScroll.scrollTo(0) }
    }
    fun pageTimeline(channel: LiveChannel, forward: Boolean): Boolean {
        val next = GuideTime.adjacentWindow(windowStart, windowEnd, liveStart, horizonEnd, forward) ?: return false
        pendingFocus?.cancel()
        pendingFocus = null
        timelineStart = if (next == liveStart) null else next.epochSecond
        pageFocus = GuidePageFocus(channel.key, next, last = !forward)
        return true
    }
    LaunchedEffect(pageFocus, windowStart) {
        val page = pageFocus ?: return@LaunchedEffect
        if (windowStart != page.start) { pageFocus = null; return@LaunchedEffect }
        val loaded = cache[page.channelKey]?.programmes ?: withTimeoutOrNull(140) {
            snapshotFlow { cache[page.channelKey]?.programmes }.filterNotNull().first()
        }.orEmpty()
        val cells = guideCells(loaded, windowStart, windowEnd)
        val target = (if (page.last) cells.lastOrNull() else cells.firstOrNull())?.let { GuideGridFocus(page.channelKey, it.start) }
        withFrameNanos { }
        hScroll.scrollTo(if (page.last) hScroll.maxValue else 0)
        val index = positions[page.channelKey] ?: -1
        if (index >= 0) focusChannel(index, target)
        pageFocus = null
    }
    fun toolbarModifier(index: Int): Modifier = Modifier.focusRequester(toolbarRequesters[index])
        .onFocusChanged { if (it.isFocused) lastToolbar = index }
        .onPreviewKeyEvent { e ->
            val key = e.nativeKeyEvent
            if (key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
            when (key.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> index == 0 || focusToolbar(index - 1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> index == lastToolbarIndex || focusToolbar(index + 1)
                KeyEvent.KEYCODE_DPAD_UP -> { gridFocusIntent = false; request(pb.previewFocus); true }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (drawerOpen) closeCategoriesToGrid() else focusGrid()
                else -> false
            }
        }

    BoxWithConstraints(Modifier.fillMaxSize().background(c.guide.canvas)) {
        val previewHeight = (maxHeight * settings.guideLayout.previewFraction).coerceIn(88.dp, 290.dp)
            .coerceAtMost((maxHeight - 114.dp).coerceAtLeast(0.dp))
        // Scale against the whole screen, not the remaining pane. Opening either left panel
        // clips the right-hand end, instead of rebuilding the timeline at a different zoom.
        val fullWidth = LocalConfiguration.current.screenWidthDp.dp.coerceAtLeast(maxWidth)
        val channelWidth = (settings.guideChannelWidth * 0.78f).dp
            .coerceIn(112.dp, (fullWidth * 0.245f).coerceAtLeast(112.dp))
        val dpPerMin = ((fullWidth - channelWidth) / 150f).coerceAtLeast(2.dp)
        val categoryWidth = (fullWidth * 0.21f).coerceIn(148.dp, 220.dp)
        val pxPerMin = with(LocalDensity.current) { dpPerMin.toPx() }
        fun visibleTime(): Instant = windowStart.plusSeconds((hScroll.value / pxPerMin * 60).toLong())
            .coerceIn(windowStart, windowEnd.minusSeconds(1).coerceAtLeast(windowStart))

        Row(Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = drawerOpen,
                modifier = Modifier.fillMaxHeight(),
                enter = expandHorizontally(expandFrom = Alignment.Start),
                exit = shrinkHorizontally(shrinkTowards = Alignment.Start),
            ) {
                Column(Modifier.width(categoryWidth).fillMaxHeight().background(c.guide.drawer).padding(horizontal = 8.dp)) {
                    // This is the existing blank square above Categories. Give it the title
                    // without changing its measured height, scrolling, or focus behavior.
                    GuideChannelPanel(focusedCh,
                        Modifier.fillMaxWidth().fillMaxHeight(1f / 3f), guideLogos[focusedCh?.key].orEmpty())
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        state = categoryState,
                        contentPadding = PaddingValues(bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        itemsIndexed(categoryOptions, key = { _, it -> it.id }) { index, category ->
                            val fr = remember(category.id) { FocusRequester() }
                            DisposableEffect(category.id, fr) {
                                categoryRequesters[category.id] = fr
                                onDispose { categoryRequesters.remove(category.id, fr) }
                            }
                            GuideCategoryRow(
                                category.name, category.id == categoryId,
                                Modifier.fillMaxWidth().focusRequester(fr).onPreviewKeyEvent { e ->
                                    val key = e.nativeKeyEvent
                                    if (key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                                    when (key.keyCode) {
                                        KeyEvent.KEYCODE_DPAD_LEFT -> true
                                        KeyEvent.KEYCODE_DPAD_RIGHT -> key.repeatCount > 0 || closeCategoriesToGrid()
                                        KeyEvent.KEYCODE_DPAD_UP -> if (index > 0) focusCategory(index - 1) else focusToolbar(lastToolbar)
                                        KeyEvent.KEYCODE_DPAD_DOWN -> index == categoryOptions.lastIndex || focusCategory(index + 1)
                                        else -> false
                                    }
                                },
                            ) { selectCategory(category.id) }
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (previewHeight > 0.dp) {
                    PreviewPane(focusedCh, focusedProg, now, settings.guidePreviewVideo && hoverPreviewAllowed && foreground && !railFocused && !drawerOpen,
                        settings.networkCachingMs, recordedKeys, status.busy, status.message ?: status.error, pb, pb.currentLiveChannel?.name ?: pb.currentLiveKey?.let { lineup.byKey[it]?.name }, previewHeight,
                        titleInDrawer = drawerOpen,
                        controls = Modifier.onPreviewKeyEvent { e ->
                            val key = e.nativeKeyEvent
                            if (key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                            when (key.keyCode) {
                                KeyEvent.KEYCODE_DPAD_DOWN -> focusToolbar(lastToolbar)
                                KeyEvent.KEYCODE_DPAD_UP -> true
                                else -> false
                            }
                        }, onInactivePlay = { (focusedCh ?: list.firstOrNull())?.let(::play) }, guideLogos = guideLogos[focusedCh?.key].orEmpty())
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PillButton("Now", { jumpToDate(0) }, Modifier.tabEntry().then(toolbarModifier(0)), primary = selectedDate == 0)
                    LazyRow(
                        Modifier.weight(1f), state = dateState,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items((1..lastDay).toList(), key = { it }) { offset ->
                            val date = today.plusDays(offset.toLong())
                            PillButton(date.format(DateTimeFormatter.ofPattern("EEE MMM d")), { jumpToDate(offset) },
                                toolbarModifier(offset), primary = selectedDate == offset)
                        }
                        item { PillButton("Recordings", { nav.goTab(Tab.RECORDINGS) }, toolbarModifier(lastDay + 1)) }
                        item { PillButton("EPG Manager", { nav.push(Route.GuideSources) }, toolbarModifier(lastDay + 2)) }
                        item { PillButton("Add IPTV", { nav.push(Route.EditPlaylist(null)) }, toolbarModifier(lastDay + 3)) }
                        item { PillButton(if (status.busy) "Refreshing…" else "Refresh", { if (!status.busy) app.liveTv.refresh(force = true) }, toolbarModifier(lastDay + 4), icon = Icons.Filled.Refresh) }
                    }
                }
                // ---- Grid ----
                if (list.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        EmptyState(if (channels.isEmpty()) (if (status.busy) "Loading channels…" else "No channels yet") else "Nothing here",
                            if (categoryId == Category.FAVORITES && channels.isNotEmpty()) "Hold OK (or press ☰) on a channel to add it to Favorites." else if (categoryId == Category.ALL && channels.isNotEmpty() && hiddenGroups.isNotEmpty()) "Show categories again in Settings → Live TV / IPTV → Guide categories." else status.error ?: "") {
                            if (!status.busy && channels.isEmpty()) PillButton("Refresh", { app.liveTv.refresh(force = true) }, icon = Icons.Filled.Refresh)
                        }
                    }
                } else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clip(RectangleShape)) {
                    val headerHeight = 24.dp
                    val rowHeight = ((maxHeight - headerHeight) / settings.guideLayout.targetRows.toFloat())
                        .coerceIn(29.dp, 42.dp)
                    val density = LocalDensity.current
                    Column(Modifier.fillMaxSize()) {
                        // Time header
                        Row(Modifier.fillMaxWidth().height(headerHeight).background(c.guide.header), verticalAlignment = Alignment.CenterVertically) {
                            Text(dayFmt.format(windowStart), Modifier.width(channelWidth).padding(start = 7.dp), style = MaterialTheme.typography.labelSmall,
                                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(Modifier.weight(1f).horizontalScroll(hScroll, enabled = false)) {
                                var t = windowStart
                                while (t.isBefore(windowEnd)) {
                                    val midnight = t.atZone(zone).toLocalTime() == java.time.LocalTime.MIDNIGHT
                                    Text(if (midnight) midnightFmt.format(t) else timeFmt.format(t), Modifier.width(dpPerMin * 30f).padding(start = 6.dp), style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1)
                                    t = t.plusSeconds(1800)
                                }
                            }
                        }
                        LazyColumn(
                            state = listState, modifier = Modifier.fillMaxSize().onPreviewKeyEvent { e ->
                                val k = e.nativeKeyEvent
                                if (k.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                                val delta = when (k.keyCode) { KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> -1; KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> 1; else -> 0 }
                                if (delta == 0) return@onPreviewKeyEvent false
                                val visible = listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
                                val target = (listState.firstVisibleItemIndex + delta * visible).coerceIn(0, list.lastIndex)
                                focusChannel(target)
                            },
                            contentPadding = PaddingValues(bottom = 2.dp),
                        ) {
                            itemsIndexed(list, key = { _, ch -> ch.key }) { index, ch ->
                                val row = cache[ch.key]
                                val progs = row?.programmes
                                val needsMore = isCurrent(row) && progs != null && GuideTime.needsProviderListings(progs, windowStart, windowEnd, now)
                                LaunchedEffect(ch.key, readFrom, lastRefresh, needsMore) {
                                    if (needsMore && ch.key.contains("|xt")) {
                                        delay(350)
                                        val loaded = shortEpgReads.withPermit {
                                            app.liveTv.status.value.lastRefresh == lastRefresh && app.liveTv.fillShortEpg(ch)
                                        }
                                        if (loaded) readGuideRows(listOf(ch), readFrom, readTo)?.get(ch.key)?.let { cache[ch.key] = it }
                                    }
                                }
                                val target = remember(ch.key) { GuideGridFocus(ch.key) }
                                val fr = remember(target) { FocusRequester() }
                                DisposableEffect(target, fr) {
                                    gridRequesters[target] = fr
                                    onDispose { gridRequesters.remove(target, fr) }
                                }
                                Row(Modifier.fillMaxWidth().height(rowHeight).padding(bottom = 1.dp)) {
                                    ChannelCell(ch, guideLogos[ch.key].orEmpty(), ch.key in favoriteKeys, actualPlaying == ch.key, Modifier.width(channelWidth).fillMaxHeight().focusRequester(fr)
                                        .onPreviewKeyEvent { e ->
                                            val key = e.nativeKeyEvent
                                            if (key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                                            when (key.keyCode) {
                                                KeyEvent.KEYCODE_DPAD_DOWN -> index == list.lastIndex || focusChannel(index + 1)
                                                KeyEvent.KEYCODE_DPAD_UP -> if (index == 0) focusDate() else focusChannel(index - 1)
                                                KeyEvent.KEYCODE_DPAD_LEFT -> key.repeatCount > 0 || openCategories(force = true)
                                                KeyEvent.KEYCODE_DPAD_RIGHT -> focusChannel(index, at = visibleTime())
                                                else -> false
                                            }
                                        }
                                        .onFocusChanged { if (it.isFocused) {
                                            gridFocusIntent = true
                                            lastGridFocus = target
                                            focusedCh = ch
                                            saveBrowse(target, index)
                                            focusedProg = cache[ch.key]?.programmes?.firstOrNull { p -> !p.start.isAfter(Instant.now()) && p.end.isAfter(Instant.now()) }
                                        } },
                                        onClick = { play(ch) },
                                        onLongClick = {
                                            menu = GuideMenu.Chan(ch)
                                        })
                                    Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hScroll)) {
                                        Row(Modifier.fillMaxHeight()) {
                                            val cells = remember(progs, windowStart, windowEnd) { guideCells(progs.orEmpty(), windowStart, windowEnd) }
                                            for ((cellIndex, cell) in cells.withIndex()) {
                                                key(cell.start) {
                                                    val minutes = (cell.end.epochSecond - cell.start.epochSecond) / 60f
                                                    val p = cell.programme
                                                    val recordingKey = p?.let { ch.key + "@" + it.start.epochSecond }
                                                    val cellTarget = remember(ch.key, cell.start) { GuideGridFocus(ch.key, cell.start) }
                                                    val cellRequester = remember(cellTarget) { FocusRequester() }
                                                    DisposableEffect(cellTarget, cellRequester) {
                                                        gridRequesters[cellTarget] = cellRequester
                                                        onDispose { gridRequesters.remove(cellTarget, cellRequester) }
                                                    }
                                                    ProgrammeCell(
                                                        p, cell.start.isAfter(p?.start ?: cell.start), recordingKey != null && recordingKey in recordedKeys, recordingKey != null && recordingKey in recordingNowKeys,
                                                        p != null && seriesRuleFor(ch, p) != null, now,
                                                        Modifier.width(dpPerMin * minutes).fillMaxHeight().padding(end = 1.dp)
                                                            .focusRequester(cellRequester)
                                                            .onPreviewKeyEvent { e ->
                                                                val k = e.nativeKeyEvent
                                                                if (k.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                                                                when (k.keyCode) {
                                                                    KeyEvent.KEYCODE_DPAD_UP -> if (index == 0) focusDate()
                                                                        else focusChannel(index - 1, at = maxOf(cell.start, visibleTime()))
                                                                    KeyEvent.KEYCODE_DPAD_DOWN -> index == list.lastIndex ||
                                                                        focusChannel(index + 1, at = maxOf(cell.start, visibleTime()))
                                                                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (cellIndex == cells.lastIndex) {
                                                                        pageTimeline(ch, forward = true); true
                                                                    } else focusChannel(index, GuideGridFocus(ch.key, cells[cellIndex + 1].start))
                                                                    KeyEvent.KEYCODE_DPAD_LEFT -> if (cellIndex == 0) {
                                                                        pageTimeline(ch, forward = false) || focusChannel(index)
                                                                    } else focusChannel(index, GuideGridFocus(ch.key, cells[cellIndex - 1].start))
                                                                    else -> false
                                                                }
                                                            }
                                                            .onFocusChanged { if (it.isFocused) {
                                                                gridFocusIntent = true
                                                                lastGridFocus = cellTarget
                                                                focusedCh = ch
                                                                saveBrowse(cellTarget, index)
                                                                focusedProg = p
                                                            } },
                                                        onClick = {
                                                            if (p == null || (!p.start.isAfter(Instant.now()) && p.end.isAfter(Instant.now()))) play(ch) else menu = GuideMenu.Prog(ch, p)
                                                        },
                                                        onLongClick = { if (p != null) menu = GuideMenu.Prog(ch, p) else menu = GuideMenu.Chan(ch) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // Now-line
                    val nowX = with(density) { (channelWidth + dpPerMin * ((now.epochSecond - windowStart.epochSecond) / 60f)).roundToPx() } - hScroll.value
                    if (nowX > with(density) { channelWidth.roundToPx() } && nowX < with(density) { maxWidth.roundToPx() }) {
                        Box(Modifier.offset { IntOffset(nowX, 0) }.width(1.dp).fillMaxHeight().background(c.nowLine))
                    }
                }
            }
        }
    }

    // ---- Long-press menus ----
    when (val m = menu) {
        is GuideMenu.Prog -> {
            val (ch, p) = m
            val job = recState.jobs.firstOrNull { it.channelKey == ch.key && it.programmeStart == p.start && it.status.isActive }
            val series = seriesRuleFor(ch, p)
            val airing = !p.start.isAfter(Instant.now()) && p.end.isAfter(Instant.now())
            val ended = !p.end.isAfter(Instant.now())
            OptionsDialog(p.title, "${ch.name} · ${dayFmt.format(p.start)} – ${timeFmt.format(p.end)}" + (p.guideSourceName?.let { " · Guide: $it" } ?: "") + (p.episodeLabel?.let { " · $it" } ?: ""), listOfNotNull(
                if (airing) MenuOption("Watch now", Icons.Filled.PlayArrow) { play(ch) } else null,
                when {
                    job != null -> MenuOption(if (job.status == JobStatus.RECORDING) "Stop recording" else "Cancel recording", Icons.Filled.Cancel, c.record) { app.recorder.cancelJob(job.id); toast(ctx, "Cancelled") }
                    !ended -> MenuOption("Record", Icons.Filled.FiberManualRecord, c.record) { recordFlow.record(p, ch, false) }
                    else -> null
                },
                if (series != null) MenuOption("Cancel series recording", Icons.Filled.Cancel, c.record) { app.recorder.removeRule(series.id); toast(ctx, "Series recording removed") }
                else MenuOption("Record series", Icons.Filled.Repeat, c.record) { recordFlow.record(p, ch, true) },
                MenuOption(if (ch.key in favorites) "Remove channel from Favorites" else "Favorite channel", if (ch.key in favorites) Icons.Filled.StarBorder else Icons.Filled.Star, c.favorite) {
                    app.liveTv.toggleFavorite(ch.key); toast(ctx, if (ch.key in favorites) "Removed from Favorites" else "Added to Favorites")
                },
            ), onDismiss = { menu = null })
        }
        is GuideMenu.Chan -> {
            val ch = m.ch
            OptionsDialog(ch.name, ch.group, listOfNotNull(
                MenuOption(if (ch.key in favorites) "Remove from Favorites" else "Add to Favorites", Icons.Filled.Star, c.favorite) {
                    app.liveTv.toggleFavorite(ch.key); toast(ctx, if (ch.key in favorites) "Removed ${ch.name} from Favorites" else "Added ${ch.name} to Favorites")
                },
                MenuOption("Watch", Icons.Filled.PlayArrow) { play(ch) },
                if (ch.key in favorites) MenuOption("Move up", Icons.Filled.ArrowUpward) { app.liveTv.moveFavorite(ch.key, -1) } else null,
                if (ch.key in favorites) MenuOption("Move down", Icons.Filled.ArrowDownward) { app.liveTv.moveFavorite(ch.key, 1) } else null,
                MenuOption("Match guide…", Icons.Filled.Search) { menu = GuideMenu.Match(ch) },
            ), onDismiss = { if (menu is GuideMenu.Chan) menu = null })
        }
        is GuideMenu.Match -> GuideMatchDialog(m.ch, settings.epgOverrides[m.ch.key]) { menu = null }
        null -> {}
    }
    RecordFlowHost(recordFlow)
}

@Composable
private fun GuideCategoryRow(name: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val shape = RectangleShape
    Surface(
        onClick = onClick,
        modifier = modifier.height(30.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) c.guide.header else Color.Transparent,
            contentColor = Color.White,
            focusedContainerColor = c.guide.focus,
            focusedContentColor = c.guide.onFocus,
        ),
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 7.dp), contentAlignment = Alignment.CenterStart) {
            Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ChannelCell(ch: LiveChannel, guideLogos: List<String>, favorite: Boolean, playing: Boolean, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    val c = LocalAppColors.current
    val shape = RectangleShape
    Surface(
        onClick = onClick, onLongClick = onLongClick, modifier = modifier.padding(end = 1.dp).onMenuKey(onLongClick),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (playing) c.guide.onAir else c.guide.channel, focusedContainerColor = c.guide.focus, contentColor = Color.White, focusedContentColor = c.guide.onFocus),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (playing) Icon(Icons.Filled.PlayArrow, "Now playing", Modifier.width(24.dp).size(14.dp), tint = c.accent)
            else Text(ch.number?.toString() ?: "", Modifier.width(24.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            BoxWithConstraints(
                Modifier.width(34.dp).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                // Give provider logos a consistent lane and fill the row without clipping compact layouts.
                val logoSize = (maxHeight - 1.dp).coerceIn(16.dp, 34.dp)
                ChannelLogo(ch.name, ch.logo, logoSize, guideLogos)
            }
            Spacer(Modifier.width(6.dp))
            Text(ch.name, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (favorite) Icon(Icons.Filled.Star, null, Modifier.size(11.dp), tint = c.favorite)
        }
    }
}

@Composable
private fun ProgrammeCell(p: EpgProgramme?, continuesFromPast: Boolean, scheduled: Boolean, recordingNow: Boolean, series: Boolean, now: Instant, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    val c = LocalAppColors.current
    val shape = RectangleShape
    val airing = p != null && !p.start.isAfter(now) && p.end.isAfter(now)
    Surface(
        onClick = onClick, onLongClick = onLongClick, modifier = modifier.onMenuKey(onLongClick),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (p == null) c.guide.channel else if (airing) c.guide.onAir else c.guide.programme,
            focusedContainerColor = c.guide.focus, contentColor = if (p == null) c.guide.muted else Color.White, focusedContentColor = c.guide.onFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (continuesFromPast) Text("‹ ", style = MaterialTheme.typography.labelSmall)
            if (recordingNow || scheduled) { Box(Modifier.size(6.dp).clip(CircleShape).background(c.record)); Spacer(Modifier.width(6.dp)) }
            if (series) { Icon(Icons.Filled.Repeat, null, Modifier.size(10.dp), tint = c.record); Spacer(Modifier.width(4.dp)) }
            Text(p?.title ?: "No information", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Informational only; the title panel never takes remote focus. */
@Composable
private fun GuideChannelPanel(ch: LiveChannel?, modifier: Modifier, guideLogos: List<String>) {
    val c = LocalAppColors.current
    Box(modifier.padding(horizontal = 5.dp, vertical = 7.dp)
        .background(c.guide.header).padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center) {
        if (ch != null) ChannelLogo(ch.name, ch.logo, 64.dp, guideLogos)
        else Text("Live TV", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun PreviewPane(ch: LiveChannel?, p: EpgProgramme?, now: Instant, video: Boolean, cacheMs: Int, recorded: Set<String>, busy: Boolean, statusText: String?,
                        pb: com.aaron.nasmoviestv.ui.player.PlaybackController, playingName: String?, previewHeight: Dp,
                        titleInDrawer: Boolean, controls: Modifier = Modifier, onInactivePlay: () -> Unit = {}, guideLogos: List<String> = emptyList()) {
    val c = LocalAppColors.current
    DisposableEffect(Unit) { onDispose { pb.previewBounds = null } }
    val previewing = pb.session != null && pb.mode != com.aaron.nasmoviestv.ui.player.PlayerMode.FULL
    var previewFocused by remember { mutableStateOf(false) }
    val closeRequester = remember { FocusRequester() }
    val next = pb.dockedNextEpisode
    fun activate() { if (previewing) pb.mode = com.aaron.nasmoviestv.ui.player.PlayerMode.FULL else onInactivePlay() }
    val previewControls = controls
        .onPreviewKeyEvent { e ->
            val k = e.nativeKeyEvent
            if (k.action == KeyEvent.ACTION_DOWN && k.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) true
            else if (k.action == KeyEvent.ACTION_DOWN && k.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (previewing) runCatching { closeRequester.requestFocus() }
                true
            }
            else if (k.keyCode != KeyEvent.KEYCODE_DPAD_CENTER && k.keyCode != KeyEvent.KEYCODE_ENTER && k.keyCode != KeyEvent.KEYCODE_NUMPAD_ENTER) false
            else {
                if (k.action == KeyEvent.ACTION_UP && !k.isCanceled) activate()
                true
            }
        }
        .semantics {
            contentDescription = if (previewing) "Now playing. Press OK for full screen, right to close." else "Press OK to watch the selected channel."
            role = Role.Button
            onClick(label = "Play full screen") { activate(); true }
        }
        .focusRequester(pb.previewFocus)
        .onFocusChanged { previewFocused = it.isFocused }
        .focusable()
    BoxWithConstraints(Modifier.fillMaxWidth().height(previewHeight)
        .padding(start = 7.dp, end = 8.dp, top = 4.dp, bottom = 3.dp)) {
      val square = if (titleInDrawer) 0.dp else previewHeight.coerceIn(68.dp, 140.dp)
      val gutters = if (titleInDrawer) 8.dp else 16.dp
      val descriptionWidth = (maxWidth * 0.30f).coerceIn(110.dp, 220.dp)
      val playerWidth = minOf(maxHeight * (16f / 9f), maxWidth - square - gutters - descriptionWidth).coerceAtLeast(1.dp)
      Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!titleInDrawer) GuideChannelPanel(ch, Modifier.size(square), guideLogos)
        // Reserve room for the description even with the menu and category drawer open.
        // The VLC surface sits inside the outer focus outline, so it cannot cover the focus cue.
        Box(Modifier.width(playerWidth).aspectRatio(16f / 9f).then(previewControls)
            .border(if (previewFocused) 3.dp else 1.dp, if (previewFocused) c.guide.focus else c.guide.header, RectangleShape)
            .padding(2.dp)) {
            Box(Modifier.fillMaxSize().clip(RectangleShape).background(Color.Black.copy(alpha = 0.4f))
                .onGloballyPositioned { pb.previewBounds = it.boundsInRoot() }, contentAlignment = Alignment.Center) {
                if (!previewing) {
                    if (ch != null && video && pb.session == null && !pb.previewSuppressed) MiniPlayer(ch, cacheMs)
                    if (ch != null && video && !pb.previewSuppressed) Box(Modifier.align(Alignment.TopStart).padding(8.dp)) { LivePill() }
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (previewing) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("▶ Now playing: ${playingName ?: pb.title}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                        color = c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    PillButton(if (next == null) "Close Player" else "Cancel next", { if (next == null) pb.requestClose() else next.cancel() },
                        controls.focusRequester(closeRequester).onPreviewKeyEvent { e ->
                        val k = e.nativeKeyEvent
                        if (k.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                        when (k.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> { runCatching { pb.previewFocus.requestFocus() }; true }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> true
                            else -> false
                        }
                    })
                }
                if (next != null) Text("Up next: ${next.label} · ${next.seconds}s", style = MaterialTheme.typography.labelMedium, color = c.accent,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                else pb.dockedMessage?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = c.accent, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            if (ch == null) {
                Text("Browse the guide", style = MaterialTheme.typography.titleLarge)
                Text("OK to watch · hold OK for recording and favorites", style = MaterialTheme.typography.bodySmall, color = c.guide.muted)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull(ch.number?.toString(), ch.name).joinToString(" · "), modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (p != null && (ch.key + "@" + p.start.epochSecond) in recorded) { Spacer(Modifier.width(10.dp)); Text("● REC", style = MaterialTheme.typography.labelMedium, color = c.record) }
                }
                if (p != null) {
                    Text(p.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${timeFmt.format(p.start)} – ${timeFmt.format(p.end)}" + (p.episodeLabel?.let { "  ·  $it" } ?: "") + (p.subtitle?.let { "  ·  $it" } ?: ""), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (!p.start.isAfter(now) && p.end.isAfter(now)) { Spacer(Modifier.width(10.dp)); ProgressBar(p.progress(now).toFloat(), Modifier.width(120.dp), c.accent) }
                    }
                    p.desc?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                }
            }
            Spacer(Modifier.weight(1f))
            if (busy || statusText != null) Text(statusText ?: "Updating guide…", style = MaterialTheme.typography.labelSmall, color = if (busy) c.dim else c.record, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
}

/** Opt-in muted hover preview. Never replaces or competes with the active primary player. */
@Composable
private fun MiniPlayer(ch: LiveChannel, cacheMs: Int) {
    val ctx = LocalContext.current
    val vlc = remember { runCatching { LibVLC(ctx, arrayListOf("--no-audio", "--http-reconnect")) }.getOrNull() }
    val mp = remember(vlc) { vlc?.let { runCatching { MediaPlayer(it) }.getOrNull() } }
    val watchdog = remember { LivePreviewWatchdog() }
    var failed by remember { mutableStateOf(mp == null) }
    DisposableEffect(mp) {
        mp?.setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Playing -> watchdog.playing(SystemClock.elapsedRealtime())
                MediaPlayer.Event.Buffering -> watchdog.buffering(event.buffering, SystemClock.elapsedRealtime())
                MediaPlayer.Event.TimeChanged -> watchdog.timeChanged(event.timeChanged, SystemClock.elapsedRealtime())
                MediaPlayer.Event.EncounteredError, MediaPlayer.Event.EndReached -> failed = true
            }
        }
        onDispose {
            if (mp != null) {
                runCatching { mp.setEventListener(null); mp.stop(); mp.detachViews() }
                runCatching { mp.release() }
            }
            runCatching { vlc?.release() }
        }
    }
    LaunchedEffect(ch.key, ch.streamURL, ch.userAgent, ch.referrer, cacheMs) {
        if (mp == null || vlc == null) return@LaunchedEffect
        runCatching { mp.stop() }
        delay(1500)
        for (url in livePreviewUrls(ch.streamURL)) {
            failed = false
            watchdog.start(SystemClock.elapsedRealtime())
            val opened = runCatching {
                val media = livePreviewMedia(vlc, ch, url, cacheMs)
                try { mp.media = media; mp.play() } finally { media.release() }
            }.isSuccess
            if (!opened) failed = true
            while (isActive && !failed) {
                delay(500L)
                val now = SystemClock.elapsedRealtime()
                livePreviewOutputCount(mp)?.let { watchdog.outputChanged(it, now) }
                if (watchdog.expired(now)) failed = true
            }
            if (!isActive) break
            runCatching { mp.stop() }
        }
    }
    if (mp != null) AndroidView(factory = { VLCVideoLayout(it).also { l -> mp.attachViews(l, null, false, true) } }, modifier = Modifier.fillMaxSize())
    if (failed) Text("Preview unavailable · OK to watch", style = MaterialTheme.typography.labelSmall, color = Color.White)
}

/** Pick which XMLTV channel feeds this channel's guide row (iOS ChannelGuideMappingView). */
@Composable
private fun GuideMatchDialog(ch: LiveChannel, current: String?, onDismiss: () -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    var query by remember { mutableStateOf(ch.name) }
    val choices by produceState(emptyList<com.aaron.nasmoviestv.repo.LiveTvRepository.EpgChoice>(), query) { delay(250); value = app.liveTv.epgChoices(query) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    AppDialog(onDismiss, "Match guide for ${ch.name}", width = 760.dp) {
        Text(if (current == null) "Now: automatic" else if (current.isEmpty()) "Now: no guide" else "Now: $current", style = MaterialTheme.typography.bodyMedium, color = c.muted)
        TvTextField(query, { query = it }, "Search guide channels", Modifier.fillMaxWidth(), focusRequester = first, autoFocus = true)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Automatic", { app.liveTv.setGuideOverride(ch.key, null); toast(ctx, "Guide match: automatic"); onDismiss() })
            PillButton("No guide", { app.liveTv.setGuideOverride(ch.key, ""); onDismiss() })
        }
        LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(choices, key = { it.id }) { e ->
                TvCard({ app.liveTv.setGuideOverride(ch.key, e.id); toast(ctx, "${ch.name} → ${e.name}"); onDismiss() }, Modifier.fillMaxWidth(), focusedScale = 1.02f) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(e.name, style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 1)
                        Text(e.id, style = MaterialTheme.typography.labelMedium, color = c.muted, maxLines = 1)
                    }
                }
            }
            if (choices.isEmpty()) item { Text("No guide channels match. Refresh the guide or try fewer words.", color = c.muted) }
        }
    }
}
