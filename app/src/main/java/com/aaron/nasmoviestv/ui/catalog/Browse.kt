package com.aaron.nasmoviestv.ui.catalog

import com.aaron.nasmoviestv.ui.leaveToRail
import com.aaron.nasmoviestv.ui.tabEntry
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import com.aaron.nasmoviestv.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Sort
import androidx.compose.foundation.layout.wrapContentWidth
import com.aaron.nasmoviestv.data.CatalogBrowsePrefs
import com.aaron.nasmoviestv.data.CatalogSort
import com.aaron.nasmoviestv.data.CatalogSource
import com.aaron.nasmoviestv.repo.TitleRef
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.aaron.nasmoviestv.ui.LocalTabEntry
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.stremio.StremioMeta
import com.aaron.nasmoviestv.core.tmdb.TmdbMeta
import com.aaron.nasmoviestv.repo.ContinueRef
import com.aaron.nasmoviestv.repo.LibraryRepository
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.PlayRequest
import com.aaron.nasmoviestv.ui.Route
import com.aaron.nasmoviestv.ui.components.ChannelLogo
import com.aaron.nasmoviestv.ui.components.EmptyState
import com.aaron.nasmoviestv.ui.components.FocusMemory
import com.aaron.nasmoviestv.ui.components.MenuOption
import com.aaron.nasmoviestv.ui.components.OptionsDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.Poster
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.rememberFocusMemory
import com.aaron.nasmoviestv.ui.library.ScreenHeader
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.toast
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant

// ---- Shared pieces ------------------------------------------------------------------------------------------

@Composable
fun RowTitle(text: String, count: Int? = null) {
    Row(Modifier.padding(start = 48.dp, top = 18.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleLarge)
        if (count != null) Text("  $count", style = MaterialTheme.typography.labelLarge, color = LocalAppColors.current.dim)
    }
}

@Composable
fun <T> CardRow(title: String, items: List<T>, key: (T) -> String, count: Int? = null, card: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    Column {
        RowTitle(title, count)
        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            items(items.distinctBy(key), key = key) { card(it) }
        }
    }
}

@Composable
fun PosterCard(title: String, image: String?, sub: String?, mod: Modifier, width: Dp = 96.dp, progress: Float? = null, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Column(Modifier.width(width)) {
        TvCard(onClick, mod.fillMaxWidth().aspectRatio(2f / 3f), onLongClick = onLongClick) { Poster(title, image, Modifier.fillMaxSize(), progress = progress) }
        Spacer(Modifier.height(6.dp))
        Text(title, style = MaterialTheme.typography.labelMedium)
        if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = LocalAppColors.current.muted)
    }
}

/** Catalog card: OK opens the title page; hold OK (or ☰) to add/remove it from Favorites. */
@Composable
fun MetaCard(m: StremioMeta, fm: FocusMemory, prefix: String, entry: Modifier = Modifier) {
    val nav = LocalNav.current
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ref = TitleRef.of(m)
    var menu by remember { mutableStateOf(false) }
    PosterCard(m.name, m.poster, listOfNotNull(m.year?.toString(), m.imdbRating?.let { "★ %.1f".format(it) }).joinToString(" · ").ifEmpty { null },
        fm.item(prefix + m.id).then(entry), onLongClick = { menu = true }) { nav.push(Route.Title(ref)) }
    if (menu) {
        val fav = app.catalog.isFavorite(ref)
        OptionsDialog(m.name, null, listOf(
            MenuOption("Open", Icons.Filled.Info) { menu = false; nav.push(Route.Title(ref)) },
            MenuOption(if (fav) "Remove from Favorites" else "Add to Favorites", if (fav) Icons.Filled.StarBorder else Icons.Filled.Star) { menu = false; app.catalog.toggleFavorite(ref); toast(ctx, if (fav) "Removed from Favorites" else "Added to Favorites") },
        )) {
            val route = nav.current
            menu = false
            scope.launch {
                repeat(3) {
                    withFrameNanos { }
                    if (nav.current != route || menu) return@launch
                    if (runCatching { fm.requester.requestFocus() }.getOrDefault(false)) return@launch
                }
            }
        }
    }
}

