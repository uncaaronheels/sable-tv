package com.aaron.nasmoviestv.ui


import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.aaron.nasmoviestv.R
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SportsFootball
import androidx.compose.material.icons.filled.Star
import com.aaron.nasmoviestv.ui.catalog.CatalogTab
import com.aaron.nasmoviestv.ui.catalog.FavoritesTab
import com.aaron.nasmoviestv.ui.catalog.HomeTab
import com.aaron.nasmoviestv.ui.catalog.TitleScreen
import com.aaron.nasmoviestv.ui.player.LocalPlayback
import com.aaron.nasmoviestv.ui.player.PlaybackController
import com.aaron.nasmoviestv.ui.player.PlayerMode
import com.aaron.nasmoviestv.ui.settings.SourceSettingsScreen
import com.aaron.nasmoviestv.ui.sports.SportsScreen
import com.aaron.nasmoviestv.ui.sports.SportsSettingsScreen
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.NASMoviesApp
import com.aaron.nasmoviestv.core.recording.JobStatus
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.library.MovieDetailScreen
import com.aaron.nasmoviestv.ui.library.MoviesScreen
import com.aaron.nasmoviestv.ui.library.ShowDetailScreen
import com.aaron.nasmoviestv.ui.library.ShowsScreen
import com.aaron.nasmoviestv.ui.livetv.GuideScreen
import com.aaron.nasmoviestv.ui.player.PlayerScreen
import com.aaron.nasmoviestv.ui.realdebrid.DownloadsScreen
import com.aaron.nasmoviestv.ui.realdebrid.RealDebridScreen
import com.aaron.nasmoviestv.ui.realdebrid.RealDebridSignInScreen
import com.aaron.nasmoviestv.ui.realdebrid.TorrentFilesScreen
import com.aaron.nasmoviestv.ui.recordings.RecordingsScreen
import com.aaron.nasmoviestv.ui.search.SearchScreen
import com.aaron.nasmoviestv.ui.settings.EditPlaylistScreen
import com.aaron.nasmoviestv.ui.settings.EditSourceScreen
import com.aaron.nasmoviestv.ui.settings.GuideSourcesScreen
import com.aaron.nasmoviestv.ui.settings.GuideCategoriesScreen
import com.aaron.nasmoviestv.ui.settings.PlaybackSettingsScreen
import com.aaron.nasmoviestv.ui.settings.RecorderApiScreen
import com.aaron.nasmoviestv.ui.settings.RecordingSettingsScreen
import com.aaron.nasmoviestv.ui.settings.SettingsScreen
import com.aaron.nasmoviestv.ui.settings.ThemeSettingsScreen
import com.aaron.nasmoviestv.ui.settings.TmdbSettingsScreen
import com.aaron.nasmoviestv.ui.theme.Backdrop
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

val LocalApp = staticCompositionLocalOf<NASMoviesApp> { error("No app") }

fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, if (msg.length > 60) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

