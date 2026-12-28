package com.aaron.nasmoviestv.repo

import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.TextNorm
import com.aaron.nasmoviestv.core.TitleCleaner
import com.aaron.nasmoviestv.core.TvShow
import com.aaron.nasmoviestv.core.VideoFiles
import com.aaron.nasmoviestv.core.livetv.PlaylistSource
import com.aaron.nasmoviestv.core.livetv.HttpFetcher
import com.aaron.nasmoviestv.core.livetv.VodEpisode
import com.aaron.nasmoviestv.core.livetv.VodMovie
import com.aaron.nasmoviestv.core.livetv.VodSeries
import com.aaron.nasmoviestv.core.livetv.XtreamVodParsing
import com.aaron.nasmoviestv.core.livetv.movieURL
import com.aaron.nasmoviestv.core.livetv.seriesURL
import com.aaron.nasmoviestv.core.realdebrid.RdDownload
import com.aaron.nasmoviestv.core.realdebrid.RdTorrentResolver
import com.aaron.nasmoviestv.core.realdebrid.RealDebridClient
import com.aaron.nasmoviestv.core.sports.FavoriteTeam
import com.aaron.nasmoviestv.core.stremio.AddonUrl
import com.aaron.nasmoviestv.core.stremio.BuiltInAddons
import com.aaron.nasmoviestv.core.stremio.SourceRow
import com.aaron.nasmoviestv.core.stremio.StremioClient
import com.aaron.nasmoviestv.core.stremio.StremioMeta
import com.aaron.nasmoviestv.core.stremio.StremioVideo
import com.aaron.nasmoviestv.core.stremio.searchSources
import com.aaron.nasmoviestv.core.tmdb.TmdbClient
import com.aaron.nasmoviestv.core.tmdb.TmdbDiscoveryQuery
import com.aaron.nasmoviestv.core.tmdb.discover
import com.aaron.nasmoviestv.core.tmdb.discoveredMeta
import com.aaron.nasmoviestv.data.CatalogBrowsePrefs
import com.aaron.nasmoviestv.data.CatalogSort
import com.aaron.nasmoviestv.data.SecureStore
import com.aaron.nasmoviestv.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient

/** A movie or show in the unified catalog (Stremio-style ids: "tt0111161"). */
@Serializable
data class TitleRef(val type: String, val id: String, val name: String, val poster: String? = null, val year: Int? = null) {
    val isSeries get() = type == "series"
    val key get() = "$type:$id"
    val localLibraryId: String? get() = id.takeIf { it.startsWith("sable-library:") }?.removePrefix("sable-library:")
    companion object {
        fun of(m: StremioMeta) = TitleRef(m.type, m.id, m.name, m.poster, m.year)
        fun local(type: String, id: String, name: String, year: Int? = null) =
            TitleRef(type, "sable-library:$id", name, year = year)
    }
}

/** How to start a streamed title again from Continue Watching. */
@Serializable
data class ContinueRef(
    val ref: TitleRef, val label: String, val season: Int? = null, val episode: Int? = null,
    val hash: String? = null, val fileIdx: Int? = null, val directUrl: String? = null, val updated: Long = 0,
    val artwork: String? = null, val resolutionRank: Int? = null, val fileId: String? = null, val sourceId: String? = null,
)

/** Reconstruct an older streamed bookmark whose source hint was evicted. */
internal fun restoreContinueRef(resume: com.aaron.nasmoviestv.data.db.ResumeEntity): ContinueRef? {
    val match = Regex("""title:(tt[0-9]+|tmdb:[0-9]+)(?::([0-9]+):([0-9]+))?""").matchEntire(resume.id) ?: return null
    val (id, seasonText, episodeText) = match.destructured
    if (seasonText.isEmpty()) return ContinueRef(TitleRef("movie", id, resume.title), resume.title)
    val season = seasonText.toIntOrNull() ?: return null
    val episode = episodeText.toIntOrNull() ?: return null
    val show = resume.title.substringBefore(" · S${season}E$episode")
    return ContinueRef(TitleRef("series", id, show), resume.title, season, episode)
}

