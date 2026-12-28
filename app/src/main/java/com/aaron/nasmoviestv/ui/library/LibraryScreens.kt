package com.aaron.nasmoviestv.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Sort
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.LibrarySort
import com.aaron.nasmoviestv.core.TimeFormat
import com.aaron.nasmoviestv.core.TvEpisode
import com.aaron.nasmoviestv.core.TvShow
import com.aaron.nasmoviestv.core.tmdb.TmdbEpisode
import com.aaron.nasmoviestv.core.tmdb.TmdbMeta
import com.aaron.nasmoviestv.data.db.ResumeEntity
import com.aaron.nasmoviestv.repo.LibraryRepository
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.PlayRequest
import com.aaron.nasmoviestv.ui.Route
import com.aaron.nasmoviestv.ui.components.AppDialog
import com.aaron.nasmoviestv.ui.components.EmptyState
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.Poster
import com.aaron.nasmoviestv.ui.components.ProgressBar
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.rememberFocusMemory
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.theme.gradientFor
import kotlinx.coroutines.launch

// ---- Play with "Resume / Start over" -------------------------------------------------------------------

class PlayLauncher {
    var ask by mutableStateOf<Triple<PlayRequest.File, ResumeEntity, Unit>?>(null)
}

@Composable
fun rememberPlayLauncher(): Pair<PlayLauncher, suspend (LibraryItem, String, List<Pair<LibraryItem, String>>) -> Unit> {
    val app = LocalApp.current
    val nav = LocalNav.current
    val l = remember { PlayLauncher() }
    val fn: suspend (LibraryItem, String, List<Pair<LibraryItem, String>>) -> Unit = { item, title, queue ->
        val r = app.library.resumeFor(item.id)
        val req = PlayRequest.File(item, title, 0.0, queue)
        if (LibraryRepository.shouldOffer(r)) l.ask = Triple(req, r!!, Unit) else nav.play(req)
    }
    return l to fn
}

@Composable
fun PlayLauncherHost(l: PlayLauncher) {
    val nav = LocalNav.current
    val a = l.ask ?: return
    val f = remember { FocusRequester() }
    AppDialog({ l.ask = null }, a.first.title) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("Resume from ${TimeFormat.clock(a.second.position)}", { l.ask = null; nav.play(a.first.copy(startAt = a.second.position)) }, Modifier.focusRequester(f), Icons.Filled.PlayArrow, primary = true)
            PillButton("Start over", { l.ask = null; nav.play(a.first) }, icon = Icons.Filled.Replay)
        }
    }
    LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
}

// ---- Grids -------------------------------------------------------------------------------------------------

@Composable
fun ScreenHeader(title: String, subtitle: String? = null, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 32.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LocalAppColors.current.muted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { actions() }
    }
}

@Composable
fun NoLibrary(what: String) {
    val nav = LocalNav.current
    val app = LocalApp.current
    val status by app.library.status.collectAsState()
    if (status.scanning) EmptyState("Scanning your NAS…", status.message ?: "")
    else if (app.settings.value.sources.isEmpty()) EmptyState("Connect your NAS", "Add the NAS \"Public\" share in Settings → NAS & sources to see your $what.") {
        PillButton("Add NAS", { nav.push(Route.EditSource(null)) }, primary = true)
    } else EmptyState("No $what found", (status.errors.entries.joinToString("\n") { "${it.key}: ${it.value}" }).ifEmpty { "Check the folder roles in Settings → NAS & sources, then rescan." }) {
        PillButton("Rescan", { app.library.refresh() }, icon = Icons.Filled.Refresh)
    }
}