@Composable
fun AppRoot(app: NASMoviesApp) {
    val nav = remember { Navigator() }
    val pb = remember { PlaybackController() }
    val holder = rememberSaveableStateHolder()
    nav.playback = pb
    pb.showGuide = { nav.goTab(Tab.GUIDE) }
    // Player closed or shrank out of full screen → give focus back to the screen underneath.
    val fullNow = pb.session != null && pb.effectiveMode == PlayerMode.FULL
    var wasFull by remember { mutableStateOf(false) }
    LaunchedEffect(fullNow) {
        val returningRoute = nav.stack.last()
        val returningSession = pb.session
        val returningToLiveGuide = pb.isLive && pb.mode == PlayerMode.PREVIEW && nav.tab == Tab.GUIDE
        // Guide owns live return focus so it can select the current channel.
        if (wasFull && !fullNow && !returningToLiveGuide) {
            if (pb.docked) {
                delay(140)
                // Opening a different page during the transition must not steal its focus.
                if (nav.stack.last() == returningRoute && pb.session == returningSession && pb.docked) {
                    val docked = runCatching { pb.dockFocus.requestFocus() }.getOrDefault(false)
                    if (!docked) nav.refocusTick++
                }
            } else nav.refocusTick++
        }
        wasFull = fullNow
    }
    CompositionLocalProvider(LocalNav provides nav, LocalApp provides app, LocalPlayback provides pb) {
        Backdrop {
            BackHandler(enabled = nav.stack.size > 1) { nav.pop() }
            val route = nav.stack.last()
            val detailEntry = remember(route) { FocusRequester() }
            val hasDetailDock = pb.docked && route != Route.Home
            // Keep navigation/focus state mounted, but skip rendering the covered browse UI during full playback.
            Column(Modifier.fillMaxSize().drawWithContent { if (!fullNow) drawContent() }) {
                if (hasDetailDock) {
                    DockedNowPlaying(pb, Modifier.padding(start = 36.dp, end = 36.dp, top = 12.dp, bottom = 6.dp).fillMaxWidth(),
                        compact = true, contentFocus = detailEntry)
                }
                val page = if (hasDetailDock) Modifier.focusRequester(detailEntry).focusGroup() else Modifier
                Box(Modifier.weight(1f).fillMaxWidth().then(page)) {
                    holder.SaveableStateProvider(route.toString().take(200) + nav.stack.size) {
                        when (route) {
                            Route.Home -> HomeScreen()
                            is Route.MovieDetail -> MovieDetailScreen(route.item)
                            is Route.ShowDetail -> ShowDetailScreen(route.showId)
                            is Route.Title -> TitleScreen(route.ref, route.vodKey)
                            Route.RealDebridFiles -> RealDebridScreen()
                            Route.NasMovies -> MoviesScreen()
                            Route.NasShows -> ShowsScreen()
                            Route.Search -> SearchScreen()
                            is Route.SettingsSection -> com.aaron.nasmoviestv.ui.settings.SettingsSectionScreen(route.section)
                            Route.SourceSettings -> SourceSettingsScreen()
                            is Route.SportsLeaguePage -> SportsScreen(selectedLeague = route.league)
                            Route.SportsSettings -> SportsSettingsScreen()
                            is Route.TorrentFiles -> TorrentFilesScreen(route.id, route.name)
                            is Route.EditSource -> EditSourceScreen(route.id)
                            is Route.EditPlaylist -> EditPlaylistScreen(route.id)
                            Route.GuideSources -> GuideSourcesScreen()
                            Route.GuideCategories -> GuideCategoriesScreen()
                            Route.RecordingSettings -> RecordingSettingsScreen()
                            Route.ThemeSettings -> ThemeSettingsScreen()
                            Route.PlaybackSettings -> PlaybackSettingsScreen()
                            Route.TmdbSettings -> TmdbSettingsScreen()
                            Route.RecorderApiSettings -> RecorderApiScreen()
                            Route.RealDebridSignIn -> RealDebridSignInScreen()
                            Route.Downloads -> DownloadsScreen()
                        }
                    }
                }
            }
            // One shared player, drawn full screen, in the Guide preview, or in the docked tile.
            pb.session?.let { sess -> PlayerScreen(sess.request, pb) }
        }
    }
}

private val tabIcons = mapOf(
    Tab.SEARCH to Icons.Filled.Search, Tab.HOME to Icons.Filled.Home, Tab.GUIDE to Icons.Filled.LiveTv, Tab.FAVORITES to Icons.Filled.Star, Tab.MOVIES to Icons.Filled.Movie,
    Tab.TV to Icons.Filled.Tv, Tab.SPORTS to Icons.Filled.SportsFootball, Tab.RECORDINGS to Icons.Filled.FiberManualRecord, Tab.SETTINGS to Icons.Filled.Settings,
)

