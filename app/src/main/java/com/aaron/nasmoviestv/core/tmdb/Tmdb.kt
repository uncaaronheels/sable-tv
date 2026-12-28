package com.aaron.nasmoviestv.core.tmdb

import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.TextNorm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * TMDB metadata (optional; the user pastes their own key — v3 "API Key" or v4 "Read Access Token").
 * "This product uses the TMDB API but is not endorsed or certified by TMDB."
 */
@Serializable
data class TmdbMeta(
    val id: Int,
    val mediaType: String,             // "movie" | "tv"
    val title: String,
    val year: Int? = null,
    val overview: String = "",
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val rating: Double? = null,
    val runtimeMinutes: Int? = null,
    val genres: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val certification: String? = null,
    val tagline: String? = null,
) {
    val posterUrl get() = posterPath?.takeIf { it.isNotBlank() }?.let { Tmdb.image(it, "w342") }
    val backdropUrl get() = backdropPath?.takeIf { it.isNotBlank() }?.let { Tmdb.image(it, "w1280") }
}

@Serializable
data class TmdbEpisode(val season: Int, val episode: Int, val name: String, val overview: String = "", val stillPath: String? = null, val runtime: Int? = null) {
    val stillUrl get() = stillPath?.let { Tmdb.image(it, "w300") }
}

object Tmdb {
    const val API = "https://api.themoviedb.org/3"
    fun image(path: String, size: String) = "https://image.tmdb.org/t/p/$size" + (if (path.startsWith("/")) path else "/$path")
    fun isReadAccessToken(key: String) = key.trim().let { it.startsWith("eyJ") && it.length > 40 }

    @Serializable internal data class SearchResult(
        val id: Int, val title: String? = null, val name: String? = null, @SerialName("release_date") val releaseDate: String? = null,
        @SerialName("first_air_date") val firstAirDate: String? = null, val overview: String? = null,
        @SerialName("poster_path") val posterPath: String? = null, @SerialName("backdrop_path") val backdropPath: String? = null,
        @SerialName("vote_average") val vote: Double? = null,
    ) { val yearValue get() = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull() }
    @Serializable internal data class SearchResponse(val results: List<SearchResult> = emptyList())

    /** Same year + poster first, then any with a poster, then the first (TMDB.parseBestMatch). */
    internal fun best(results: List<SearchResult>, year: Int?): SearchResult? =
        results.firstOrNull { year != null && it.yearValue == year && it.posterPath != null }
            ?: results.firstOrNull { it.posterPath != null } ?: results.firstOrNull()

    fun parseSearch(json: String, wantedYear: Int?, type: String): TmdbMeta? {
        val r = best(AppJson.decodeFromString(SearchResponse.serializer(), json).results, wantedYear) ?: return null
        return TmdbMeta(r.id, type, r.title ?: r.name ?: "", r.yearValue, r.overview ?: "", r.posterPath, r.backdropPath, r.vote)
    }
}

class TmdbClient(private val apiKey: String, private val client: OkHttpClient = OkHttpClient(), private val base: String = Tmdb.API) {
    internal suspend fun get(path: String, params: Map<String, String>): String = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        val bearer = Tmdb.isReadAccessToken(key)
        val url = (base + path).toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
            if (!bearer) addQueryParameter("api_key", key)
        }.build()
        val req = Request.Builder().url(url).header("Accept", "application/json").apply { if (bearer) header("Authorization", "Bearer $key") }.build()
        client.newCall(req).execute().use { r ->
            if (r.code == 401) throw IOException("TMDB didn't accept the key. Check it in Settings → Metadata.")
            if (!r.isSuccessful) throw IOException("TMDB answered HTTP ${r.code}")
            r.body?.string() ?: ""
        }
    }

    /** Library artwork: retry without a provider year constraint, but never use an unrelated result. */
    suspend fun searchMovie(title: String, year: Int?): TmdbMeta? {
        val query = title.trim().takeIf { it.isNotEmpty() } ?: return null
        val p = mapOf("query" to query, "include_adult" to "false")
        suspend fun matches(params: Map<String, String>): List<Tmdb.SearchResult> =
            AppJson.decodeFromString(Tmdb.SearchResponse.serializer(), get("/search/movie", params)).results
        val exact = if (year != null) bestMovieArtwork(matches(p + ("year" to "$year")), query, year) else null
        val result = if (!exact?.posterPath.isNullOrBlank()) exact else
            bestMovieArtwork(matches(p), query, year)?.takeIf { exact == null || !it.posterPath.isNullOrBlank() } ?: exact
        return result?.let { TmdbMeta(it.id, "movie", it.title ?: it.name ?: query, it.yearValue, it.overview.orEmpty(), it.posterPath, it.backdropPath, it.vote) }
    }

    private fun bestMovieArtwork(results: List<Tmdb.SearchResult>, title: String, year: Int?): Tmdb.SearchResult? {
        fun titleKey(value: String) = TextNorm.normalize(value).removePrefix("the ")
        val key = titleKey(title)
        return results.filter { item ->
            val name = item.title ?: item.name
            val releaseYear = item.yearValue
            name != null && key == titleKey(name) &&
                (year == null || releaseYear == null || kotlin.math.abs(releaseYear - year) <= 1)
        }.minWithOrNull(compareBy<Tmdb.SearchResult> { it.posterPath.isNullOrBlank() }
            .thenBy { if (year == null) 0 else it.yearValue?.let { actual -> kotlin.math.abs(actual - year) } ?: 2 })
    }

    suspend fun searchTv(name: String, year: Int? = null): TmdbMeta? {
        val p = mutableMapOf("query" to name, "include_adult" to "false")
        if (year != null) p["first_air_date_year"] = "$year"
        return Tmdb.parseSearch(get("/search/tv", p), year, "tv")
    }

    @Serializable private data class Genre(val name: String)
    @Serializable private data class Cast(val name: String)
    @Serializable private data class Credits(val cast: List<Cast> = emptyList())
    @Serializable private data class Details(
        val runtime: Int? = null, @SerialName("episode_run_time") val episodeRunTime: List<Int> = emptyList(), val genres: List<Genre> = emptyList(),
        val tagline: String? = null, val credits: Credits? = null, @SerialName("vote_average") val vote: Double? = null,
    )

    /** Adds runtime, genres, cast and tagline to a search match. */
    suspend fun details(meta: TmdbMeta): TmdbMeta {
        val json = get("/${meta.mediaType}/${meta.id}", mapOf("append_to_response" to "credits"))
        val d = AppJson.decodeFromString(Details.serializer(), json)
        return meta.copy(runtimeMinutes = d.runtime ?: d.episodeRunTime.firstOrNull(), genres = d.genres.map { it.name },
            cast = d.credits?.cast?.take(8)?.map { it.name } ?: emptyList(), tagline = d.tagline?.ifEmpty { null }, rating = d.vote ?: meta.rating)
    }

    @Serializable private data class Ep(@SerialName("season_number") val season: Int, @SerialName("episode_number") val episode: Int, val name: String? = null, val overview: String? = null, @SerialName("still_path") val still: String? = null, val runtime: Int? = null)
    @Serializable private data class Season(val episodes: List<Ep> = emptyList())

    suspend fun season(tvId: Int, season: Int): List<TmdbEpisode> {
        val s = AppJson.decodeFromString(Season.serializer(), get("/tv/$tvId/season/$season", emptyMap()))
        return s.episodes.map { TmdbEpisode(it.season, it.episode, it.name ?: "Episode ${it.episode}", it.overview ?: "", it.still, it.runtime) }
    }
}