@Composable
fun MoviesScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val movies by app.library.movies.collectAsState()
    val resume by app.library.resume.collectAsState()
    val settings by app.settings.state.collectAsState()
    val status by app.library.status.collectAsState()
    val fm = rememberFocusMemory("movies")
    val grid = rememberLazyGridState()
    val (launcher, play) = rememberPlayLauncher()
    val scope = rememberCoroutineScope()
    val byId = remember(movies) { movies.associateBy { it.id } }
    val continueWatching = remember(resume, byId) { resume.filter { LibraryRepository.shouldOffer(it) && byId.containsKey(it.id) }.take(12) }
    val sorted = remember(movies, settings.librarySort) { com.aaron.nasmoviestv.core.Library.sort(movies, settings.librarySort) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Movies", if (status.scanning) "Scanning…" else "${movies.size} movies") {
            PillButton(settings.librarySort.label, { app.settings.update { it.copy(librarySort = LibrarySort.entries[(it.librarySort.ordinal + 1) % LibrarySort.entries.size]) } }, icon = Icons.Filled.Sort)
            PillButton("Rescan", { app.library.refresh() }, icon = Icons.Filled.Refresh)
        }
        if (movies.isEmpty()) { NoLibrary("movies"); return@Column }
        LazyVerticalGrid(GridCells.Adaptive(100.dp), state = grid, contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 48.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (continueWatching.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Text("Continue watching", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                            items(continueWatching, key = { "cw" + it.id }) { r ->
                                val item = byId[r.id]!!
                                ContinueCard(item, r, fm.item("cw" + r.id)) { scope.launch { play(item, item.title, emptyList()) } }
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) { Text("All movies", style = MaterialTheme.typography.titleLarge) }
            }
            items(sorted, key = { it.id }) { item ->
                val prog = resume.firstOrNull { it.id == item.id }?.let { if (it.duration > 0) (it.position / it.duration).toFloat() else null }
                MovieCard(item, prog, fm.item(item.id)) { nav.push(Route.MovieDetail(item)) }
            }
        }
    }
    PlayLauncherHost(launcher)
}

@Composable
private fun ContinueCard(item: LibraryItem, r: ResumeEntity, modifier: Modifier, onClick: () -> Unit) {
    val app = LocalApp.current
    val revision by app.library.metaRevision.collectAsState()
    val settings by app.settings.state.collectAsState()
    val meta by produceState<TmdbMeta?>(null, item.id, item.modified, revision, settings.tmdbEnabled) { value = app.library.movieArtwork(item) }
    Column(Modifier.width(260.dp)) {
        TvCard(onClick, modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            Box(Modifier.fillMaxSize().background(gradientFor(item.title))) {
                meta?.backdropUrl?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))))
                Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(TimeFormat.remaining(r.duration - r.position), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f))
                    Spacer(Modifier.height(6.dp))
                    ProgressBar((r.position / r.duration.coerceAtLeast(1.0)).toFloat(), Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
fun MovieCard(item: LibraryItem, progress: Float?, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val app = LocalApp.current
    val revision by app.library.metaRevision.collectAsState()
    val settings by app.settings.state.collectAsState()
    val meta by produceState<TmdbMeta?>(null, item.id, item.modified, revision, settings.tmdbEnabled) { value = app.library.movieArtwork(item) }
    Column {
        TvCard(onClick, modifier.fillMaxWidth().aspectRatio(2f / 3f), onLongClick = onLongClick) { Poster(item.title, meta?.posterUrl, Modifier.fillMaxSize(), progress, item.year?.toString()) }
        Spacer(Modifier.height(8.dp))
        Text(item.title, style = MaterialTheme.typography.labelMedium)
        Text(item.year?.toString() ?: "", style = MaterialTheme.typography.labelSmall, color = LocalAppColors.current.muted)
    }
}

@Composable
fun ShowsScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val shows by app.library.shows.collectAsState()
    val fm = rememberFocusMemory("shows")
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("TV Shows", "${shows.size} shows") { PillButton("Rescan", { app.library.refresh() }, icon = Icons.Filled.Refresh) }
        if (shows.isEmpty()) { NoLibrary("TV shows"); return@Column }
        LazyVerticalGrid(GridCells.Adaptive(100.dp), contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 48.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(shows, key = { it.id }) { show ->
                val meta by produceState<TmdbMeta?>(null, show.id) { value = app.library.showMeta(show) }
                Column {
                    TvCard({ nav.push(Route.ShowDetail(show.id)) }, fm.item(show.id).fillMaxWidth().aspectRatio(2f / 3f)) {
                        Poster(show.name, meta?.posterUrl, Modifier.fillMaxSize(), subtitle = "${show.seasons.size} season${if (show.seasons.size == 1) "" else "s"}")
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(show.name, style = MaterialTheme.typography.labelMedium)
                    Text("${show.episodeCount} episodes", style = MaterialTheme.typography.labelSmall, color = LocalAppColors.current.muted)
                }
            }
        }
    }
}