@Serializable
data class SportsSettings(
    /** IPTV category names that feed the Sports tab. */
    val categories: List<String> = emptyList(),
    val hidden: List<String> = emptyList(),
    val added: List<String> = emptyList(),
    val favoriteTeams: List<FavoriteTeam> = emptyList(),
    /** Independent Sports channel stars, keyed by the Sports Channels ID or league enum name. */
    val favoriteChannelsByCategory: Map<String, List<String>> = emptyMap(),
    val leagueChannels: Map<String, LeagueChannelSelection> = emptyMap(),
    val autoTeams: Set<String> = emptySet(),
)

@Serializable
data class LeagueChannelSelection(
    /** null preserves automatically discovered games; an empty manual list is intentional. */
    val categories: Set<String>? = null,
    val removedChannelKeys: Set<String> = emptySet(),
) {
    @kotlinx.serialization.Transient
    private val normalizedCategories = categories?.mapTo(HashSet(), ::categoryKey)
    fun includes(group: String?) = group != null && normalizedCategories?.contains(categoryKey(group)) == true
    fun allows(channel: com.aaron.nasmoviestv.core.livetv.LiveChannel, automatic: Boolean) =
        channel.key !in removedChannelKeys && if (categories == null) automatic else includes(channel.group)

    fun toggleCategory(name: String): LeagueChannelSelection {
        val current = categories.orEmpty()
        val match = current.firstOrNull { categoryKey(it) == categoryKey(name) }
        return copy(categories = if (match == null) current + name else current - match)
    }

    companion object {
        fun categoryKey(name: String) = name.trim().lowercase(java.util.Locale.ROOT)
    }
}

data class CatalogRow(val title: String, val items: List<StremioMeta>)

/** A play option found in the user's own libraries for a title. */
sealed interface OwnSource {
    val label: String
    data class Nas(val item: LibraryItem) : OwnSource { override val label get() = "NAS · ${item.fileName}" }
    data class Vod(val movie: VodMovie, val url: String) : OwnSource { override val label get() = "IPTV VOD · ${movie.name}" }
    data class VodEp(val series: VodSeries, val ep: VodEpisode, val url: String) : OwnSource { override val label get() = "IPTV · ${series.name} S${ep.season}E${ep.episode}" }
    data class Rd(val d: RdDownload) : OwnSource { override val label get() = "Real-Debrid · ${d.filename}" }
}

/**
 * Movies & TV for Sable: built-in Cinemeta metadata (or an optional add-on link such as AIOMetadata),
 * the built-in Torrentio source resolved through Real-Debrid, plus the NAS library, Xtream VOD and RD files.
 */
