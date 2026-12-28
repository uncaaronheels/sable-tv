package com.aaron.nasmoviestv.ui.catalog

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.aaron.nasmoviestv.core.TimeFormat
import com.aaron.nasmoviestv.core.stremio.SourceRow
import com.aaron.nasmoviestv.core.stremio.StremioMeta
import com.aaron.nasmoviestv.repo.CatalogRepository
import com.aaron.nasmoviestv.repo.LibraryRepository
import com.aaron.nasmoviestv.repo.OwnSource
import com.aaron.nasmoviestv.repo.TitleRef
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.components.AppDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.Poster
import com.aaron.nasmoviestv.ui.components.ProgressBar
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.rememberFocusMemory
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.toast

/** Title page for any movie/show: Play, own copies (NAS / IPTV / Real-Debrid), torrent sources, Audio & Subtitles, Favorites. */
@Composable
fun TitleScreen(ref: TitleRef, vodKey: Pair<String, String>? = null) {
    val app = LocalApp.current
    val c = LocalAppColors.current
    val ctx = LocalContext.current
    val settings by app.settings.state.collectAsState()
    val resumeList by app.library.resume.collectAsState()
    val playFocus = remember { FocusRequester() }
    val fm = rememberFocusMemory("title-" + ref.key, initial = playFocus)
    val meta by produceState<StremioMeta?>(null, ref.key) { value = app.catalog.meta(ref) }
    val m = meta
    val matchingMeta = m ?: StremioMeta(ref.id, ref.type, ref.name, ref.poster, year = ref.year)
    var season by remember { mutableStateOf<Int?>(null) }
    var episode by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(m) {
        if (m != null && m.isSeries && season == null) {
            // Start where the user left off, else S1E1.
            val last = settings.continueRefs.values.filter { it.ref.id == ref.id }.maxByOrNull { it.updated }
            val first = m.videos.firstOrNull { (it.season ?: 0) > 0 } ?: m.videos.firstOrNull()
            season = last?.season ?: first?.season; episode = last?.episode ?: first?.episode
        }
    }
    var refreshTick by remember { mutableIntStateOf(0) }
    var showAll by remember { mutableStateOf(false) }
    val sources by produceState<CatalogRepository.Sources?>(null, m?.id, season, episode, refreshTick) {
        value = null
        val mm = m ?: return@produceState
        if (mm.isSeries && (season == null || episode == null)) return@produceState
        val imdb = mm.imdb ?: run { value = CatalogRepository.Sources(emptyList(), listOf("No IMDb id, so torrent sources can't be searched.")); return@produceState }
        value = runCatching { app.catalog.sources(ref, imdb, season, episode, force = refreshTick > 0) }.getOrElse { CatalogRepository.Sources(emptyList(), listOf(it.message ?: "Source search failed")) }
    }
    val iptv by produceState<List<OwnSource>?>(null, matchingMeta, season, episode, refreshTick, settings.playlists, vodKey) {
        val mm = matchingMeta
        if (mm.isSeries && (season == null || episode == null)) { value = null; return@produceState }
        try {
            val cached = app.catalog.iptvSources(mm, season, episode, pinnedMovie = vodKey, cachedOnly = true)
            if (cached.isNotEmpty()) value = cached else value = null
            if (cached.isEmpty() || refreshTick > 0) {
                value = app.catalog.iptvSources(mm, season, episode, force = refreshTick > 0, pinnedMovie = vodKey)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { if (value == null) value = emptyList() }
    }
    val own by produceState<List<OwnSource>>(emptyList(), matchingMeta, season, episode, refreshTick) {
        value = emptyList()
        value = try { app.catalog.nonIptvSources(matchingMeta, season, episode) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { emptyList() }
    }
    var sourceTab by remember { mutableStateOf("torrents") }
    val rid = StreamPlay.resumeId(ref, season, episode)
    val relatedResumeIds = settings.continueRefs.filterValues { it.ref.key == ref.key && it.season == season && it.episode == episode }.keys +
        own.filterIsInstance<OwnSource.Nas>().map { it.item.id } + rid
    val resume = resumeList.filter { it.id in relatedResumeIds }.maxByOrNull { it.lastWatched }
    val canResume = LibraryRepository.shouldOffer(resume)
    val (launcher, launch) = rememberStreamLauncher()
    var tracksDialog by remember { mutableStateOf(false) }
    var fav by remember(ref.key, settings.favoriteTitles) { mutableStateOf(app.catalog.isFavorite(ref)) }

    fun playAuto(fromStart: Boolean) {
        if (ref.isSeries && (season == null || episode == null)) {
            toast(ctx, "Choose an episode first.")
            return
        }
        val target = com.aaron.nasmoviestv.ui.StreamTarget(ref, season, episode, pinnedMovie = vodKey)
        val pinnedSource = vodKey?.let { "iptv:${it.first}:${it.second}" }
        val saved = resume?.position?.takeIf { canResume && !fromStart }
        launch { p -> StreamPlay.streamEpisode(app, target, emptySet(), p, savedPosition = saved,
            savedFallbackId = pinnedSource, fromStart = fromStart) }
    }

    Box(Modifier.fillMaxSize()) {
        val bg = m?.background
        if (bg != null) AsyncImage(bg, null, Modifier.fillMaxWidth().height(620.dp), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to c.bgBottom, 0.5f to c.bgBottom.copy(alpha = 0.85f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 0.75f to c.bgBottom)))
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < 500.dp
            val narrow = maxWidth < 850.dp
            val inset = if (narrow) 24.dp else 48.dp
            Column(Modifier.fillMaxSize().padding(start = inset, end = inset, top = if (compact) 14.dp else 22.dp)) {
                // D-pad scrolling is confined to the list below. The poster, title and actions never leave the viewport.
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Poster(m?.name ?: ref.name, m?.poster ?: ref.poster, Modifier.width(if (compact) 62.dp else 86.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(m?.name ?: ref.name, style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val details = listOfNotNull(m?.releaseInfo ?: m?.year?.toString() ?: ref.year?.toString(), m?.runtime,
                            m?.imdbRating?.let { "IMDb %.1f".format(it) }, m?.genres?.take(3)?.joinToString(", ")?.ifEmpty { null })
                            .joinToString("  ·  ")
                        if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.titleSmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val synopsis = m?.description ?: if (m == null) "Loading…" else ""
                        if (synopsis.isNotBlank()) Text(synopsis, style = MaterialTheme.typography.bodyMedium, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
                        if (!compact && m?.cast?.isNotEmpty() == true) Text("Starring " + m.cast.take(5).joinToString(", "),
                            style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                val epLabel = if (m?.isSeries == true && season != null && episode != null) " S${season}E$episode" else ""
                // A horizontal list also keeps every action reachable on narrow displays rather than cutting off the last button.
                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)) {
                    item(key = "play") {
                        val label = if (canResume) "Resume$epLabel ${TimeFormat.clock(resume!!.position)}" else "Play$epLabel"
                        PillButton(label, { playAuto(false) }, fm.item("play").focusRequester(playFocus), Icons.Filled.PlayArrow, primary = true)
                    }
                    if (canResume) item(key = "restart") {
                        PillButton("Start over", { playAuto(true) }, fm.item("restart"), icon = Icons.Filled.Replay)
                    }
                    m?.trailers?.firstOrNull()?.let { yt ->
                        item(key = "trailer") {
                            PillButton("Trailer", {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$yt")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    .onFailure { toast(ctx, "No YouTube app to play the trailer.") }
                            }, fm.item("trailer"), icon = Icons.Filled.Movie)
                        }
                    }
                    item(key = "tracks") {
                        PillButton(if (narrow) "Audio & Subs" else "Audio & Subtitles", { tracksDialog = true }, fm.item("tracks"), icon = Icons.Filled.ClosedCaption)
                    }
                    item(key = "favorite") {
                        val label = when {
                            fav -> "In Favorites"
                            narrow -> "Favorite"
                            else -> "Add to Favorites"
                        }
                        PillButton(label, { app.catalog.toggleFavorite(ref); fav = !fav; toast(ctx, if (fav) "Added to Favorites" else "Removed from Favorites") },
                            fm.item("favorite"), icon = if (fav) Icons.Filled.Star else Icons.Filled.StarBorder)
                    }
                }
                if (canResume && !compact) Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProgressBar((resume!!.position / resume.duration.coerceAtLeast(1.0)).toFloat(), Modifier.width(180.dp), c.accent)
                    Spacer(Modifier.width(12.dp))
                    Text(TimeFormat.remaining(resume.duration - resume.position), style = MaterialTheme.typography.bodySmall, color = c.muted)
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(top = 6.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // ---- Seasons & episodes ----
                    if (m?.isSeries == true && m.seasons.isNotEmpty()) {
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 14.dp)) {
                                items(m.seasons) { s ->
                                    PillButton(if (s == 0) "Specials" else "Season $s", { season = s; episode = m.videos.firstOrNull { it.season == s }?.episode; showAll = false }, fm.item("season$s"), primary = s == season)
                                }
                            }
                        }
                        item {
                            val eps = m.videos.filter { it.season == season }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                                items(eps.distinctBy { it.id }, key = { it.id }) { v ->
                                    val selected = v.episode == episode
                                    val er = resumeList.firstOrNull { it.id == StreamPlay.resumeId(ref, v.season, v.episode) }
                                    Column(Modifier.width(if (compact) 156.dp else 204.dp)) {
                                        TvCard({ episode = v.episode; showAll = false }, fm.item("ep" + v.id).fillMaxWidth().aspectRatio(16f / 9f), focusedScale = 1.05f) {
                                            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.06f))) {
                                                if (v.thumbnail != null) AsyncImage(v.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                                if (selected) Box(Modifier.fillMaxSize().background(c.accent.copy(alpha = 0.25f)))
                                                er?.takeIf { it.duration > 0 }?.let { ProgressBar((it.position / it.duration).toFloat().coerceIn(0f, 1f), Modifier.align(Alignment.BottomCenter).padding(8.dp).fillMaxWidth(), c.accent) }
                                            }
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Text("${v.episode}. ${v.title}", style = MaterialTheme.typography.labelLarge, color = if (selected) c.accent else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        v.released?.take(10)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.dim) }
                                    }
                                }
                            }
                        }
                    }
                    val iptvOwn = iptv.orEmpty()
                    val nasOwn = own.filter { it is OwnSource.Nas }
                    val torrentCount = sources?.rows?.size
                    val headingCount = when (sourceTab) {
                        "iptv" -> iptvOwn.size
                        "nas" -> nasOwn.size
                        else -> torrentCount
                    }
                    item {
                        SectionHeader("Sources" + (if (m?.isSeries == true && season != null && episode != null) " · S${season}E$episode" else ""), headingCount)
                        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(vertical = 6.dp)) {
                            item { PillButton("Refresh", { refreshTick++; showAll = false }, fm.item("refresh"), Icons.Filled.Refresh) }
                            item { SourceTabChip("Torrents", torrentCount, sourceTab == "torrents", fm.item("tab-torrents")) { sourceTab = "torrents" } }
                            item { SourceTabChip("IPTV", iptv?.size, sourceTab == "iptv", fm.item("tab-iptv")) { sourceTab = "iptv" } }
                            item { SourceTabChip("NAS", nasOwn.size, sourceTab == "nas", fm.item("tab-nas")) { sourceTab = "nas" } }
                        }
                        if (sourceTab == "torrents" && !app.catalog.rdSignedIn) Text("Sign in to Real-Debrid in Settings to play torrent sources.", style = MaterialTheme.typography.bodyMedium, color = c.muted)
                    }
                    when (sourceTab) {
                        "iptv" -> {
                            if (iptv == null) item { Text("Checking IPTV…", color = c.muted) }
                            else if (iptvOwn.isEmpty()) item { Text("No matching IPTV stream found", color = c.muted) }
                            else items(iptvOwn, key = { "iptv-" + ownKey(it) }) { src ->
                                SourceCard(src.label, "From your IPTV provider", emptyList(), true, false, fm.item("own" + ownKey(src))) {
                                    val mm = matchingMeta
                                    launch { p -> StreamPlay.request(app, ref, mm, season, episode, StreamPlay.Choice.Own(src), false, p) }
                                }
                            }
                        }
                        "nas" -> {
                            if (nasOwn.isEmpty()) item { Text("Not found on NAS", color = c.muted) }
                            else items(nasOwn.distinctBy(::ownKey), key = { "nas-" + ownKey(it) }) { src ->
                                SourceCard(src.label, "Plays from the NAS", emptyList(), true, false, fm.item("own" + ownKey(src))) {
                                    val mm = m ?: return@SourceCard
                                    launch { p -> StreamPlay.request(app, ref, mm, season, episode, StreamPlay.Choice.Own(src), false, p) }
                                }
                            }
                        }
                        else -> {
                            val srcs = sources
                            if (srcs == null) item { Text("Searching sources…", color = c.muted) }
                            else {
                                if (srcs.rows.isEmpty()) item { Text(if (srcs.errors.isEmpty()) "No sources found." else srcs.errors.joinToString("\n"), color = c.muted) }
                                val shown = srcs.rows.distinctBy { it.id }.let { if (showAll) it else it.take(12) }
                                items(shown, key = { it.id }) { row ->
                                    SourceCard(row.heading, row.detail, row.info.badges, row.looksRDCached, row.rdLikelyBlocked, fm.item("src" + row.id)) {
                                        val mm = m ?: return@SourceCard
                                        launch { p -> StreamPlay.request(app, ref, mm, season, episode, StreamPlay.Choice.Torrent(row), false, p) }
                                    }
                                }
                                if (!showAll && srcs.rows.size > 12) item { PillButton("Show all ${srcs.rows.size} sources", { showAll = true }, fm.item("showall")) }
                                if (srcs.errors.isNotEmpty() && srcs.rows.isNotEmpty()) item { Text(srcs.errors.joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = c.dim) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (tracksDialog) AudioSubsDialog { tracksDialog = false }
    StreamLauncherHost(launcher)
}

@Composable
private fun SourceTabChip(label: String, count: Int?, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val text = if (count == null) "$label (…)" else "$label ($count)"
    PillButton(text, onClick, modifier, primary = selected)
}

@Composable
private fun SectionHeader(text: String, count: Int?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleLarge)
        if (count != null) Text("  $count", style = MaterialTheme.typography.labelLarge, color = LocalAppColors.current.dim)
    }
}

@Composable
private fun SourceCard(title: String, detail: String, badges: List<String>, cached: Boolean, refused: Boolean, mod: Modifier, onClick: () -> Unit) {
    val c = LocalAppColors.current
    TvCard(onClick, mod.fillMaxWidth(0.85f), focusedScale = 1.02f, radius = 12.dp) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (cached) { androidx.tv.material3.Icon(Icons.Filled.Bolt, "Cached", tint = Color(0xFF6EE7E0)); Spacer(Modifier.width(6.dp)) }
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (badges.isNotEmpty()) Text(badges.joinToString("  ·  "), style = MaterialTheme.typography.labelSmall, color = c.dim, maxLines = 1)
            }
            if (refused) Text("Real-Debrid may refuse", Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0x33FF6B6B)).padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = Color(0xFFFF9C9C))
            else if (cached) Text("Instant", Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0x3345D483)).padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = Color(0xFF8FF0B4))
        }
    }
}

