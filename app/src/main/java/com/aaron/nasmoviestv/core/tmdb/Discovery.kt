package com.aaron.nasmoviestv.core.tmdb

import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.stremio.StremioMeta
import com.aaron.nasmoviestv.core.stremio.StremioVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.IOException
import java.util.Locale

data class TmdbDiscoveryQuery(
    val genres: List<String> = emptyList(),
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    val sort: String = "popularity.desc",
    val studios: List<String> = emptyList(),
    val christmas: Boolean = false,
)

data class TmdbDiscoveryPage(val items: List<StremioMeta>, val totalPages: Int)

private fun norm(value: String): String = value.trim().lowercase(Locale.ROOT)
private fun remoteType(type: String) = if (type == "series" || type == "tv") "tv" else "movie"

internal object TmdbDiscovery {
    private val movieGenres = mapOf(
        "Action" to 28, "Adventure" to 12, "Animation" to 16, "Comedy" to 35, "Crime" to 80, "Documentary" to 99,
        "Drama" to 18, "Family" to 10751, "Fantasy" to 14, "History" to 36, "Horror" to 27, "Music" to 10402,
        "Mystery" to 9648, "Romance" to 10749, "Sci-Fi" to 878, "Thriller" to 53, "War" to 10752, "Western" to 37,
    )
    private val tvGenres = mapOf(
        "Action" to 10759, "Adventure" to 10759, "Animation" to 16, "Comedy" to 35, "Crime" to 80, "Documentary" to 99,
        "Drama" to 18, "Family" to 10751, "Fantasy" to 10765, "Mystery" to 9648, "Sci-Fi" to 10765,
        "War" to 10768, "Western" to 37,
    )
    fun genreNames(type: String, ids: List<Int>) = (if (remoteType(type) == "tv") tvGenres else movieGenres).filterValues { it in ids }.keys.toList()

    fun params(type: String, page: Int, q: TmdbDiscoveryQuery): Map<String, String>? {
        val tv = remoteType(type) == "tv"
        val map = (if (tv) tvGenres else movieGenres).mapKeys { norm(it.key) }
        val genres = q.genres.mapNotNull { map[norm(it)] }.distinct()
        if (q.genres.isNotEmpty() && genres.isEmpty()) return null
        if (q.yearFrom != null && q.yearTo != null && q.yearFrom > q.yearTo) return null
        val date = if (tv) "first_air_date" else "primary_release_date"
        return buildMap {
            put("include_adult", "false")
            put("language", "en-US")
            put("page", page.coerceIn(1, 500).toString())
            put("sort_by", when (norm(q.sort)) {
                "year_new", "recent", "primary_release_date.desc", "first_air_date.desc", "release_date.desc" -> "$date.desc"
                "year_old", "primary_release_date.asc", "first_air_date.asc", "release_date.asc" -> "$date.asc"
                "rating", "vote_average.desc" -> "vote_average.desc"
                "title_az", "title.asc", "name.asc", "original_title.asc" -> if (tv) "name.asc" else "title.asc"
                "title_za", "title.desc", "name.desc", "original_title.desc" -> if (tv) "name.desc" else "title.desc"
                else -> "popularity.desc"
            })
            if (get("sort_by") == "vote_average.desc") put("vote_count.gte", "10")
            q.yearFrom?.takeIf { it in 1000..9999 }?.let { put("$date.gte", "$it-01-01") }
            q.yearTo?.takeIf { it in 1000..9999 }?.let { put("$date.lte", "$it-12-31") }
            if (genres.isNotEmpty()) put("with_genres", genres.joinToString("|"))
        }
    }

    // Verified against TMDB's official 2026-12-09 production_company_ids and keyword_ids exports.
    val companies = mapOf(
        "disney" to listOf(2, 6125, 158526, 670, 3475, 241784),
        "pixar" to listOf(3),
        "marvel" to listOf(420, 38679, 13252, 7505),
        "dc" to listOf(184898, 9993, 10576, 128064),
    )
    const val CHRISTMAS = 207317
    const val STAR_WARS = 379196

    @Serializable data class Genre(val name: String)
    @Serializable data class ExternalIds(@SerialName("imdb_id") val imdb: String? = null)
    @Serializable data class Cast(val name: String)
    @Serializable data class Credits(val cast: List<Cast> = emptyList())
    @Serializable data class Video(val site: String? = null, val type: String? = null, val key: String? = null)
    @Serializable data class Videos(val results: List<Video> = emptyList())
    @Serializable data class SeasonRef(@SerialName("season_number") val num: Int, @SerialName("episode_count") val episodes: Int = 0)