// ---- Apple TV-style detail -----------------------------------------------------------------------------------

@Composable
private fun DetailBackdrop(title: String, url: String?) {
    val c = LocalAppColors.current
    Box(Modifier.fillMaxSize()) {
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.fillMaxSize().background(gradientFor(title)).background(Color.Black.copy(alpha = 0.45f)))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to c.bgBottom, 0.45f to c.bgBottom.copy(alpha = 0.85f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to c.bgBottom)))
    }
}

@Composable
private fun MetaLine(parts: List<String?>) {
    Text(parts.filterNotNull().filter { it.isNotBlank() }.joinToString("  ·  "), style = MaterialTheme.typography.titleSmall, color = LocalAppColors.current.muted)
}

@Composable
fun MovieDetailScreen(item: LibraryItem) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val meta by produceState<TmdbMeta?>(null, item.id) { value = app.library.movieMeta(item) }
    val resumeList by app.library.resume.collectAsState()
    val resume = resumeList.firstOrNull { it.id == item.id }
    val canResume = LibraryRepository.shouldOffer(resume)
    val play = remember { FocusRequester() }

    Box(Modifier.fillMaxSize()) {
        DetailBackdrop(item.title, meta?.backdropUrl)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 64.dp, top = 28.dp, end = 48.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Poster(meta?.title ?: item.title, meta?.posterUrl, Modifier.width(140.dp))
            Text(meta?.title ?: item.title, style = MaterialTheme.typography.headlineLarge)
            MetaLine(listOf((meta?.year ?: item.year)?.toString(), meta?.certification, meta?.runtimeMinutes?.let { "${it / 60} h ${it % 60} min" },
                meta?.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(it) }, meta?.genres?.take(3)?.joinToString(", ")))
            meta?.tagline?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = c.accent) }
            Text(meta?.overview?.ifBlank { null } ?: "No description yet. Add a TMDB key in Settings to fetch posters and summaries.", style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.85f), maxLines = 5, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (canResume) {
                    PillButton("Resume ${TimeFormat.clock(resume!!.position)}", { nav.play(PlayRequest.File(item, item.title, resume.position)) }, Modifier.focusRequester(play), Icons.Filled.PlayArrow, primary = true)
                    PillButton("Start over", { nav.play(PlayRequest.File(item, item.title, 0.0)) }, icon = Icons.Filled.Replay)
                } else PillButton("Play", { nav.play(PlayRequest.File(item, item.title, 0.0)) }, Modifier.focusRequester(play), Icons.Filled.PlayArrow, primary = true)
                if (resume != null) PillButton(if (canResume) "Mark as watched" else "Mark unwatched", {
                    if (canResume) app.library.saveProgress(item.id, item.title, resume.duration, resume.duration) else app.library.forget(item.id)
                })
            }
            if (canResume) Row(verticalAlignment = Alignment.CenterVertically) {
                ProgressBar((resume!!.position / resume.duration.coerceAtLeast(1.0)).toFloat(), Modifier.width(260.dp), c.accent)
                Spacer(Modifier.width(12.dp)); Text(TimeFormat.remaining(resume.duration - resume.position), style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            meta?.cast?.takeIf { it.isNotEmpty() }?.let { Text("Starring " + it.take(5).joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = c.muted) }
            Text("${item.fileName} · ${TimeFormat.fileSize(item.size)}", style = MaterialTheme.typography.bodySmall, color = c.dim)
        }
    }
    LaunchedEffect(Unit) { runCatching { play.requestFocus() } }
}

