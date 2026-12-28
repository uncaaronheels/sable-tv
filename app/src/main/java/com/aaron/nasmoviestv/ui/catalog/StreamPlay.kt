package com.aaron.nasmoviestv.ui.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.NASMoviesApp
import com.aaron.nasmoviestv.core.stremio.SourceRow
import com.aaron.nasmoviestv.core.stremio.StremioMeta
import com.aaron.nasmoviestv.core.stremio.StreamInfo
import com.aaron.nasmoviestv.core.stremio.StreamInfoParser
import com.aaron.nasmoviestv.repo.ContinueRef
import com.aaron.nasmoviestv.repo.LibraryRepository
import com.aaron.nasmoviestv.repo.OwnSource
import com.aaron.nasmoviestv.repo.TitleRef
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.NextUp
import com.aaron.nasmoviestv.ui.PlayRequest
import com.aaron.nasmoviestv.ui.StreamTarget
import com.aaron.nasmoviestv.ui.NasDownload
import com.aaron.nasmoviestv.ui.components.AppDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException

private const val SOURCE_LOOKUP_MS = 9_000L
private const val SOURCE_OPEN_MS = 9_000L
private const val SAVED_OPEN_MS = 4_000L
private const val MAX_AUTO_ATTEMPTS = 4

/** Give each candidate its own budget; external cancellation always cancels the whole launch. */
internal suspend fun <T> attemptStream(ms: Long, open: suspend () -> T): T? =
    withTimeoutOrNull(ms) {
        try { open() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }

/** Builds play requests for catalog titles: own files first, else a torrent source resolved through Real-Debrid. */
object StreamPlay {
    sealed interface Choice {
        val id: String
        val label: String
        val info: StreamInfo

        data class Own(val src: OwnSource) : Choice {
            override val id: String get() = when (src) {
                is OwnSource.Nas -> "nas:${src.item.id}"
                is OwnSource.Vod -> "iptv:${src.movie.playlistId}:${src.movie.streamId}"
                is OwnSource.VodEp -> "iptv:${src.series.playlistId}:${src.series.seriesId}:${src.ep.id}"
                is OwnSource.Rd -> "rd:${src.d.id}"
            }
            override val label: String get() = src.label
            override val info: StreamInfo = when (src) {
                is OwnSource.Nas -> StreamInfoParser.parse(null, null, src.item.fileName, src.item.size)
                is OwnSource.Vod -> StreamInfoParser.parse(src.movie.name, null)
                is OwnSource.VodEp -> StreamInfoParser.parse(src.ep.title, null)
                is OwnSource.Rd -> StreamInfoParser.parse(null, null, src.d.filename, src.d.filesize)
            }
        }
        data class Torrent(val row: SourceRow) : Choice {
            override val id: String get() = idOf(row)
            override val label: String get() = row.heading
            override val info: StreamInfo get() = row.info
        }
    }

    private fun Choice.aliases(): Set<String> {
        val direct = when (this) {
            is Choice.Torrent -> row.stream.directUrl
            is Choice.Own -> when (val source = src) {
                is OwnSource.Vod -> source.url
                is OwnSource.VodEp -> source.url
                is OwnSource.Rd -> source.d.download
                is OwnSource.Nas -> null
            }
        }
        return setOfNotNull(id, direct?.let { "direct:$it" })
    }

    private val outcomes = LinkedHashMap<String, Pair<Boolean, Long>>()
    internal fun sourceId(hash: String, fileIdx: Int?): String = "${hash.lowercase()}#${fileIdx ?: -1}"
    private fun idOf(row: SourceRow): String = row.stream.torrentHash?.let { sourceId(it, row.stream.fileIdx) } ?: row.id
    fun recordPlayback(id: String?, success: Boolean) {
        if (id == null) return
        synchronized(outcomes) {
            outcomes.remove(id)
            outcomes[id] = success to android.os.SystemClock.elapsedRealtime()
            if (outcomes.size > 160) outcomes.remove(outcomes.keys.first())
        }
    }
    private fun ranking(id: String): Int = synchronized(outcomes) {
        outcomes[id]?.takeIf { android.os.SystemClock.elapsedRealtime() - it.second < 30 * 60_000L }
            ?.let { if (it.first) 1 else -1 } ?: 0
    }
    fun resumeId(ref: TitleRef, season: Int?, episode: Int?) = "title:${ref.id}" + if (season != null && episode != null) ":$season:$episode" else ""

    fun nextUp(meta: StremioMeta, ref: TitleRef, season: Int?, episode: Int?): NextUp? {
        if (!meta.isSeries || season == null || episode == null) return null
        val vids = meta.videos.filter { (it.season ?: 0) > 0 && it.episode != null }.distinctBy { it.season to it.episode }.sortedWith(compareBy({ it.season }, { it.episode }))
        val i = vids.indexOfFirst { it.season == season && it.episode == episode }
        if (i < 0) return null
        val n = vids.getOrNull(i + 1) ?: return null
        return NextUp(ref, n.season!!, n.episode!!, "S${n.season}E${n.episode} · ${n.title}", n.thumbnail)
    }

    private fun artwork(meta: StremioMeta, season: Int?, episode: Int?): String? =
        meta.videos.firstOrNull { it.season == season && it.episode == episode }?.thumbnail
            ?.takeIf { it.startsWith("https://") }
            ?: meta.background?.takeIf { it.startsWith("https://") }

    fun label(meta: StremioMeta, season: Int?, episode: Int?): String =
        if (season != null && episode != null) "${meta.name} · S${season}E$episode" + (meta.videos.firstOrNull { it.season == season && it.episode == episode }?.title?.let { " · $it" } ?: "") else meta.name

    suspend fun request(app: NASMoviesApp, ref: TitleRef, meta: StremioMeta, season: Int?, episode: Int?, choice: Choice, fromStart: Boolean = false, progress: (String) -> Unit): PlayRequest {
        val rid = resumeId(ref, season, episode)
        val linked = app.settings.value.continueRefs.filterValues { it.ref.key == ref.key && it.season == season && it.episode == episode }.keys
        val r = (listOf(rid) + linked).distinct().mapNotNull { app.library.resumeFor(it) }.maxByOrNull { it.lastWatched }
        val start = if (!fromStart && LibraryRepository.shouldOffer(r)) r!!.position else 0.0
        val title = label(meta, season, episode)
        val next = nextUp(meta, ref, season, episode)
        val target = StreamTarget(ref, season, episode)
        val context = ContinueRef(ref, title, season, episode, artwork = artwork(meta, season, episode),
            resolutionRank = choice.info.resolutionRank.takeIf { it > 0 }, sourceId = choice.id)
        val result = when (choice) {
            is Choice.Own -> when (val src = choice.src) {
                is OwnSource.Nas -> {
                    val nr = app.library.resumeFor(src.item.id)
                    val recent = listOfNotNull(r, nr).maxByOrNull { it.lastWatched }
                    val at = if (!fromStart && LibraryRepository.shouldOffer(recent)) recent!!.position else 0.0
                    PlayRequest.File(src.item, title, at, next = next, target = target,
                        continueRef = context.copy(fileId = src.item.id), triedSources = setOf(choice.id), currentSourceId = choice.id)
                }
                is OwnSource.Vod -> PlayRequest.Url(src.url, title, rid, start, next, target = target,
                    currentSourceId = choice.id, triedSources = setOf(choice.id), continueRef = context.copy(directUrl = src.url))
                is OwnSource.VodEp -> PlayRequest.Url(src.url, title, rid, start, next, target = target,
                    currentSourceId = choice.id, triedSources = setOf(choice.id), continueRef = context.copy(directUrl = src.url))
                is OwnSource.Rd -> {
                    val fresh = attemptStream(4_000) { app.realDebrid.unrestrict(src.d.link) }
                    val url = fresh?.download ?: src.d.download
                    PlayRequest.Url(url, title, rid, start, next, NasDownload(url, src.d.filename, direct = true),
                        target = target, currentSourceId = choice.id, triedSources = setOf(choice.id), continueRef = context.copy(directUrl = url))
                }
            }
            is Choice.Torrent -> {
                progress(if (choice.row.isTorrent) "Asking Real-Debrid for this torrent…" else "Opening…")
                val source = app.catalog.resolve(choice.row, season, episode, progress)
                PlayRequest.Url(source.url, title, rid, start, next,
                    source.torrent?.let { NasDownload(it.link, it.unrestricted.filename.ifBlank { title }, direct = false) },
                    target = target, triedSources = setOf(choice.id), currentSourceId = choice.id,
                    continueRef = context.copy(hash = choice.row.stream.torrentHash,
                        fileIdx = choice.row.stream.fileIdx, directUrl = choice.row.stream.directUrl))
            }
        }
        return if (app.settings.value.streamBestQualityOnly) result.withTarget(target.copy(requiredResolutionRank = choice.info.resolutionRank)) else result
    }

    /** Metadata preflight only; never starts another provider connection before the next episode. */
    suspend fun preflight(app: NASMoviesApp, target: StreamTarget) {
        val imdb = app.catalog.meta(target.ref)?.imdb ?: return
        app.catalog.sources(target.ref, imdb, target.season, target.episode)
    }

    private suspend fun lookup(app: NASMoviesApp, target: StreamTarget, force: Boolean): Pair<StremioMeta, List<Choice>> = coroutineScope {
        val (ref, season, episode) = target
        val meta = attemptStream(SOURCE_LOOKUP_MS) { app.catalog.meta(ref) }
            ?: StremioMeta(ref.id, ref.type, ref.name, ref.poster, year = ref.year)
        val torrents = async {
            val imdb = meta.imdb ?: return@async emptyList()
            attemptStream(SOURCE_LOOKUP_MS) { app.catalog.sources(ref, imdb, season, episode, force).rows }.orEmpty()
                .filter { it.stream.directUrl != null || it.isTorrent && app.catalog.rdSignedIn }
                .map { Choice.Torrent(it) }
        }
        val iptv = async { attemptStream(SOURCE_LOOKUP_MS) { app.catalog.iptvSources(meta, season, episode, force = force, pinnedMovie = target.pinnedMovie) }.orEmpty().map { Choice.Own(it) } }
        // Collect local files independently of the optional RD download list, whose API can be slow.
        val nas = if (meta.isSeries && season != null && episode != null) {
            app.catalog.nasShowMatches(meta.name).flatMap { show -> show.seasons[season].orEmpty().filter { it.episode == episode }.map { OwnSource.Nas(it.item) } }
        } else if (!meta.isSeries) app.catalog.nasMovieMatches(meta.name, meta.year).map { OwnSource.Nas(it) } else emptyList()
        val own = async { attemptStream(SOURCE_LOOKUP_MS) { app.catalog.nonIptvSources(meta, season, episode) }.orEmpty().map { Choice.Own(it) } }
        meta to (nas.map { Choice.Own(it) } + iptv.await() + own.await() + torrents.await()).distinctBy { it.id }
    }

    internal fun rankChoices(choices: List<Choice>, best: Boolean, hdOnly: Boolean, requiredRank: Int?,
                             preferredId: String? = null, outcome: (String) -> Int): List<Choice> {
        val eligible = choices.filter { it !is Choice.Torrent || !it.row.rdLikelyBlocked }
            .filter { !hdOnly || best || it.info.resolutionRank in 1..1080 || it is Choice.Own && it.info.resolutionRank == 0 }
        val rank = requiredRank ?: eligible.maxOfOrNull { it.info.resolutionRank }
        val candidates = if (best) eligible.filter { it.info.resolutionRank == rank } else eligible
        val scores = candidates.associateWith { outcome(it.id) }
        if (best) return candidates.sortedWith(compareByDescending<Choice> { scores[it] ?: 0 }
            .thenByDescending { it.id == preferredId }
            .thenByDescending { it is Choice.Own || it is Choice.Torrent && it.row.looksRDCached }
            .thenByDescending { it.info.source == "REMUX" }
            .thenByDescending { it.info.hdr.isNotEmpty() }
            .thenByDescending { it.info.sizeBytes ?: -1L })
        return candidates.sortedWith(compareByDescending<Choice> { scores[it] ?: 0 }
            .thenByDescending { it.id == preferredId }
            .thenByDescending { it is Choice.Own }
            .thenByDescending { it is Choice.Torrent && it.row.looksRDCached }
            .thenByDescending { it.info.resolutionRank == 1080 }
            .thenByDescending { it.info.resolutionRank in 1..1080 }
            .thenBy { it.info.sizeBytes ?: Long.MAX_VALUE })
    }

    suspend fun alternateStreams(app: NASMoviesApp, playback: PlayRequest, force: Boolean = false): List<Choice> {
        val target = requireNotNull(playback.catalogTarget)
        val options = lookup(app, target, force).second.filterNot { choice ->
            choice.id == playback.sourceIdentity || (playback as? PlayRequest.Url)?.url?.let { "direct:$it" in choice.aliases() } == true
        }
        return options.sortedWith(compareByDescending<Choice> { it.info.resolutionRank }
            .thenByDescending { ranking(it.id) }.thenByDescending { it.info.sizeBytes ?: -1L })
    }

    suspend fun switchStream(app: NASMoviesApp, playback: PlayRequest, choice: Choice): PlayRequest {
        val target = requireNotNull(playback.catalogTarget)
        val meta = attemptStream(SOURCE_LOOKUP_MS) { app.catalog.meta(target.ref) }
            ?: StremioMeta(target.ref.id, target.ref.type, target.ref.name, target.ref.poster, year = target.ref.year)
        return request(app, target.ref, meta, target.season, target.episode, choice) { }
            .withTarget(target.copy(requiredResolutionRank = choice.info.resolutionRank.takeIf { app.settings.value.streamBestQualityOnly }), setOf(choice.id))
    }

    suspend fun episodeRequest(app: NASMoviesApp, ref: TitleRef, season: Int?, episode: Int?, progress: (String) -> Unit): PlayRequest =
        streamEpisode(app, StreamTarget(ref, season, episode), emptySet(), progress)

    suspend fun streamEpisode(app: NASMoviesApp, target: StreamTarget, tried: Set<String>, progress: (String) -> Unit,
                              force: Boolean = false, savedPosition: Double? = null, savedFallbackId: String? = null,
                              fromStart: Boolean = false): PlayRequest {
        progress("Finding a playable source…")
        val (meta, choices) = lookup(app, target, force)
        val quality = app.settings.value
        val ranked = rankChoices(choices, quality.streamBestQualityOnly, quality.streamHdOnly, target.requiredResolutionRank, savedFallbackId, ::ranking)
        val selectedTarget = target.copy(requiredResolutionRank = ranked.firstOrNull()?.info?.resolutionRank.takeIf { quality.streamBestQualityOnly })
        val attempts = tried.toMutableSet()
        val candidates = ranked.filterNot { choice -> choice.aliases().any { it in tried } }.take((MAX_AUTO_ATTEMPTS - tried.size).coerceAtLeast(0))
        for (choice in candidates) {
            attempts.add(choice.id)
            progress(if (attempts.size == 1) "Opening the first stream…" else "Trying another stream…")
            val result = attemptStream(SOURCE_OPEN_MS) {
                request(app, target.ref, meta, target.season, target.episode, choice, fromStart, progress)
            }
            if (result != null) return result.withTarget(selectedTarget, attempts.toSet()).let { if (savedPosition != null) it.atPosition(savedPosition) else it }
            recordPlayback(choice.id, false)
        }
        error(if (quality.streamBestQualityOnly) "No stream opened at the selected highest quality. Choose a different quality in Playback settings or a source on the title page."
            else "No compatible stream opened in time.")
    }

    suspend fun continueRequest(app: NASMoviesApp, rid: String, c: ContinueRef, progress: (String) -> Unit): PlayRequest {
        val saved = app.library.resumeFor(rid)
        val start = if (LibraryRepository.shouldOffer(saved)) saved!!.position else 0.0
        val target = StreamTarget(c.ref, c.season, c.episode)
        val hash = c.hash
        val id = c.sourceId ?: hash?.let { sourceId(it, c.fileIdx) } ?: c.fileId?.let { "nas:$it" }
        val quality = app.settings.value
        if (!quality.streamBestQualityOnly && !quality.streamHdOnly) {
            if (hash != null && id != null && ranking(id) >= 0 && app.catalog.rdSignedIn) {
                progress("Opening your saved stream…")
                val playable = attemptStream(SAVED_OPEN_MS) { app.catalog.resolveHash(hash, c.fileIdx, c.season, c.episode, progress) }
                if (playable != null) {
                    val next = attemptStream(2_000L) { app.catalog.meta(c.ref)?.let { nextUp(it, c.ref, c.season, c.episode) } }
                    return PlayRequest.Url(playable.url, c.label, rid, start, next,
                        playable.torrent?.let { NasDownload(it.link, it.unrestricted.filename.ifBlank { c.label }, direct = false) },
                        target = target, triedSources = setOf(id), currentSourceId = id, continueRef = c)
                }
            }
            if (c.directUrl != null && hash == null) {
                val directId = id ?: "direct:${c.directUrl}"
                val next = attemptStream(2_000L) { app.catalog.meta(c.ref)?.let { nextUp(it, c.ref, c.season, c.episode) } }
                return PlayRequest.Url(c.directUrl, c.label, rid, start, next, target = target,
                    triedSources = setOf("direct:${c.directUrl}"), currentSourceId = directId, continueRef = c)
            }
        }
        return streamEpisode(app, target, emptySet(), progress, force = true, savedPosition = start, savedFallbackId = id)
    }

}

internal val PlayRequest.catalogTarget: StreamTarget? get() = when (this) {
    is PlayRequest.File -> target
    is PlayRequest.Url -> target
    is PlayRequest.Live -> null
}
internal val PlayRequest.sourceIdentity: String? get() = when (this) {
    is PlayRequest.File -> currentSourceId
    is PlayRequest.Url -> currentSourceId
    is PlayRequest.Live -> null
}
internal val PlayRequest.sourceAttempts: Set<String> get() = when (this) {
    is PlayRequest.File -> triedSources
    is PlayRequest.Url -> triedSources
    is PlayRequest.Live -> emptySet()
}
internal val PlayRequest.catalogContext: ContinueRef? get() = when (this) {
    is PlayRequest.File -> continueRef
    is PlayRequest.Url -> continueRef
    is PlayRequest.Live -> null
}
internal val PlayRequest.nextCatalogEpisode: NextUp? get() = when (this) {
    is PlayRequest.File -> next
    is PlayRequest.Url -> next
    is PlayRequest.Live -> null
}
internal fun PlayRequest.atPosition(seconds: Double): PlayRequest = when (this) {
    is PlayRequest.File -> copy(startAt = seconds)
    is PlayRequest.Url -> copy(startAt = seconds)
    is PlayRequest.Live -> this
}
private fun PlayRequest.withTarget(value: StreamTarget, tried: Set<String> = sourceAttempts): PlayRequest = when (this) {
    is PlayRequest.File -> copy(target = value, triedSources = tried)
    is PlayRequest.Url -> copy(target = value, triedSources = tried)
    is PlayRequest.Live -> this
}

/** Runs a "resolve then play" job with a progress dialog (Back cancels). */
class StreamLauncher {
    var status by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    internal var job: Job? = null
    internal var generation: Long = 0
    fun cancel() { generation++; job?.cancel(); job = null; status = null }
}

@Composable
fun rememberStreamLauncher(): Pair<StreamLauncher, (suspend ((String) -> Unit) -> PlayRequest) -> Unit> {
    val l = remember { StreamLauncher() }
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val launch: (suspend ((String) -> Unit) -> PlayRequest) -> Unit = { block ->
        l.cancel(); l.error = null; l.status = "Starting…"
        val generation = l.generation
        l.job = scope.launch {
            try {
                val req = withTimeout(60_000) { block { if (l.generation == generation) l.status = it } }
                if (l.generation == generation) { l.status = null; nav.play(req) }
            } catch (e: TimeoutCancellationException) {
                if (l.generation == generation) { l.status = null; l.error = "No stream started in time. Try again." }
            } catch (e: CancellationException) { if (l.generation == generation) l.status = null; throw e }
            catch (e: Exception) { if (l.generation == generation) { l.status = null; l.error = e.message ?: "Couldn't play this." } }
        }
    }
    return l to launch
}

@Composable
fun StreamLauncherHost(l: StreamLauncher) {
    val c = LocalAppColors.current
    l.status?.let { st ->
        AppDialog({ l.cancel() }, "Getting it ready") {
            Text(st, style = MaterialTheme.typography.bodyLarge, color = c.muted)
            val f = remember { FocusRequester() }
            PillButton("Cancel", { l.cancel() }, Modifier.focusRequester(f))
            LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
        }
    }
    l.error?.let { e ->
        AppDialog({ l.error = null }, "Couldn't play") {
            Text(e, style = MaterialTheme.typography.bodyLarge, color = c.muted)
            val f = remember { FocusRequester() }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { PillButton("OK", { l.error = null }, Modifier.focusRequester(f), primary = true) }
            LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
        }
    }
}
