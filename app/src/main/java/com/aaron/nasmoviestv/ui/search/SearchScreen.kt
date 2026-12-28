package com.aaron.nasmoviestv.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.core.Library
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.TitleCleaner
import com.aaron.nasmoviestv.core.stremio.StremioMeta
import com.aaron.nasmoviestv.core.TextNorm
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.repo.LiveTvRepository
import com.aaron.nasmoviestv.repo.TitleRef
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.PlayRequest
import com.aaron.nasmoviestv.ui.tabEntry
import com.aaron.nasmoviestv.ui.Route
import com.aaron.nasmoviestv.ui.catalog.PosterCard
import com.aaron.nasmoviestv.ui.components.ChannelLogo
import com.aaron.nasmoviestv.ui.components.MenuOption
import com.aaron.nasmoviestv.ui.components.OptionsDialog
import com.aaron.nasmoviestv.ui.components.RecordFlowHost
import com.aaron.nasmoviestv.ui.components.SectionTitle
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.TvTextField
import com.aaron.nasmoviestv.ui.components.rememberFocusMemory
import com.aaron.nasmoviestv.ui.components.rememberRecordFlow
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val fmt = DateTimeFormatter.ofPattern("EEE h:mm a").withZone(ZoneId.systemDefault())

private sealed interface SearchMenu {
    data class Programme(val channel: LiveChannel, val programme: EpgProgramme) : SearchMenu
    data class Channel(val channel: LiveChannel) : SearchMenu
    data class LocalTitle(val ref: TitleRef, val route: Route) : SearchMenu
}

private data class TitleHit(
    val identity: SearchIdentity, val ref: TitleRef, val rating: Double? = null,
    val movie: LibraryItem? = null,
    val vodKey: Pair<String, String>? = null,
)

private data class VodCatalog(val movies: List<TitleHit> = emptyList(), val series: List<TitleHit> = emptyList())
private data class OnlineHits(val query: String = "", val items: List<StremioMeta> = emptyList())

private suspend fun <T> searchOrEmpty(block: suspend () -> List<T>): List<T> = try { block() }
catch (e: CancellationException) { throw e }
catch (_: Exception) { emptyList() }