    @Serializable data class Item(
        val id: Int, val title: String? = null, val name: String? = null, val overview: String? = null,
        @SerialName("poster_path") val poster: String? = null, @SerialName("backdrop_path") val backdrop: String? = null,
        @SerialName("release_date") val release: String? = null, @SerialName("first_air_date") val air: String? = null,
        @SerialName("vote_average") val vote: Double? = null, val popularity: Double? = null,
        @SerialName("genre_ids") val genreIds: List<Int> = emptyList(), val genres: List<Genre> = emptyList(),
        val runtime: Int? = null, @SerialName("episode_run_time") val episodeRuntime: List<Int> = emptyList(),
        val credits: Credits? = null, val videos: Videos? = null, val seasons: List<SeasonRef> = emptyList(),
        @SerialName("external_ids") val external: ExternalIds? = null, @SerialName("imdb_id") val imdb: String? = null,
    ) {
        fun meta(type: String, episodes: List<StremioVideo> = emptyList()): StremioMeta? {
            val label = (title ?: name)?.takeIf { it.isNotBlank() } ?: return null
            return StremioMeta(
                id = "tmdb:$id", type = if (remoteType(type) == "tv") "series" else "movie", name = label,
                poster = poster?.let { Tmdb.image(it, "w342") }, background = backdrop?.let { Tmdb.image(it, "w780") },
                description = overview, year = (release ?: air)?.take(4)?.toIntOrNull(), imdbRating = vote?.takeIf { it > 0 },
                genres = genres.map { it.name }.ifEmpty { genreNames(type, genreIds) }, cast = credits?.cast.orEmpty().take(8).map { it.name },
                runtime = (runtime ?: episodeRuntime.firstOrNull())?.let { "$it min" }, popularity = popularity,
                trailers = videos?.results.orEmpty().filter { it.site == "YouTube" && it.type == "Trailer" }.mapNotNull { it.key }.distinct().take(5),
                videos = episodes, imdbId = (external?.imdb ?: imdb)?.takeIf { Regex("""tt\d+""").matches(it) },
            )
        }
    }

    @Serializable data class Results(val results: List<Item> = emptyList(), @SerialName("total_pages") val totalPages: Int = 0)
}

/** Paginated title discovery. Studios match production companies, not watch-provider subscriptions. */
suspend fun TmdbClient.discover(type: String, page: Int, query: TmdbDiscoveryQuery): TmdbDiscoveryPage = coroutineScope {
    val media = remoteType(type)
    val common = TmdbDiscovery.params(media, page, query) ?: return@coroutineScope TmdbDiscoveryPage(emptyList(), 0)
    val studios = query.studios.map(::norm).distinct()
    val companyIds = studios.flatMap { TmdbDiscovery.companies[it].orEmpty() }.distinct()
    val starWars = "star wars" in studios
    val holiday = TmdbDiscovery.CHRISTMAS.takeIf { query.christmas }
    val base = if (holiday == null) common else common + ("with_keywords" to "$holiday")
    val variants = if (studios.isEmpty()) listOf(base) else buildList {
        if (companyIds.isNotEmpty()) add(base + ("with_companies" to companyIds.joinToString("|")))
        if (starWars) add(base + ("with_keywords" to listOfNotNull(holiday, TmdbDiscovery.STAR_WARS).joinToString(",")))
    }
    val branches = variants.map { params -> async {
        AppJson.decodeFromString(TmdbDiscovery.Results.serializer(), get("/discover/$media", params))
    } }.awaitAll()
    val items = branches.flatMap { result -> result.results.mapNotNull { it.meta(media) } }.distinctBy { it.id }
    TmdbDiscoveryPage(items, branches.maxOfOrNull { it.totalPages }?.coerceIn(0, 500) ?: 0)
}

/** The IMDb external ID allows the existing Cinemeta details path to enrich all TV seasons. */
suspend fun TmdbClient.discoveredMeta(type: String, id: Int): StremioMeta = coroutineScope {
    require(id > 0)
    val media = remoteType(type)
    val item = AppJson.decodeFromString(TmdbDiscovery.Item.serializer(),
        get("/$media/$id", mapOf("append_to_response" to "external_ids,credits,videos", "language" to "en-US")))
    val basic = item.meta(media) ?: throw IOException("TMDB returned title details without a name.")
    if (media != "tv") return@coroutineScope basic
    // A bounded fallback with real S/E numbers. When IMDb is available the caller can prefer Cinemeta's comprehensive episodes.
    val seasons = item.seasons.filter { it.num > 0 && it.episodes > 0 }.sortedBy { it.num }.take(if (basic.imdb != null) 1 else 4)
    val episodes = seasons.map { ref -> async {
        try { season(id, ref.num) }
        catch (e: CancellationException) { throw e }
        catch (_: IOException) { emptyList<TmdbEpisode>() }
    } }.awaitAll().flatten().map {
        StremioVideo("${basic.imdb ?: basic.id}:${it.season}:${it.episode}", it.name, it.season, it.episode, it.overview, it.stillUrl)
    }
    basic.copy(videos = episodes)
}