@Composable
fun NasMovieCard(item: LibraryItem, fm: FocusMemory, progress: Float? = null, entry: Modifier = Modifier) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val revision by app.library.metaRevision.collectAsState()
    val enabled by app.settings.state.map { it.tmdbEnabled }.distinctUntilChanged()
        .let { state -> remember(app) { state } }.collectAsState(initial = app.settings.value.tmdbEnabled)
    val meta by produceState<TmdbMeta?>(null, item.id, item.modified, revision, enabled) {
        value = app.library.movieArtwork(item)
    }
    PosterCard(item.title, meta?.posterUrl, item.year?.toString() ?: "NAS", fm.item("nas" + item.id).then(entry), progress = progress) { nav.push(Route.MovieDetail(item)) }
}

// ---- Movies / TV Shows tabs --------------------------------------------------------------------------------

private data class DiscoverWindow(
    val prefs: CatalogBrowsePrefs, val results: List<StremioMeta> = emptyList(),
    val provider: String? = null, val page: Int = 0, val hasMore: Boolean = true,
    val loading: Boolean = true, val error: String? = null,
)

@Composable
fun CatalogTab(type: String, active: Boolean = true) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val series = type == "series"
    val fm = rememberFocusMemory("catalog-$type")
    val settings by app.settings.state.collectAsState()
    val movies by app.library.movies.collectAsState()
    val shows by app.library.shows.collectAsState()
    val resume by app.library.resume.collectAsState()
    val prefs = if (series) settings.showBrowse else settings.movieBrowse
    fun savePrefs(p: CatalogBrowsePrefs) = app.settings.update { s -> if (series) s.copy(showBrowse = p) else s.copy(movieBrowse = p) }
    val rows by produceState<List<com.aaron.nasmoviestv.repo.CatalogRow>?>(null, type, settings.metadataAddonUrl) {
        value = null
        value = try { app.catalog.rows(type) } catch (_: Exception) { ensureActive(); emptyList() }
    }
    val loadedVod by produceState<Pair<List<Any>, Boolean>>((emptyList<Any>() to false), type, settings.playlists) {
        val saved = try { if (series) app.catalog.vodSeries(cachedOnly = true) else app.catalog.vodMovies(cachedOnly = true) }
        catch (_: Exception) { ensureActive(); emptyList() }
        value = saved to false
        val latest = try { if (series) app.catalog.vodSeries() else app.catalog.vodMovies() }
        catch (_: Exception) { ensureActive(); emptyList() }
        value = latest.ifEmpty { saved } to true
    }
    val vod = loadedVod.first
    val (launcher, launch) = rememberStreamLauncher()
    var showSort by remember { mutableStateOf(false) }
    var showFilter by remember { mutableStateOf(false) }
    val resumeMap = remember(resume) { resume.associateBy { it.id } }
    val gridMode = prefs.sort != CatalogSort.FEATURED || prefs.hasFilters
    val localIndex by produceState<List<BrowseEntry>?>(null, gridMode, rows, movies, shows, vod, series) {
        if (!gridMode) { value = null; return@produceState }
        value = withContext(Dispatchers.Default) {
            val out = LinkedHashMap<String, BrowseEntry>()
            fun add(e: BrowseEntry) {
                if (out.size % 256 == 0) ensureActive()
                out.putIfAbsent(e.key, e)
            }
            if (!series) movies.forEach { add(BrowseEntry("nas:" + it.id, it.title, null, it.year, null, emptyList(), it.modified, CatalogSource.NAS, it.id, nasMovie = it)) }
            else shows.forEach { add(BrowseEntry("show:" + it.id, it.name, null, null, null, emptyList(), it.latestModified, CatalogSource.NAS, it.id, nasShow = it)) }
            rows.orEmpty().forEach { row -> row.items.forEach { m ->
                add(BrowseEntry("online:${m.type}:${m.id}", m.name, m.poster, m.year, m.imdbRating, m.genres, 0L, CatalogSource.ONLINE, "title:" + m.id, meta = m))
            } }
            vod.forEach { v -> when (v) {
                is com.aaron.nasmoviestv.core.livetv.VodMovie -> {
                    val info = v.cleaned
                    add(BrowseEntry("vm:${v.playlistId}:${v.streamId}", info.title, v.icon, info.year, v.rating, emptyList(), v.added ?: 0L, CatalogSource.XTREAM, "vod:" + v.streamId, vodMovie = v))
                }
                is com.aaron.nasmoviestv.core.livetv.VodSeries -> {
                    val info = v.cleaned
                    add(BrowseEntry("vs:${v.playlistId}:${v.seriesId}", info.title, v.cover, info.year, v.rating, emptyList(), 0L, CatalogSource.XTREAM, "vods:" + v.seriesId, vodSeries = v))
                }
            } }
            out.values.toList()
        }
    }
    val onlineDiscovery = gridMode && (prefs.sources.isEmpty() || CatalogSource.ONLINE in prefs.sources || prefs.christmas || prefs.studios.isNotEmpty())
    val pageRequests = remember(type, prefs, settings.metadataAddonUrl, settings.tmdbEnabled) { MutableStateFlow(0) }
    val discovered by produceState(DiscoverWindow(prefs), onlineDiscovery, pageRequests) {
        val initial = DiscoverWindow(prefs, loading = onlineDiscovery, hasMore = onlineDiscovery)
        value = initial
        if (!onlineDiscovery) return@produceState
        var snapshot = initial
        pageRequests.collect {
            if (!snapshot.hasMore) return@collect
            value = snapshot.copy(loading = true, error = null)
            try {
                val next = snapshot.page + 1
                val result = app.catalog.discover(type, next, prefs)
                val merged = withContext(Dispatchers.Default) { (snapshot.results + result.titles).distinctBy { it.id } }
                snapshot = DiscoverWindow(prefs, merged, result.provider, next,
                    result.hasMore && (result.provider == "TMDB" || next == 1 || merged.size > snapshot.results.size), loading = false)
                value = snapshot
            } catch (e: Exception) {
                ensureActive()
                snapshot = snapshot.copy(loading = false, error = e.message ?: "Could not load the catalog.")
                value = snapshot
            }
        }
    }
    val freshDiscovery = discovered.takeIf { onlineDiscovery && it.prefs == prefs }
    val index by produceState<List<BrowseEntry>?>(null, localIndex, freshDiscovery?.results, prefs.studios, prefs.christmas) {
        val local = localIndex
        if (local == null) { value = null; return@produceState }
        val remote = freshDiscovery?.results.orEmpty()
        value = withContext(Dispatchers.Default) {
            val enhanced = remote.map { m ->
                BrowseEntry("online:${m.type}:${m.id}", m.name, m.poster, m.year, m.imdbRating, m.genres,
                    (m.year ?: 0).toLong(), CatalogSource.ONLINE, "title:" + m.id, meta = m,
                    studioTags = prefs.studios, christmas = prefs.christmas)
            }
            val seen = enhanced.mapTo(HashSet()) { it.key }
            val tagged = prefs.christmas || prefs.studios.isNotEmpty()
            val verifiedByName = if (tagged) enhanced.groupBy { com.aaron.nasmoviestv.core.TextNorm.normalize(it.title) } else emptyMap()
            enhanced + local.asSequence().filter { seen.add(it.key) }.map { entry ->
                if (!tagged) entry else {
                    val verified = verifiedByName[com.aaron.nasmoviestv.core.TextNorm.normalize(entry.title)].orEmpty()
                        .firstOrNull { it.year != null && entry.year == it.year }
                    if (verified != null) entry.copy(studioTags = verified.studioTags, christmas = verified.christmas,
                        genres = entry.genres.ifEmpty { verified.genres }) else entry
                }
            }.toList()
        }
    }
    val relevantResume = if (prefs.watch != com.aaron.nasmoviestv.data.WatchFilter.ALL) resumeMap else emptyMap()
    val sorted by produceState<Pair<CatalogBrowsePrefs, List<BrowseEntry>>?>(null, index, prefs, relevantResume, gridMode) {
        val snapshot = index
        if (!gridMode || snapshot == null) { value = null; return@produceState }
        value = try {
            prefs to withContext(Dispatchers.Default) {
                val work = coroutineContext
                CatalogBrowse.filterAndSort(snapshot, prefs, relevantResume, movies = !series) { work.ensureActive() }
            }
        } catch (_: Exception) { ensureActive(); null }
    }
    val currentResult = sorted?.takeIf { it.first == prefs }?.second
    val grid = currentResult.orEmpty()
    val loadingGrid = currentResult == null || rows == null || !loadedVod.second || freshDiscovery?.loading == true
    val catalogList = rememberLazyListState()
    LaunchedEffect(prefs) { catalogList.requestScrollToItem(0) }
    val rowsInGrid = (grid.size + 6) / 7
    LaunchedEffect(freshDiscovery?.page, freshDiscovery?.loading, freshDiscovery?.hasMore, freshDiscovery?.error, rowsInGrid) {
        val discovery = freshDiscovery ?: return@LaunchedEffect
        if (discovery.loading || !discovery.hasMore || discovery.error != null) return@LaunchedEffect
        // Probe a couple of extra pages for sparse date/genre intersections; then let the user decide.
        if (rowsInGrid == 0) {
            if (discovery.page < 3) pageRequests.value++
            return@LaunchedEffect
        }
        snapshotFlow {
            val visible = catalogList.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            visible > 0 && visible >= rowsInGrid - 2
        }.distinctUntilChanged().collect { nearEnd ->
            if (nearEnd) pageRequests.value++
        }
    }
    val vodFeatured by produceState<List<Any>>(emptyList(), vod, series) {
        value = withContext(Dispatchers.Default) {
            if (series) vod.take(40) else vod.filterIsInstance<com.aaron.nasmoviestv.core.livetv.VodMovie>()
                .sortedByDescending { it.added ?: 0 }.distinctBy { v ->
                    MovieCards.key(v.cleaned.title, v.cleaned.year, v.icon, v.name) ?: "${v.playlistId}:${v.streamId}"
                }.take(40)
        }
    }
    val nasMovieRow = remember(movies) { movies.sortedByDescending { it.modified }.take(30) }
    val nasShowRow = remember(shows) { shows.sortedByDescending { it.latestModified }.take(30) }
    fun vodCardKey(v: Any): String = when (v) {
        is com.aaron.nasmoviestv.core.livetv.VodMovie -> "vm:${v.playlistId}:${v.streamId}"
        is com.aaron.nasmoviestv.core.livetv.VodSeries -> "vs:${v.playlistId}:${v.seriesId}"
        else -> error("Unexpected catalog item")
    }
    val firstId = if (gridMode) grid.firstOrNull()?.key else
        (if (series) nasShowRow.firstOrNull()?.let { "local-show:${it.id}" }
        else nasMovieRow.firstOrNull()?.let { "local-movie:${it.id}" })
        ?: rows?.firstOrNull { it.items.isNotEmpty() }?.let { "online:${it.title}:${it.items.first().id}" }
        ?: vodFeatured.firstOrNull()?.let(::vodCardKey)
    val firstFocus = LocalTabEntry.current ?: remember { FocusRequester() }
    fun entry(id: String): Modifier = if (id != firstId) Modifier else Modifier
        .focusRequester(firstFocus)
        .onFocusChanged { if (it.isFocused) nav.catalogEntryPending = false }
    LaunchedEffect(active, firstId, nav.catalogEntryPending) {
        if (!active || firstId == null || !nav.catalogEntryPending) return@LaunchedEffect
        repeat(6) {
            withFrameNanos { }
            if (!nav.catalogEntryPending || runCatching { firstFocus.requestFocus() }.getOrDefault(false)) {
                nav.catalogEntryPending = false
                return@LaunchedEffect
            }
        }
    }
    val title = if (series) "TV Shows" else "Movies"

    fun open(e: BrowseEntry) {
        e.meta?.let { nav.push(Route.Title(TitleRef.of(it))); return }
        e.nasMovie?.let {
            if (e.multipleCopies) nav.push(Route.Title(TitleRef.local("movie", it.id, e.title, e.year).copy(poster = e.image)))
            else nav.push(Route.MovieDetail(it))
            return
        }
        e.nasShow?.let { nav.push(Route.ShowDetail(it.id)); return }
        e.vodMovie?.let { v ->
            scope.launch {
                val m = app.catalog.lookup("movie", v.cleaned.title, v.cleaned.year)
                openVodDetails(nav, m, v)
            }
            return
        }
        e.vodSeries?.let { v ->
            scope.launch {
                val m = app.catalog.lookup("series", v.cleaned.title, v.cleaned.year)
                if (m != null) nav.push(Route.Title(TitleRef.of(m))) else toast(ctx, "Couldn't match \"${v.name}\" in the catalog.")
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        if (event.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN && event.nativeKeyEvent.keyCode in setOf(
            android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN,
            android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
        )) nav.catalogEntryPending = false
        false
    }, state = catalogList, contentPadding = PaddingValues(bottom = 48.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 32.dp, bottom = 4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.headlineLarge, maxLines = 1, softWrap = false, modifier = Modifier.wrapContentWidth())
                    Spacer(Modifier.weight(1f))
                    PillButton("Search", { nav.push(Route.Search) }, fm.item("btn-search").then(if (firstId == null) Modifier.tabEntry() else Modifier), icon = Icons.Filled.Search)
                }
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PillButton(prefs.sort.label, { showSort = true }, fm.item("btn-sort").leaveToRail(), icon = Icons.Filled.Sort)
                    PillButton(if (prefs.hasFilters) "Filter · ${prefs.chips().size}" else "Filter", { showFilter = true }, fm.item("btn-filter").leaveToRail(), icon = Icons.Filled.FilterList)
                }
                ActiveFilterChips(prefs) { savePrefs(prefs.cleared()) }
            }
        }
        if (gridMode) {
            if (freshDiscovery?.provider == "Starter collections") item(key = "discovery-scope") {
                Row(Modifier.padding(horizontal = 48.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Starter collection · add a TMDB key for broader discovery", color = LocalAppColors.current.muted)
                    PillButton("Set up TMDB", { nav.push(Route.TmdbSettings) }, fm.item("setup-tmdb"))
                }
            }
            if (grid.isEmpty()) item(key = "catalog-state") {
                if (loadingGrid) EmptyState("Loading titles…", "Checking the catalog and your IPTV library.")
                else if (freshDiscovery?.error != null) EmptyState("Couldn’t load more titles", freshDiscovery.error)
                else if (freshDiscovery?.hasMore == true) EmptyState("No matches in the pages loaded", "Load more to keep searching, or loosen your filters.")
                else if (prefs.hasFilters) EmptyState("No matches", "Try clearing the filters to show more titles.")
                else EmptyState("No titles loaded", "Try Featured or check the catalog and IPTV connections in Settings.")
            } else {
                val cols = 7
                // Declare an indexed lazy interval rather than registering every row on the UI thread.
                items((grid.size + cols - 1) / cols, key = { "grid:" + grid[it * cols].key }, contentType = { "poster-row" }) { i ->
                    val start = i * cols
                    Row(Modifier.padding(horizontal = 48.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                        for (j in start until minOf(start + cols, grid.size)) {
                            val e = grid[j]
                            androidx.compose.runtime.key(e.key) {
                                val revision by app.library.metaRevision.collectAsState()
                                val item = e.nasMovie
                                val localMeta by produceState<TmdbMeta?>(null, item?.id, item?.modified, revision, settings.tmdbEnabled) {
                                    value = item?.let { app.library.movieArtwork(it) }
                                }
                                PosterCard(e.title, localMeta?.posterUrl ?: e.image, e.year?.toString() ?: e.source.label, fm.item(e.key).then(entry(e.key))) { open(e) }
                            }
                        }
                    }
                }
            }
            if (freshDiscovery?.hasMore == true) item(key = "discovery-more") {
                if (freshDiscovery.loading) Text("Loading more titles…", Modifier.padding(48.dp, 14.dp), color = LocalAppColors.current.muted)
                else Row(Modifier.padding(48.dp, 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PillButton(if (freshDiscovery.error != null) "Retry catalog" else "Load more", { pageRequests.value++ }, fm.item("more-results"))
                    if (freshDiscovery.error != null && grid.isNotEmpty()) Text(freshDiscovery.error, color = LocalAppColors.current.muted)
                }
            }
        } else {
            if (!series && movies.isNotEmpty()) item { CardRow("On your NAS", nasMovieRow, { it.id }, movies.size) { NasMovieCard(it, fm, entry = entry("local-movie:${it.id}")) } }
            if (series && shows.isNotEmpty()) item {
                CardRow("On your NAS", nasShowRow, { it.id }, shows.size) { sh ->
                    val meta by produceState<TmdbMeta?>(null, sh.id) { value = runCatching { app.library.showMeta(sh) }.getOrNull() }
                    PosterCard(sh.name, meta?.posterUrl, "${sh.episodeCount} episodes", fm.item("nas" + sh.id).then(entry("local-show:${sh.id}"))) { nav.push(Route.ShowDetail(sh.id)) }
                }
            }
            when (val r = rows) {
                null -> item { Text("Loading catalog…", Modifier.padding(48.dp), color = LocalAppColors.current.muted) }
                else -> {
                    if (r.isEmpty()) item { EmptyState("Catalog unavailable", "Couldn't reach the metadata source. Check the internet connection, or the link in Settings → Sources.") }
                    r.forEachIndexed { i, row -> item(key = "row-$i-" + row.title) { CardRow(row.title, row.items, { it.id }) { MetaCard(it, fm, row.title, entry("online:${row.title}:${it.id}")) } } }
                }
            }
            if (vodFeatured.isNotEmpty()) item {
                CardRow(if (series) "IPTV series" else "IPTV movies (newest)", vodFeatured, ::vodCardKey) { v ->
                    if (v is com.aaron.nasmoviestv.core.livetv.VodMovie) PosterCard(v.cleaned.title, v.icon, v.cleaned.year?.toString() ?: "IPTV", fm.item(vodCardKey(v)).then(entry(vodCardKey(v)))) {
                        scope.launch {
                            val m = app.catalog.lookup("movie", v.cleaned.title, v.cleaned.year)
                            openVodDetails(nav, m, v)
                        }
                    } else if (v is com.aaron.nasmoviestv.core.livetv.VodSeries) PosterCard(v.cleaned.title, v.cover, "IPTV", fm.item(vodCardKey(v)).then(entry(vodCardKey(v)))) {
                        scope.launch {
                            val m = app.catalog.lookup("series", v.cleaned.title, v.cleaned.year)
                            if (m != null) nav.push(Route.Title(TitleRef.of(m))) else toast(ctx, "Couldn't match \"${v.name}\" in the catalog.")
                        }
                    }
                }
            }
        }
    }
    if (showSort) CatalogSortDialog(prefs.sort, { savePrefs(prefs.copy(sort = it)) }) { showSort = false }
    if (showFilter) CatalogFilterDialog(prefs, { savePrefs(it) }) { showFilter = false }
    StreamLauncherHost(launcher)
}

private fun openVodDetails(nav: com.aaron.nasmoviestv.ui.Navigator, meta: StremioMeta?, movie: com.aaron.nasmoviestv.core.livetv.VodMovie) {
    val ref = meta?.let { TitleRef.of(it) } ?: TitleRef("movie", "sable-vod:${movie.playlistId}:${movie.streamId}", movie.cleaned.title, movie.icon, movie.cleaned.year)
    nav.push(Route.Title(ref, movie.playlistId to movie.streamId))
}

// ---- Home ----------------------------------------------------------------------------------------------------

data class ContinueItem(val id: String, val title: String, val image: String?, val progress: Float, val nas: LibraryItem?, val ref: ContinueRef?)

@Composable
fun HomeTab() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val c = LocalAppColors.current
    val fm = rememberFocusMemory("home")
    val settings by app.settings.state.collectAsState()
    val resume by app.library.resume.collectAsState()
    val items by app.library.items.collectAsState()
    val channels by app.liveTv.channels.collectAsState()
    val favKeys by app.liveTv.favorites.collectAsState()
    val popMovies by produceState<List<StremioMeta>>(emptyList(), settings.metadataAddonUrl) { value = runCatching { app.catalog.popular("movie") }.getOrDefault(emptyList()) }
    val popShows by produceState<List<StremioMeta>>(emptyList(), settings.metadataAddonUrl) { value = runCatching { app.catalog.popular("series") }.getOrDefault(emptyList()) }
    val byId = remember(items) { items.associateBy { it.id } }
    val cont = remember(resume, byId, settings.continueRefs) {
        resume.filter { LibraryRepository.shouldOffer(it) }.mapNotNull { r ->
            val p = if (r.duration > 0) (r.position / r.duration).toFloat() else 0f
            (settings.continueRefs[r.id] ?: com.aaron.nasmoviestv.repo.restoreContinueRef(r))?.let { ContinueItem(r.id, it.label, it.artwork ?: it.ref.poster, p, null, it) }
                ?: byId[r.id]?.let { ContinueItem(r.id, it.title, null, p, it, null) }
        }.distinctBy { item -> item.ref?.let { "${it.ref.key}:${it.season}:${it.episode}" } ?: item.id }
    }
    val favChannels = remember(channels, favKeys) { val m = channels.associateBy { it.key }; favKeys.mapNotNull { m[it] } }
    val teams by app.sports.teams.collectAsState()
    val guideStatus by app.liveTv.status.collectAsState()
    val sports = settings.sports
    LaunchedEffect(sports.favoriteTeams) {
        if (sports.favoriteTeams.isNotEmpty()) app.sports.load(com.aaron.nasmoviestv.core.sports.SportsLeague.OTHER)
    }
    val candidates by produceState<com.aaron.nasmoviestv.repo.SportsRepository.Candidates?>(null, channels, sports.categories, sports.hidden, sports.added, sports.favoriteTeams,
        settings.englishLiveCategoriesOnly, settings.shownEnglishCategoryIds, settings.hiddenGuideCategoryIds) {
        value = if (sports.favoriteTeams.isEmpty()) null else app.sports.candidates(app.sports.visibleChannels(channels, settings), sports)
    }
    val liveGames by produceState<List<Pair<com.aaron.nasmoviestv.repo.SportsRepository.Entry, com.aaron.nasmoviestv.core.sports.SportsGame>>>(
        emptyList(), candidates, sports.favoriteTeams, guideStatus.lastRefresh, teams,
    ) {
        val source = candidates
        if (source == null || sports.favoriteTeams.isEmpty()) { value = emptyList(); return@produceState }
        while (true) {
            try { value = app.sports.liveFavoriteGames(source, sports, Instant.now(), teams) }
            catch (_: Exception) { ensureActive(); value = emptyList() }
            delay(30_000)
        }
    }
    val (launcher, launch) = rememberStreamLauncher()
    val state = rememberLazyListState()
    val initialRow = when {
        cont.isNotEmpty() -> "continue"
        liveGames.isNotEmpty() -> "games"
        popMovies.isNotEmpty() -> "movies"
        popShows.isNotEmpty() -> "series"
        favChannels.isNotEmpty() -> "channels"
        else -> "empty"
    }
    fun entry(row: String, first: Boolean): Modifier {
        if (row != initialRow) return Modifier
        return (if (first) Modifier.tabEntry() else Modifier).onFocusChanged {
            if (it.isFocused && (state.firstVisibleItemIndex != 0 || state.firstVisibleItemScrollOffset > 0)) {
                state.requestScrollToItem(0)
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(top = 20.dp, bottom = 48.dp)) {
        if (cont.isNotEmpty()) item(key = "continue-watching") {
            CardRow("Continue Watching", cont, { it.id }) { ci ->
                val mod = entry("continue", ci.id == cont.first().id)
                if (ci.nas != null) NasMovieCard(ci.nas, fm, ci.progress, entry = mod)
                else PosterCard(ci.title, ci.image, "${(ci.progress * 100).toInt()}% watched", fm.item("cw" + ci.id).then(mod), progress = ci.progress) {
                    launch { p -> StreamPlay.continueRequest(app, ci.id, ci.ref!!, p) }
                }
            }
        }
        if (liveGames.isNotEmpty()) item(key = "live-games") {
            CardRow("Live Games", liveGames, { (e, g) -> e.channel.key + ":" + g.start }) { (e, g) ->
                val first = liveGames.first().first.channel.key == e.channel.key
                TvCard({ nav.play(PlayRequest.Live(listOf(e.channel), 0)) },
                    fm.item("home-game:${e.channel.key}:${g.start}").then(entry("games", first)).width(300.dp).height(98.dp),
                    focusedScale = 1.03f) {
                    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val away = app.sports.team(g.away, g.league)
                        val home = app.sports.team(g.home, g.league)
                        ChannelLogo(g.away, away?.logo, 32.dp)
                        ChannelLogo(g.home, home?.logo, 32.dp)
                        Column(Modifier.weight(1f)) {
                            Text("${away?.shortDisplayName ?: g.away} ${g.separator} ${home?.shortDisplayName ?: g.home}",
                                style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("LIVE · ${g.league.label}", color = c.record, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        if (popMovies.isNotEmpty()) item(key = "popular-movies") {
            CardRow("Popular Movies", popMovies.take(30), { it.id }) { MetaCard(it, fm, "pop-movie:", entry("movies", it.id == popMovies.first().id)) }
        }
        if (popShows.isNotEmpty()) item(key = "popular-series") {
            CardRow("Popular Series", popShows.take(30), { it.id }) { MetaCard(it, fm, "pop-series:", entry("series", it.id == popShows.first().id)) }
        }
        if (favChannels.isNotEmpty()) item(key = "favorite-channels") {
            CardRow("Favorite Channels", favChannels, { it.key }) { ch ->
                ChannelCard(ch, fm.item("ch" + ch.key).then(entry("channels", ch.key == favChannels.first().key))) {
                    nav.play(PlayRequest.Live(favChannels, favChannels.indexOf(ch)))
                }
            }
        }
        if (initialRow == "empty") item(key = "home-empty") {
            EmptyState("Home", "Browse Live TV while we load movies and series.") {
                PillButton("Open the Guide", { nav.goTab(com.aaron.nasmoviestv.ui.Tab.GUIDE) }, Modifier.tabEntry())
            }
        }
    }
    StreamLauncherHost(launcher)
}

@Composable
fun ChannelCard(ch: LiveChannel, mod: Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val app = LocalApp.current
    val c = LocalAppColors.current
    val now by produceState<EpgProgramme?>(null, ch.key) {
        val t = Instant.now()
        value = runCatching { app.liveTv.programmes(listOf(ch), t, t.plusSeconds(60))[ch.key]?.firstOrNull() }.getOrNull()
    }
    TvCard(onClick, mod.width(260.dp).height(120.dp), onLongClick = onLongClick, focusedScale = 1.05f) {
        Row(Modifier.fillMaxSize().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(ch.name, ch.logo, 52.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(ch.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(now?.title ?: "Live", style = MaterialTheme.typography.labelMedium, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---- Favorites -----------------------------------------------------------------------------------------------

@Composable
fun FavoritesTab() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val fm = rememberFocusMemory("favorites")
    val settings by app.settings.state.collectAsState()
    val channels by app.liveTv.channels.collectAsState()
    val favKeys by app.liveTv.favorites.collectAsState()
    val favChannels = remember(channels, favKeys) { val m = channels.associateBy { it.key }; favKeys.mapNotNull { m[it] } }
    val movies = settings.favoriteTitles.filter { !it.isSeries }
    val shows = settings.favoriteTitles.filter { it.isSeries }
    val localMovies by app.library.movies.collectAsState()
    val localShows by app.library.shows.collectAsState()
    fun openFavorite(ref: TitleRef) {
        val local = ref.localLibraryId
        if (local == null) nav.push(Route.Title(ref))
        else if (ref.isSeries) {
            val show = localShows.firstOrNull { it.id == local }
            if (show == null) toast(ctx, "This show isn't in your library right now.")
            else nav.push(Route.ShowDetail(show.id))
        } else {
            val movie = localMovies.firstOrNull { it.id == local }
            if (movie == null) toast(ctx, "This movie isn't in your library right now.")
            else nav.push(Route.MovieDetail(movie))
        }
    }
    var menuCh by remember { mutableStateOf<LiveChannel?>(null) }
    var menuRef by remember { mutableStateOf<TitleRef?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
        item { ScreenHeader("Favorites", "Pinned channels, movies and shows · hold OK to remove") }
        if (favChannels.isEmpty() && movies.isEmpty() && shows.isEmpty()) item {
            EmptyState("Nothing pinned yet", "Hold OK on a channel in the Guide, or use Add to Favorites on a movie or show.") {
                PillButton("Open the Guide", { nav.goTab(com.aaron.nasmoviestv.ui.Tab.GUIDE) }, Modifier.tabEntry())
            }
        }
        if (favChannels.isNotEmpty()) item(key = "favorite-channel-row") {
            RowTitle("Favorite Channels", favChannels.size)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = 10.dp
                val edge = 48.dp
                val cardWidth = ((maxWidth - edge * 2 - gap * 4) / 5).coerceAtLeast(1.dp)
                LazyRow(contentPadding = PaddingValues(horizontal = edge, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    items(favChannels, key = { it.key }) { ch ->
                        TvCard({ nav.play(PlayRequest.Live(favChannels, favChannels.indexOf(ch))) },
                            fm.item("ch" + ch.key).then(if (ch.key == favChannels.first().key) Modifier.tabEntry() else Modifier)
                                .width(cardWidth).height(84.dp), onLongClick = { menuCh = ch }, focusedScale = 1.02f) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                ChannelLogo(ch.name, ch.logo, 30.dp)
                                Text(ch.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        item { CardRow("Movies", movies, { it.key }, movies.size) { r -> PosterCard(r.name, r.poster, r.year?.toString(), fm.item(r.key).then(if (favChannels.isEmpty() && r.key == movies.first().key) Modifier.tabEntry() else Modifier), onLongClick = { menuRef = r }) { openFavorite(r) } } }
        item { CardRow("Series", shows, { it.key }, shows.size) { r -> PosterCard(r.name, r.poster, r.year?.toString(), fm.item(r.key).then(if (favChannels.isEmpty() && movies.isEmpty() && r.key == shows.first().key) Modifier.tabEntry() else Modifier), onLongClick = { menuRef = r }) { openFavorite(r) } } }
    }
    menuCh?.let { ch ->
        OptionsDialog(ch.name, null, listOf(
            MenuOption("Watch", Icons.Filled.PlayArrow) { menuCh = null; nav.play(PlayRequest.Live(favChannels, favChannels.indexOf(ch))) },
            MenuOption("Remove from Favorites", Icons.Filled.StarBorder) { menuCh = null; app.liveTv.toggleFavorite(ch.key); toast(ctx, "Removed from Favorites") },
        )) { menuCh = null }
    }
    menuRef?.let { r ->
        OptionsDialog(r.name, null, listOf(
            MenuOption("Open", Icons.Filled.Info) { menuRef = null; openFavorite(r) },
            MenuOption("Remove from Favorites", Icons.Filled.StarBorder) { menuRef = null; app.catalog.toggleFavorite(r); toast(ctx, "Removed from Favorites") },
        )) { menuRef = null }
    }
}