class CatalogRepository(
    private val settings: SettingsStore,
    private val secure: SecureStore,
    private val http: OkHttpClient,
    private val rd: () -> RealDebridClient,
    private val library: LibraryRepository,
    private val liveTv: LiveTvRepository,
    private val vodDirectory: File,
) {
    val stremio = StremioClient(http)
    private val fetcher = HttpFetcher(http)
    private val cache = LinkedHashMap<String, Pair<Long, Any>>(64, 0.75f, true)
    private val movieCache = VodSnapshotCache(vodDirectory, ListSerializer(VodMovie.serializer()))
    private val seriesCache = VodSnapshotCache(vodDirectory, ListSerializer(VodSeries.serializer()))
    private val episodeCache = VodSnapshotCache(vodDirectory, ListSerializer(VodEpisode.serializer()), ttlMs = 30 * 60_000L, memoryLimit = 28)
    private val providerSlots = Semaphore(4)
    private val movieIndexes = LinkedHashMap<String, Pair<List<VodMovie>, VodTitleMatch.Index>>(8, .75f, true)
    private fun movieIndex(id: String, list: List<VodMovie>): VodTitleMatch.Index {
        synchronized(movieIndexes) { movieIndexes[id]?.takeIf { it.first === list }?.let { return it.second } }
        val index = VodTitleMatch.Index(list)
        synchronized(movieIndexes) {
            movieIndexes[id] = list to index
            if (movieIndexes.size > 8) movieIndexes.remove(movieIndexes.keys.first())
        }
        return index
    }

    companion object {
        const val RD_API_TOKEN = "rd-api-token"
        private val vodGroup = Regex("""(^|[^a-z])(vod|movies?|films?)([^a-z]|$)""", RegexOption.IGNORE_CASE)
        private const val TTL = 30 * 60_000L
        fun matches(a: String, b: String) = TextNorm.normalize(a) == TextNorm.normalize(b)
        fun fuzzy(a: String, b: String) = TextNorm.fuzzyMatch(a, b)
        fun yearOk(a: Int?, b: Int?) = a == null || b == null || kotlin.math.abs(a - b) <= 1
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> cached(key: String, ttl: Long = TTL, force: Boolean = false, f: suspend () -> T): T {
        if (!force) synchronized(cache) { cache[key]?.let { (t, v) -> if (System.currentTimeMillis() - t < ttl) return v as T } }
        val v = f()
        synchronized(cache) {
            cache[key] = System.currentTimeMillis() to v
            if (cache.size > 96) cache.remove(cache.keys.first())
        }
        return v
    }

    // ---- Metadata ----
    private fun metaAddon(): Pair<String, String?> = settings.value.metadataAddonUrl?.takeIf { it.isNotBlank() }?.let { AddonUrl.parse(it) } ?: (BuiltInAddons.METADATA to null)
    val metadataName: String get() = if (settings.value.metadataAddonUrl.isNullOrBlank()) "Cinemeta (built in)" else "Custom metadata link"

    suspend fun rows(type: String): List<CatalogRow> = cached("rows|$type|${settings.value.metadataAddonUrl}") {
        val (base, q) = metaAddon()
        val cats: List<Pair<String, String>> = if (base == BuiltInAddons.METADATA) listOf("top" to "Popular", "imdbRating" to "Top rated")
        else runCatching { stremio.manifestCatalogs(base, q).filter { it.type == type && !it.needsExtra }.take(4).map { it.id to it.name } }.getOrDefault(emptyList())
            .ifEmpty { return@cached rowsFrom(BuiltInAddons.METADATA, null, type, listOf("top" to "Popular", "imdbRating" to "Top rated")) }
        rowsFrom(base, q, type, cats)
    }

    private suspend fun rowsFrom(base: String, q: String?, type: String, cats: List<Pair<String, String>>): List<CatalogRow> = coroutineScope {
        cats.map { (id, name) -> async { runCatching { CatalogRow(name, stremio.catalog(base, type, id, q)) }.getOrNull() } }.awaitAll().filterNotNull().filter { it.items.isNotEmpty() }
    }

    suspend fun popular(type: String): List<StremioMeta> = rows(type).firstOrNull()?.items.orEmpty()

    suspend fun search(type: String, query: String): List<StremioMeta> = cached("search|$type|$query") {
        val (base, q) = metaAddon()
        runCatching { stremio.catalog(base, type, if (base == BuiltInAddons.METADATA) "top" else stremio.manifestCatalogs(base, q).first { it.type == type }.id, q, search = query) }
            .getOrElse { stremio.catalog(BuiltInAddons.METADATA, type, "top", search = query) }
    }

    private fun tmdbDiscoveryKey(): String? =
        if (!settings.value.tmdbEnabled) null else secure.get(SecureStore.TMDB_KEY)?.trim()?.takeIf { it.isNotEmpty() }

    fun discoveryUsesTmdb(): Boolean = tmdbDiscoveryKey() != null

    data class DiscoveryPage(val titles: List<StremioMeta>, val hasMore: Boolean, val provider: String)

    /** Discover beyond the featured rails. Optional TMDB credentials are read only from the existing secure store. */
    suspend fun discover(type: String, page: Int, prefs: CatalogBrowsePrefs): DiscoveryPage {
        val key = tmdbDiscoveryKey()
        val themed = prefs.christmas || prefs.studios.isNotEmpty()
        // Do not persist a secret or use it in an observable cache key.
        val cacheKey = "discover|${if (key != null) "tmdb" else "cinemeta"}|$type|$page|${prefs.copy(sources = emptyList(), watch = com.aaron.nasmoviestv.data.WatchFilter.ALL)}"
        return cached(cacheKey, 10 * 60_000L, force = key != null) {
            if (key != null) {
                val lower = listOfNotNull(prefs.yearFrom, prefs.decades.minOrNull()).maxOrNull()
                val upper = listOfNotNull(prefs.yearTo, prefs.decades.maxOrNull()?.plus(9)).minOrNull()
                if (lower != null && upper != null && lower > upper) return@cached DiscoveryPage(emptyList(), false, "TMDB")
                val sort = when (prefs.sort) {
                    CatalogSort.RECENT, CatalogSort.YEAR_NEW -> if (type == "series") "first_air_date.desc" else "primary_release_date.desc"
                    CatalogSort.YEAR_OLD -> if (type == "series") "first_air_date.asc" else "primary_release_date.asc"
                    CatalogSort.TITLE_AZ -> if (type == "series") "name.asc" else "title.asc"
                    CatalogSort.TITLE_ZA -> if (type == "series") "name.desc" else "title.desc"
                    CatalogSort.RATING -> "vote_average.desc"
                    else -> "popularity.desc"
                }
                val result = TmdbClient(key, http).discover(type, page, TmdbDiscoveryQuery(
                    genres = prefs.genres, yearFrom = lower, yearTo = upper, sort = sort, studios = prefs.studios, christmas = prefs.christmas,
                ))
                return@cached DiscoveryPage(result.items, page < minOf(result.totalPages, 500), "TMDB")
            }
            if (themed) {
                val picks = DiscoveryPicks.match(type, prefs.studios, prefs.christmas)
                return@cached DiscoveryPage(if (page == 1) picks else emptyList(), false, "Starter collections")
            }
            val genres = prefs.genres.takeIf { it.size in 1..3 }.orEmpty()
            val catalog = if (prefs.sort == CatalogSort.RATING && genres.isEmpty()) "imdbRating" else "top"
            val branches = genres.ifEmpty { listOf("") }
            val pageSize = 50
            val buckets = coroutineScope {
                branches.map { genre -> async {
                    stremio.catalog(BuiltInAddons.METADATA, type, catalog, genre = genre.ifBlank { null },
                        skip = (page - 1) * pageSize).map { m ->
                        // Some add-on catalog rows omit both type and genres despite a genre-scoped request.
                        m.copy(type = type, genres = if (genre.isNotBlank() && m.genres.isEmpty()) listOf(genre) else m.genres, description = null, cast = emptyList(), videos = emptyList(), trailers = emptyList())
                    }
                } }.awaitAll()
            }
            DiscoveryPage(buckets.flatten().distinctBy { it.id }, buckets.any { it.size >= pageSize } && page < 300, "Cinemeta")
        }
    }

    private suspend fun localSearchSeriesMeta(ref: TitleRef): StremioMeta = coroutineScope {
        val nas = async {
            nasShowMatches(ref.name).filter {
                val clean = TitleCleaner.clean(it.name)
                matches(clean.title, ref.name) && (clean.year == null || ref.year == null || clean.year == ref.year)
            }.flatMap { show ->
                show.seasons.values.flatten().mapNotNull { e ->
                    e.episode?.let { StremioVideo(e.item.id, e.title, e.season, it) }
                }
            }
        }
        val iptv = async {
            val matches = vodSeries(cachedOnly = true).filter {
                "${it.playlistId}:${it.seriesId}" == ref.id.removePrefix("sable-vods:") ||
                    (matches(it.cleaned.title, ref.name) && (it.cleaned.year == null || ref.year == null || it.cleaned.year == ref.year))
            }.take(4)
            matches.map { series -> async {
                try {
                    vodEpisodes(series).map { e -> StremioVideo(e.id, e.title, e.season, e.episode, e.plot, e.image) }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { emptyList() }
            } }.awaitAll().flatten()
        }
        val videos = (nas.await() + iptv.await()).distinctBy { it.season to it.episode }
            .sortedWith(compareBy({ it.season }, { it.episode }))
        StremioMeta(ref.id, ref.type, ref.name, ref.poster, year = ref.year, videos = videos)
    }

    suspend fun meta(ref: TitleRef): StremioMeta? = cached("meta|${ref.key}|${settings.value.metadataAddonUrl}",
        ttl = if (ref.id.startsWith("sable-")) 60_000L else TTL) {
        if (ref.id.startsWith("sable-")) {
            if (ref.isSeries) return@cached localSearchSeriesMeta(ref)
            return@cached StremioMeta(ref.id, ref.type, ref.name, ref.poster, year = ref.year)
        }
        val tmdbId = ref.id.takeIf { it.startsWith("tmdb:") }?.substringAfter(':')?.toIntOrNull()
        if (tmdbId != null) {
            val result = tmdbDiscoveryKey()?.let { key ->
                try { TmdbClient(key, http).discoveredMeta(ref.type, tmdbId) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            // A TMDB result with an IMDb cross-reference can still use configured Cinemeta/add-on sources.
            val fromImdb = result?.imdb?.let { id ->
                val (base, q) = metaAddon()
                try { stremio.meta(base, ref.type, id, q) ?: stremio.meta(BuiltInAddons.METADATA, ref.type, id) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            return@cached fromImdb?.copy(id = ref.id, type = ref.type, imdbId = result?.imdb)
                ?: result ?: StremioMeta(ref.id, ref.type, ref.name, ref.poster, year = ref.year)
        }
        val (base, q) = metaAddon()
        runCatching { stremio.meta(base, ref.type, ref.id, q) }.getOrNull()
            ?: runCatching { stremio.meta(BuiltInAddons.METADATA, ref.type, ref.id) }.getOrNull()
            ?: StremioMeta(id = ref.id, type = ref.type, name = ref.name, poster = ref.poster, year = ref.year)
    }

    /** Best-effort Cinemeta lookup for a NAS/VOD title (for artwork and torrent sources). */
    suspend fun lookup(type: String, name: String, year: Int?): StremioMeta? = runCatching {
        search(type, name).firstOrNull { matches(it.name, name) && yearOk(it.year, year) }
            ?: search(type, name).firstOrNull { fuzzy(it.name, name) && yearOk(it.year, year) }
            ?: search(type, name).firstOrNull { matches(it.name, name) }
            ?: search(type, name).firstOrNull { fuzzy(it.name, name) }
    }.getOrNull()

    // ---- Torrent / stream sources ----
    var rdApiToken: String?
        get() = secure.get(RD_API_TOKEN)?.takeIf { it.isNotBlank() }
        set(v) = secure.set(RD_API_TOKEN, v?.trim()?.ifEmpty { null })

    fun sourceAddons(): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        if (settings.value.builtInTorrentsEnabled) out += "Torrentio" to (rdApiToken?.let { BuiltInAddons.torrentioWithRealDebrid(it) } ?: BuiltInAddons.TORRENTIO)
        settings.value.torrentAddonUrl?.takeIf { it.isNotBlank() }?.let { url -> val (b, q) = AddonUrl.parse(url); out += "Custom source" to (b + (q?.let { "?$it" } ?: "")) }
        return out
    }

    data class Sources(val rows: List<SourceRow>, val errors: List<String>)
    suspend fun sources(ref: TitleRef, imdb: String, season: Int?, episode: Int?, force: Boolean = false): Sources {
        val streamId = if (ref.isSeries && season != null && episode != null) "$imdb:$season:$episode" else imdb
        return cached("src|${ref.type}|$streamId|${sourceAddons().hashCode()}", 20 * 60_000L, force) {
            val (rows, errs) = withContext(Dispatchers.Default) { searchSources(stremio, sourceAddons().map { (n, u) -> n to u.substringBefore('?') }, if (ref.isSeries) "series" else "movie", streamId) }
            Sources(rows, errs)
        }
    }

    val rdSignedIn get() = rd().auth != null

    /** A playable URL for a source row: direct links as-is; torrents through the user's Real-Debrid account. */
    data class PlayableSource(val url: String, val torrent: com.aaron.nasmoviestv.core.realdebrid.RdResolved? = null)

    suspend fun resolve(row: SourceRow, season: Int?, episode: Int?, progress: (String) -> Unit): PlayableSource {
        row.stream.directUrl?.let { return PlayableSource(it) }
        val hash = row.stream.torrentHash ?: error("This source has no link.")
        if (!rdSignedIn) throw IllegalStateException("Sign in to Real-Debrid in Settings to play torrent sources.")
        return resolveHash(hash, row.stream.fileIdx, season, episode, progress)
    }

    suspend fun resolveHash(hash: String, fileIdx: Int?, season: Int?, episode: Int?, progress: (String) -> Unit): PlayableSource {
        val torrent = RdTorrentResolver(rd()).resolve(hash, fileIdx, season, episode, progress)
        return PlayableSource(torrent.unrestricted.download, torrent)
    }

    // ---- The user's own libraries ----
    fun nasMovieMatches(name: String, year: Int?): List<LibraryItem> {
        val all = library.movies.value.filter { yearOk(it.year, year) }
        val exact = all.filter { matches(it.cleaned.title, name) }
        return exact.ifEmpty { all.filter { fuzzy(it.cleaned.title, name) } }
    }
    fun nasShowMatch(name: String): TvShow? = nasShowMatches(name).firstOrNull()
    fun nasShowMatches(name: String): List<TvShow> {
        val all = library.shows.value
        val exact = all.filter { matches(it.name, name) }
        return exact.ifEmpty { all.filter { fuzzy(it.name, name) } }
    }

    private fun vodKey(action: String, p: com.aaron.nasmoviestv.core.livetv.ResolvedPlaylist, variant: String = ""): String? {
        val acct = p.xtreamAccount ?: return null
        return VodSnapshotCache.key(action, p.source.id, acct.server, acct.username, acct.password, p.source.userAgent.orEmpty(), variant)
    }

    private suspend fun <T: Any> vodBatch(
        action: String, cache: VodSnapshotCache<List<T>>, force: Boolean, cachedOnly: Boolean, parse: (InputStream, String, () -> Unit) -> List<T>,
    ): List<Pair<String, List<T>>> = withContext(Dispatchers.IO) {
        coroutineScope {
            liveTv.resolvedXtream().map { p ->
                async {
                    val acct = p.xtreamAccount ?: return@async null
                    val key = vodKey(action, p) ?: return@async null
                    val items = if (cachedOnly) cache.read(key) else cache.refresh(key, force) {
                        providerSlots.withPermit {
                            val work = coroutineContext
                            val (input, close) = fetcher.withUserAgent(p.source.userAgent).open(acct.apiURL(action))
                            try { parse(input, p.source.id) { work.ensureActive() }.takeIf { it.isNotEmpty() } }
                            finally { close() }
                        }
                    }
                    items?.let { p.source.id to it }
                }
            }.awaitAll().filterNotNull()
        }
    }

    suspend fun vodMovies(force: Boolean = false, cachedOnly: Boolean = false): List<VodMovie> =
        vodBatch("get_vod_streams", movieCache, force, cachedOnly, XtreamVodParsing::movies).flatMap { it.second }
    suspend fun vodSeries(force: Boolean = false, cachedOnly: Boolean = false): List<VodSeries> =
        vodBatch("get_series", seriesCache, force, cachedOnly, XtreamVodParsing::series).flatMap { it.second }

    suspend fun warmVod() = coroutineScope {
        withContext(Dispatchers.IO) { VodSnapshotCache.sweep(vodDirectory) }
        val movies = async {
            vodBatch("get_vod_streams", movieCache, false, true, XtreamVodParsing::movies).forEach { (id, list) -> movieIndex(id, list) }
            vodBatch("get_vod_streams", movieCache, false, false, XtreamVodParsing::movies).forEach { (id, list) -> movieIndex(id, list) }
        }
        val series = async { vodSeries() }
        movies.await()
        series.await()
        Unit
    }

    private fun account(playlistId: String) = liveTv.resolvedXtream().firstOrNull { it.source.id == playlistId }?.let { it.xtreamAccount?.let { a -> a to it.source.userAgent } }
    fun vodUrl(m: VodMovie): String? = account(m.playlistId)?.first?.movieURL(m.streamId, m.ext)
    suspend fun vodEpisodes(s: VodSeries, force: Boolean = false, cachedOnly: Boolean = false): List<VodEpisode> =
        withContext(Dispatchers.IO) {
            val p = liveTv.resolvedXtream().firstOrNull { it.source.id == s.playlistId } ?: return@withContext emptyList()
            val a = p.xtreamAccount ?: return@withContext emptyList()
            val key = vodKey("get_series_info", p, s.seriesId) ?: return@withContext emptyList()
            if (cachedOnly) return@withContext episodeCache.read(key).orEmpty()
            episodeCache.refresh(key, force) {
                providerSlots.withPermit {
                    XtreamVodParsing.episodes(fetcher.withUserAgent(p.source.userAgent).text(a.apiURL("get_series_info") + "&series_id=${s.seriesId}"))
                        .takeIf { it.isNotEmpty() }
                }
            }.orEmpty()
        }
    fun vodEpisodeUrl(s: VodSeries, e: VodEpisode): String? = account(s.playlistId)?.first?.seriesURL(e.id, e.ext)

    suspend fun iptvSources(meta: StremioMeta, season: Int?, episode: Int?, force: Boolean = false, pinnedMovie: Pair<String, String>? = null, cachedOnly: Boolean = false): List<OwnSource> =
        withContext(Dispatchers.IO) {
            if (!meta.isSeries) {
                val accounts = liveTv.resolvedXtream().associate { it.source.id to it.xtreamAccount }
                val m3uIds = settings.value.playlists.filter { it.enabled && it.kind != PlaylistSource.Kind.XTREAM }.map { it.id }.toSet()
                val direct = liveTv.channels.value.asSequence().filter { it.playlistID in m3uIds }.filter { ch ->
                    val path = ch.streamURL.substringBefore('?').substringBefore('#').substringAfter("://").substringAfter('/')
                    val isMovieGroup = ch.group?.let { vodGroup.containsMatchIn(it) } == true
                    path.startsWith("movie/", ignoreCase = true) || (isMovieGroup && VideoFiles.isVideo(path.substringAfterLast('/')))
                }.associateBy { it.playlistID to it.key }
                val imported = direct.values.map { ch ->
                    VodMovie(ch.playlistID, ch.key, ch.name, ch.logo, null, null, "mp4", null, null)
                }
                val movieMatches = vodBatch("get_vod_streams", movieCache, force, cachedOnly, XtreamVodParsing::movies)
                    .flatMap { (id, list) -> movieIndex(id, list).matches(meta.name, meta.year, pinnedMovie) }
                (movieMatches + VodTitleMatch.movies(imported, meta.name, meta.year, pinnedMovie))
                    .sortedBy { if ((it.playlistId to it.streamId) == pinnedMovie) 0 else 1 }.mapNotNull { m ->
                    (direct[m.playlistId to m.streamId]?.streamURL ?: accounts[m.playlistId]?.movieURL(m.streamId, m.ext))
                        ?.let { OwnSource.Vod(m, it) }
                }.distinctBy { it.url }
            } else if (season != null && episode != null) {
                vodSeries(force, cachedOnly).filter { fuzzy(it.cleaned.title, meta.name) && yearOk(it.cleaned.year, meta.year) }
                    .distinctBy { it.playlistId to it.seriesId }.take(4).flatMap { s ->
                        val eps = try { vodEpisodes(s, force, cachedOnly) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { emptyList() }
                        eps.filter { it.season == season && it.episode == episode }
                            .distinctBy { it.id }.mapNotNull { e -> vodEpisodeUrl(s, e)?.let { OwnSource.VodEp(s, e, it) } }
                    }
            } else emptyList()
        }

    suspend fun rdDownloads(): List<RdDownload> = if (!rdSignedIn) emptyList() else cached("rd-downloads", 5 * 60_000L) { runCatching { rd().downloads() }.getOrDefault(emptyList()) }

    suspend fun ownSources(meta: StremioMeta, season: Int?, episode: Int?): List<OwnSource> = coroutineScope {
        val other = async { nonIptvSources(meta, season, episode) }
        iptvSources(meta, season, episode) + other.await()
    }

    /** Keep slow external library lookups independent of displaying an IPTV match. */
    suspend fun nonIptvSources(meta: StremioMeta, season: Int?, episode: Int?): List<OwnSource> = withContext(Dispatchers.IO) {
        val out = mutableListOf<OwnSource>()
        if (!meta.isSeries) {
            nasMovieMatches(meta.name, meta.year).forEach { out += OwnSource.Nas(it) }
            rdDownloads().filter { TitleCleaner.clean(it.filename).let { c -> fuzzy(c.title, meta.name) && yearOk(c.year, meta.year) } }.forEach { out += OwnSource.Rd(it) }
        } else if (season != null && episode != null) {
            nasShowMatches(meta.name).forEach { show ->
                show.seasons[season]?.filter { it.episode == episode }?.forEach { out += OwnSource.Nas(it.item) }
            }
            val tag = "S%02dE%02d".format(season, episode)
            rdDownloads().filter { fuzzy(TitleCleaner.clean(it.filename).title, meta.name) && it.filename.uppercase().contains(tag) }.forEach { out += OwnSource.Rd(it) }
        }
        out
    }

    // ---- Favorites & Continue Watching ----
    fun isFavorite(ref: TitleRef) = settings.value.favoriteTitles.any { it.key == ref.key }
    fun toggleFavorite(ref: TitleRef) = settings.update { s ->
        s.copy(favoriteTitles = if (s.favoriteTitles.any { it.key == ref.key }) s.favoriteTitles.filter { it.key != ref.key } else listOf(ref) + s.favoriteTitles)
    }
    fun rememberContinue(resumeId: String, c: ContinueRef) = settings.update { s ->
        s.copy(continueRefs = s.continueRefs + (resumeId to c.copy(updated = System.currentTimeMillis())))
    }
}