@Composable
fun ShowDetailScreen(showId: String) {
    val app = LocalApp.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val shows by app.library.shows.collectAsState()
    val show: TvShow = shows.firstOrNull { it.id == showId } ?: run { EmptyState("Show not found", "It may have been removed from the NAS."); return }
    val meta by produceState<TmdbMeta?>(null, show.id) { value = app.library.showMeta(show) }
    val resumeList by app.library.resume.collectAsState()
    val resumeById = remember(resumeList) { resumeList.associateBy { it.id } }
    val seasons = show.seasons.keys.toList()
    var season by rememberSaveable { mutableStateOf(seasons.firstOrNull() ?: 1) }
    val episodes = show.seasons[season].orEmpty()
    val tmdbEps by produceState<List<TmdbEpisode>>(emptyList(), meta?.id, season) { value = meta?.id?.let { app.library.seasonMeta(it, season) } ?: emptyList() }
    val (launcher, play) = rememberPlayLauncher()
    val first = remember { FocusRequester() }
    val fm = rememberFocusMemory("show-$showId", first)
    val all = remember(show) { show.seasons.values.flatten() }
    // "Up next": first episode in progress, else first unwatched after the last watched one.
    val upNext: TvEpisode? = remember(all, resumeById) {
        all.firstOrNull { LibraryRepository.shouldOffer(resumeById[it.item.id]) }
            ?: all.indexOfLast { resumeById[it.item.id] != null }.let { i -> all.getOrNull(i + 1) } ?: all.firstOrNull()
    }
    fun queueAfter(ep: TvEpisode): List<Pair<LibraryItem, String>> = all.dropWhile { it !== ep }.drop(1).map { it.item to "${show.name} · ${label(it)}" }

    Box(Modifier.fillMaxSize()) {
        DetailBackdrop(show.name, meta?.backdropUrl)
        // One scroll surface: the artwork and overview can move away instead of
        // taking nearly all of the height available to the focused episode.
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(start = 44.dp, top = 22.dp, end = 44.dp, bottom = 30.dp),
        ) {
            item(key = "show-header") {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Poster(meta?.title ?: show.name, meta?.posterUrl, Modifier.width(94.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(meta?.title ?: show.name, style = MaterialTheme.typography.headlineLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        MetaLine(listOf(meta?.year?.toString(), "${show.seasons.size} season${if (show.seasons.size == 1) "" else "s"}", "${show.episodeCount} episodes",
                            meta?.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(it) }, meta?.genres?.take(3)?.joinToString(", ")))
                        meta?.overview?.takeIf { it.isNotBlank() }?.let {
                            Text(it, Modifier.fillMaxWidth(0.82f), style = MaterialTheme.typography.bodyLarge,
                                color = Color.White.copy(alpha = 0.85f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            item(key = "show-actions") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (upNext != null) {
                        PillButton("Play ${label(upNext)}", {
                            scope.launch { play(upNext.item, "${show.name} · ${label(upNext)}", queueAfter(upNext)) }
                        }, fm.item("play").focusRequester(first), Icons.Filled.PlayArrow, primary = true)
                    }
                    Spacer(Modifier.width(12.dp))
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
                        items(seasons, key = { it }) { s ->
                            val initial = if (upNext == null && s == seasons.firstOrNull()) Modifier.focusRequester(first) else Modifier
                            PillButton(if (s == 0) "Specials" else "Season $s", { season = s },
                                fm.item("season$s").then(initial), tint = if (s == season) c.accent else null, primary = s == season)
                        }
                    }
                }
            }
            itemsIndexed(episodes, key = { _, e -> e.item.id }) { _, ep ->
                val t = tmdbEps.firstOrNull { it.episode == ep.episode }
                val r = resumeById[ep.item.id]
                EpisodeRow(ep, t, r, fm.item(ep.item.id)) {
                    scope.launch { play(ep.item, "${show.name} · ${label(ep)}", queueAfter(ep)) }
                }
            }
        }
    }
    PlayLauncherHost(launcher)
}

private fun label(ep: TvEpisode) = if (ep.episode != null) "S${ep.season} E${ep.episode}" else ep.title

@Composable
private fun EpisodeRow(ep: TvEpisode, t: TmdbEpisode?, r: ResumeEntity?, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalAppColors.current
    TvCard(onClick, modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(180.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(gradientFor(ep.title))) {
                t?.stillUrl?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                if (r != null && r.duration > 0) ProgressBar((r.position / r.duration).toFloat(), Modifier.align(Alignment.BottomCenter).padding(8.dp).fillMaxWidth())
            }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text((if (ep.episode != null) "Episode ${ep.episode}" else "Episode") + (t?.runtime?.let { " · $it min" } ?: ""), style = MaterialTheme.typography.labelMedium, color = c.muted)
                Text(t?.name ?: ep.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                t?.overview?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                if (r != null && LibraryRepository.isFinished(r.position, r.duration)) Text("Watched", style = MaterialTheme.typography.labelSmall, color = c.success)
            }
        }
    }
}