private fun ownKey(src: OwnSource): String = when (src) {
    is OwnSource.Nas -> src.item.id
    is OwnSource.Vod -> "${src.movie.playlistId}:${src.movie.streamId}"
    is OwnSource.VodEp -> "${src.series.playlistId}:${src.series.seriesId}:${src.ep.id}"
    is OwnSource.Rd -> src.label
}

private val languages = listOf(null to "Original audio", "English" to "English", "Spanish" to "Spanish", "French" to "French", "German" to "German", "Italian" to "Italian", "Portuguese" to "Portuguese", "Japanese" to "Japanese")
private val subLanguages = listOf(null to "Off") + languages.drop(1)

/** Preferred audio and subtitle languages; the player picks matching tracks when playback starts (and ▼ in the player switches tracks). */
@Composable
fun AudioSubsDialog(onDismiss: () -> Unit) {
    val app = LocalApp.current
    val c = LocalAppColors.current
    val settings by app.settings.state.collectAsState()
    val first = remember { FocusRequester() }
    AppDialog(onDismiss, "Audio & Subtitles", width = 760.dp) {
        Text("Audio language", style = MaterialTheme.typography.titleSmall, color = c.muted)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(languages) { (v, label) ->
                PillButton(if (v == "English") "English (default)" else label, { app.settings.update { it.copy(preferredAudioLang = v) } }, if (v == settings.preferredAudioLang) Modifier.focusRequester(first) else Modifier, primary = v == settings.preferredAudioLang)
            }
        }
        Text("Subtitles", style = MaterialTheme.typography.titleSmall, color = c.muted)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(subLanguages) { (v, label) -> PillButton(label, { app.settings.update { it.copy(preferredSubtitleLang = v) } }, primary = v == settings.preferredSubtitleLang) }
        }
        Text("While playing, press OK, then Audio tracks, subtitles & picture to choose a track.", style = MaterialTheme.typography.bodySmall, color = c.dim)
        PillButton("Done", onDismiss)
    }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); runCatching { first.requestFocus() } }
}