/** The main menu is entered only with Back. Arrows browse one focus group at a time. */
@Composable
fun HomeScreen() {
    val nav = LocalNav.current
    val pb = LocalPlayback.current
    val c = LocalAppColors.current
    val settings by LocalApp.current.settings.state.collectAsState()
    val tab = nav.tab
    val railTabs = remember { listOf(Tab.SPORTS, Tab.GUIDE, Tab.RECORDINGS, Tab.SETTINGS) }
    val requesters = remember { Tab.entries.associateWith { FocusRequester() } }
    val contentEntry = remember { FocusRequester() }
    val sectionEntry = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var guideEntryRequest by remember { mutableStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var restoreSameSection by remember { mutableStateOf(false) }
    // The Sports overview restores the previously selected league chip itself when a league page closes.
    var restoringSportsPage by remember { mutableStateOf(nav.restoreFocus && nav.tab == Tab.SPORTS) }

    fun openMenu() {
        if (menuOpen) return
        runCatching { sectionEntry.saveFocusedChild() }
        menuOpen = true
    }
    fun enterSection(target: Tab) {
        restoreSameSection = target == nav.tab
        nav.goTab(target)
        menuOpen = false
        if (target == Tab.GUIDE) guideEntryRequest++
    }

    nav.focusRail = { openMenu() }
    val fullPlayback = pb.session != null && pb.effectiveMode == PlayerMode.FULL
    BackHandler(enabled = !fullPlayback && !menuOpen && tab != Tab.GUIDE) { openMenu() }

    LaunchedEffect(menuOpen, tab) {
        if (fullPlayback) return@LaunchedEffect
        if (menuOpen) {
            val target = requesters.getValue(tab)
            val index = railTabs.indexOf(tab) + 1 // logo occupies row zero
            repeat(5) { attempt ->
                withFrameNanos { }
                if (runCatching { target.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                if (attempt == 0 && index > 0) listState.scrollToItem(index)
            }
        } else if (tab != Tab.GUIDE) {
            if (restoringSportsPage && tab == Tab.SPORTS) {
                restoringSportsPage = false
                return@LaunchedEffect
            }
            val restore = restoreSameSection
            restoreSameSection = false
            repeat(5) {
                withFrameNanos { }
                if (restore && runCatching { sectionEntry.restoreFocusedChild() }.getOrDefault(false)) return@LaunchedEffect
                if (runCatching { contentEntry.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                if (runCatching { sectionEntry.requestFocus(FocusDirection.Enter) }.getOrDefault(false)) return@LaunchedEffect
            }
        }
    }

    CompositionLocalProvider(LocalTabEntry provides contentEntry) {
        Row(Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = menuOpen,
                enter = expandHorizontally(expandFrom = Alignment.Start),
                exit = shrinkHorizontally(shrinkTowards = Alignment.Start),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxHeight().width(218.dp)
                        .background(Brush.horizontalGradient(listOf(c.bgBottom, c.bgBottom.copy(alpha = 0.92f))))
                        .padding(vertical = 18.dp, horizontal = 12.dp)
                        .focusProperties {
                            onExit = {
                                if (requestedFocusDirection != FocusDirection.Enter &&
                                    requestedFocusDirection != FocusDirection.Exit) cancelFocusChange()
                            }
                        }.focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item {
                        Image(painterResource(R.drawable.sable_logo), "Sable Sports",
                            Modifier.fillMaxWidth().height(64.dp).padding(bottom = 8.dp))
                    }
                    itemsIndexed(railTabs, key = { _, t -> t.name }) { index, t ->
                        val selected = t == tab
                        Surface(
                            onClick = { enterSection(t) },
                            modifier = Modifier.fillMaxWidth().focusRequester(requesters.getValue(t)).focusProperties {
                                canFocus = menuOpen
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                                if (index == 0) up = FocusRequester.Cancel
                                if (index == railTabs.lastIndex) down = FocusRequester.Cancel
                            },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = if (selected) c.card else Color.Transparent,
                                focusedContainerColor = c.focus, contentColor = if (selected) Color.White else c.muted,
                                focusedContentColor = c.onFocus,
                            ),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                        ) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (t == Tab.RECORDINGS) RecordingsRailIcon()
                                else Icon(tabIcons.getValue(t), t.label, Modifier.size(21.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(t.label, style = MaterialTheme.typography.titleSmall)
                            }
                        }
                    }
                }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    .focusRequester(sectionEntry)
                    .focusProperties {
                        onEnter = { if (menuOpen) cancelFocusChange() }
                        onExit = {
                            if (requestedFocusDirection != FocusDirection.Enter &&
                                requestedFocusDirection != FocusDirection.Exit) cancelFocusChange()
                        }
                    }.focusGroup(),
            ) {
                if (pb.docked && (tab != Tab.GUIDE || settings.playlists.isEmpty())) {
                    DockedNowPlaying(pb, Modifier.padding(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 4.dp).fillMaxWidth())
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                        Tab.HOME -> HomeTab()
                        Tab.SEARCH -> SearchScreen()
                        Tab.GUIDE -> GuideScreen(railFocused = menuOpen, entryRequest = guideEntryRequest)
                        Tab.FAVORITES -> FavoritesTab()
                        Tab.MOVIES -> CatalogTab("movie", active = !menuOpen && !fullPlayback)
                        Tab.TV -> CatalogTab("series", active = !menuOpen && !fullPlayback)
                        Tab.SPORTS -> SportsScreen()
                        Tab.RECORDINGS -> RecordingsScreen()
                        Tab.SETTINGS -> SettingsScreen()
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        if (nav.firstHome) {
            nav.firstHome = false
            if (nav.tab == Tab.GUIDE) guideEntryRequest++
        }
    }
}

@Composable
private fun RecordingsRailIcon() {
    val recorder = LocalApp.current.recorder
    val recordingFlow = remember(recorder) {
        recorder.state.map { state -> state.jobs.any { it.status == JobStatus.RECORDING } }.distinctUntilChanged()
    }
    val recording by recordingFlow.collectAsState(initial = false)
    Icon(tabIcons.getValue(Tab.RECORDINGS), if (recording) "Recording in progress" else Tab.RECORDINGS.label, Modifier.size(21.dp),
        tint = LocalAppColors.current.record)
}

/** Focusable "now playing" tile at the top of the content area. The video is drawn into this tile by PlayerScreen. */
@Composable
fun DockedNowPlaying(pb: PlaybackController, modifier: Modifier = Modifier, compact: Boolean = false, contentFocus: FocusRequester? = null) {
    val c = LocalAppColors.current
    DisposableEffect(Unit) { onDispose { pb.dockBounds = null } }
    val next = pb.dockedNextEpisode
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            onClick = { pb.mode = PlayerMode.FULL },
            modifier = Modifier.weight(1f).focusRequester(pb.dockFocus).focusProperties {
                contentFocus?.let { down = it }
            },
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.White.copy(alpha = 0.08f),
                focusedContainerColor = c.accent.copy(alpha = 0.28f),
                contentColor = Color.White,
                focusedContentColor = Color.White,
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        ) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.width(if (compact) 126.dp else 240.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color.Black)
                        .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                        .onGloballyPositioned { pb.dockBounds = it.boundsInRoot() },
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text("Now playing", style = MaterialTheme.typography.labelMedium, color = c.muted)
                    Text(pb.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (next != null) {
                        Text("Up next: ${next.label} · ${next.seconds}s", style = MaterialTheme.typography.labelMedium,
                            color = c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else pb.dockedMessage?.let { message ->
                        Text(message, style = MaterialTheme.typography.labelMedium, color = c.accent, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text("OK: full screen", style = MaterialTheme.typography.labelSmall, color = c.dim)
                }
            }
        }
        PillButton(if (next == null) "Close player" else "Cancel next", { if (next == null) pb.requestClose() else next.cancel() })
    }
}