/** One search box for the NAS library, recordings, channels and upcoming programmes (guide). */
@Composable
fun SearchScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    var query by rememberSaveable { mutableStateOf("") }
    val movies by app.library.movies.collectAsState()
    val shows by app.library.shows.collectAsState()
    val recordings by app.library.recordings.collectAsState()
    val favorites by app.liveTv.favorites.collectAsState()
    var live by remember { mutableStateOf(LiveTvRepository.SearchResults(emptyList(), emptyList())) }
    var menu by remember { mutableStateOf<SearchMenu?>(null) }
    val recordFlow = rememberRecordFlow()
    val fm = rememberFocusMemory("search")
    val scope = rememberCoroutineScope()
    fun dismissMenu() {
        menu = null
        scope.launch {
            repeat(4) {
                withFrameNanos { }
                if ((nav.current != Route.Search && nav.tab != com.aaron.nasmoviestv.ui.Tab.SEARCH) || menu != null || recordFlow.request != null ||
                    recordFlow.pickingFor != null || recordFlow.conflict != null ||
                    nav.playback?.session?.let { nav.playback?.effectiveMode == com.aaron.nasmoviestv.ui.player.PlayerMode.FULL } == true) return@launch
                if (runCatching { fm.requester.requestFocus() }.getOrDefault(false)) return@launch
            }
        }
    }

    LaunchedEffect(query) { delay(350); live = runCatching { app.liveTv.search(query) }.getOrDefault(LiveTvRepository.SearchResults(emptyList(), emptyList())) }
    val q = query.trim()
    val settings by app.settings.state.collectAsState()
    val metaRevision by app.library.metaRevision.collectAsState()
    val catalogHits by produceState(OnlineHits(), q, settings.metadataAddonUrl) {
        value = OnlineHits()
        if (q.length < 2) return@produceState
        delay(350)
        value = coroutineScope {
            val movie = async { searchOrEmpty { app.catalog.search("movie", q) }.map { it.copy(type = "movie") } }
            val series = async { searchOrEmpty { app.catalog.search("series", q) }.map { it.copy(type = "series") } }
            OnlineHits(q, movie.await() + series.await())
        }
    }
    // Reuse the provider indexes while editing a query; the next key stroke never downloads them again.
    val vod by produceState(VodCatalog(), q.length >= 2, settings.playlists) {
        value = VodCatalog()
        if (q.length < 2 || settings.playlists.none { it.enabled }) return@produceState
        suspend fun load(cachedOnly: Boolean) = coroutineScope {
            val movie = async(Dispatchers.Default) { searchOrEmpty { app.catalog.vodMovies(cachedOnly = cachedOnly) }.map { v ->
                val clean = v.cleaned
                val ref = TitleRef("movie", "sable-vod:${v.playlistId}:${v.streamId}", clean.title, v.icon, clean.year)
                TitleHit(SearchIdentity("movie", ref.name, ref.year, SearchOrigin.IPTV, ref.id), ref, vodKey = v.playlistId to v.streamId)
            } }
            val series = async(Dispatchers.Default) { searchOrEmpty { app.catalog.vodSeries(cachedOnly = cachedOnly) }.map { v ->
                val clean = v.cleaned
                val ref = TitleRef("series", "sable-vods:${v.playlistId}:${v.seriesId}", clean.title, v.cover, clean.year)
                TitleHit(SearchIdentity("series", ref.name, ref.year, SearchOrigin.IPTV, ref.id), ref)
            } }
            VodCatalog(movie.await(), series.await())
        }
        value = load(true)
        val latest = load(false)
        value = VodCatalog(latest.movies.ifEmpty { value.movies }, latest.series.ifEmpty { value.series })
    }
    val filteredTitles by produceState(emptyList<SearchGroup<TitleHit>>(), q, movies, shows, catalogHits, vod) {
        value = if (q.length < 2) emptyList() else withContext(Dispatchers.Default) {
            val normalizedQuery = TextNorm.normalize(q)
            if (normalizedQuery.isEmpty()) return@withContext emptyList()
            val hits = buildList {
                if (catalogHits.query == q) catalogHits.items.forEach { m ->
                    add(TitleHit(SearchIdentity(m.type, m.name, m.year, SearchOrigin.ONLINE, m.id, m.imdb), TitleRef.of(m), m.imdbRating))
                }
                Library.filter(movies, q).forEach { m ->
                    add(TitleHit(SearchIdentity("movie", m.title, m.year, SearchOrigin.NAS, m.id), TitleRef.local("movie", m.id, m.title, m.year), movie = m))
                }
                shows.forEach { show ->
                    if (TextNorm.normalize(show.name).contains(normalizedQuery)) {
                        val clean = TitleCleaner.clean(show.name)
                        add(TitleHit(SearchIdentity("series", clean.title, clean.year, SearchOrigin.NAS, show.id),
                            TitleRef.local("series", show.id, clean.title, clean.year)))
                    }
                }
                for (hit in vod.movies) if (hit.identity.normalized.contains(normalizedQuery)) add(hit)
                for (hit in vod.series) if (hit.identity.normalized.contains(normalizedQuery)) add(hit)
            }
            mergeSearchResults(hits, TitleHit::identity).take(60)
        }
    }
    val recHits = remember(q, recordings) { if (q.length < 2) emptyList() else Library.filter(recordings, q).take(30) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 32.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Search", style = MaterialTheme.typography.headlineLarge) }
        item { TvTextField(query, { query = it }, "Movies, shows, channels or programmes", Modifier.fillMaxWidth(0.7f).tabEntry(), autoFocus = true) }
        if (q.length >= 2 && filteredTitles.isEmpty() && recHits.isEmpty() && live.channels.isEmpty() && live.programmes.isEmpty())
            item { Text("No results for \"$q\"", color = c.muted, modifier = Modifier.padding(top = 16.dp)) }
        if (q.length >= 2 && filteredTitles.isNotEmpty()) {
            item(key = "title-results") {
                SectionTitle("Movies & TV Shows")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(filteredTitles, key = { it.key }) { group ->
                        val online = group.entries.firstOrNull { it.identity.source == SearchOrigin.ONLINE }
                        val iptv = group.entries.firstOrNull { it.identity.source == SearchOrigin.IPTV }
                        val featured = online ?: iptv ?: group.entries.first()
                        val ref = featured.ref
                        val localMovie = group.entries.firstNotNullOfOrNull { it.movie }
                        val art by produceState<String?>(null, localMovie, metaRevision, settings.tmdbEnabled) {
                            value = if (localMovie != null && group.entries.none { !it.ref.poster.isNullOrBlank() }) app.library.movieArtwork(localMovie)?.posterUrl else null
                        }
                        val poster = ref.poster ?: group.entries.firstNotNullOfOrNull { it.ref.poster } ?: art
                        val route = Route.Title(ref.copy(poster = poster), iptv?.vodKey)
                        val year = ref.year ?: group.entries.firstNotNullOfOrNull { it.ref.year }
                        val subtitle = listOfNotNull(if (ref.isSeries) "Series" else "Movie", year?.toString(),
                            featured.rating?.let { "★ %.1f".format(it) }).joinToString(" · ")
                        PosterCard(ref.name, poster, subtitle, fm.item("title:" + group.key),
                            onLongClick = { menu = SearchMenu.LocalTitle(ref.copy(poster = poster), route) }) { nav.push(route) }
                    }
                }
            }
        }
        if (recHits.isNotEmpty()) {
            item { SectionTitle("Recordings") }
            items(recHits, key = { "r" + it.id }) { r -> Hit(r.title, r.fileName, fm.item("r" + r.id)) { nav.play(PlayRequest.File(r, r.title)) } }
        }
        if (live.channels.isNotEmpty()) {
            item { SectionTitle("Channels") }
            items(live.channels.take(30), key = { "c" + it.key }) { ch ->
                TvCard({ nav.play(PlayRequest.Live(live.channels, live.channels.indexOf(ch), returnToOriginOnBack = true)) }, fm.item("c" + ch.key).fillMaxWidth(), focusedScale = 1.02f,
                    onLongClick = { menu = SearchMenu.Channel(ch) }) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChannelLogo(ch.name, ch.logo, 36.dp); Spacer(Modifier.width(14.dp))
                        Text(ch.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text(ch.group ?: "", style = MaterialTheme.typography.bodySmall, color = c.muted)
                    }
                }
            }
        }
        if (live.programmes.isNotEmpty()) {
            item { SectionTitle("On TV") }
            items(live.programmes.take(60), key = { "p" + it.first.key + it.second.start.epochSecond }) { (ch, p) ->
                val airing = !p.start.isAfter(Instant.now())
                Hit(p.title + (p.episodeLabel?.let { " · $it" } ?: ""), (if (airing) "On now" else fmt.format(p.start)) + " · ${ch.name}" + (p.subtitle?.let { " · $it" } ?: ""),
                    fm.item("p" + ch.key + p.start.epochSecond), onLongClick = { menu = SearchMenu.Programme(ch, p) }) {
                    if (airing) nav.play(PlayRequest.Live(listOf(ch), 0, returnToOriginOnBack = true)) else menu = SearchMenu.Programme(ch, p)
                }
            }
        }
    }
    fun favoriteAction(ch: LiveChannel): MenuOption {
        val favorite = ch.key in favorites
        return MenuOption(if (favorite) "Remove channel from Favorites" else "Add channel to Favorites", Icons.Filled.Star, c.favorite) {
            app.liveTv.toggleFavorite(ch.key)
            toast(ctx, if (favorite) "Removed from Favorites" else "Added to Favorites")
        }
    }
    when (val selection = menu) {
        is SearchMenu.Programme -> {
            val ch = selection.channel
            val p = selection.programme
            OptionsDialog(p.title, "${ch.name} · ${fmt.format(p.start)}", listOfNotNull(
                if (!p.start.isAfter(Instant.now())) MenuOption("Watch now", Icons.Filled.PlayArrow) { nav.play(PlayRequest.Live(listOf(ch), 0, returnToOriginOnBack = true)) } else null,
                MenuOption("Record", Icons.Filled.FiberManualRecord, c.record) { recordFlow.record(p, ch, false) },
                MenuOption("Record series", Icons.Filled.Repeat, c.record) { recordFlow.record(p, ch, true) },
                favoriteAction(ch),
            ), onDismiss = ::dismissMenu)
        }
        is SearchMenu.Channel -> {
            val ch = selection.channel
            OptionsDialog(ch.name, ch.group, listOf(
                MenuOption("Watch", Icons.Filled.PlayArrow) { nav.play(PlayRequest.Live(listOf(ch), 0, returnToOriginOnBack = true)) },
                favoriteAction(ch),
            ), onDismiss = ::dismissMenu)
        }
        is SearchMenu.LocalTitle -> {
            val ref = selection.ref
            val favorite = app.catalog.isFavorite(ref)
            OptionsDialog(ref.name, null, listOf(
                MenuOption("Open", Icons.Filled.PlayArrow) { nav.push(selection.route) },
                MenuOption(if (favorite) "Remove from Favorites" else "Add to Favorites", Icons.Filled.Star, c.favorite) {
                    app.catalog.toggleFavorite(ref)
                    toast(ctx, if (favorite) "Removed from Favorites" else "Added to Favorites")
                },
            ), onDismiss = ::dismissMenu)
        }
        null -> Unit
    }
    RecordFlowHost(recordFlow)
}

@Composable
private fun Hit(title: String, detail: String, modifier: Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = LocalAppColors.current
    TvCard(onClick, modifier.fillMaxWidth(), onLongClick = onLongClick, focusedScale = 1.02f) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
