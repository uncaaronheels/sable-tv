package com.aaron.nasmoviestv.core.livetv

import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.TitleCleaner
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeToSequence
import java.io.InputStream
import java.io.PushbackInputStream

/** Xtream VOD movie / series (port of XtreamVOD.swift, the parts the Shield uses). */
@kotlinx.serialization.Serializable
data class VodMovie(
    val playlistId: String, val streamId: String, val name: String, val icon: String?, val rating: Double?, val categoryId: String?,
    val ext: String, val tmdbId: String?, val added: Long?,
) {
    val cleaned get() = TitleCleaner.clean(name)
}
@kotlinx.serialization.Serializable
data class VodSeries(val playlistId: String, val seriesId: String, val name: String, val cover: String?, val plot: String?, val rating: Double?, val categoryId: String?, val tmdbId: String?) {
    val cleaned get() = TitleCleaner.clean(name)
}
@kotlinx.serialization.Serializable
data class VodEpisode(val id: String, val season: Int, val episode: Int, val title: String, val ext: String, val plot: String?, val image: String?)

object XtreamVodParsing {
    private fun movie(o: JsonObject, playlistId: String): VodMovie? {
        val id = Lenient.str(o["stream_id"]) ?: return null
        return VodMovie(playlistId, id, (Lenient.str(o["name"]) ?: "Movie $id").trim(), Lenient.str(o["stream_icon"]),
            Lenient.str(o["rating"])?.toDoubleOrNull(), Lenient.str(o["category_id"]), Lenient.str(o["container_extension"]) ?: "mp4",
            Lenient.str(o["tmdb"]) ?: Lenient.str(o["tmdb_id"]), Lenient.long(o["added"]))
    }
    private fun show(o: JsonObject, playlistId: String): VodSeries? {
        val id = Lenient.str(o["series_id"]) ?: return null
        return VodSeries(playlistId, id, (Lenient.str(o["name"]) ?: "Series $id").trim(), Lenient.str(o["cover"]), Lenient.str(o["plot"]),
            Lenient.str(o["rating"])?.toDoubleOrNull(), Lenient.str(o["category_id"]), Lenient.str(o["tmdb"]))
    }
    fun movies(json: String, playlistId: String): List<VodMovie> =
        runCatching { movies(json.byteInputStream(), playlistId) {} }.getOrDefault(emptyList())
    fun series(json: String, playlistId: String): List<VodSeries> =
        runCatching { series(json.byteInputStream(), playlistId) {} }.getOrDefault(emptyList())

    fun movies(input: InputStream, playlistId: String, checkActive: () -> Unit): List<VodMovie> =
        parseArray(input, checkActive) { movie(it, playlistId) }
    fun series(input: InputStream, playlistId: String, checkActive: () -> Unit): List<VodSeries> =
        parseArray(input, checkActive) { show(it, playlistId) }

    /** Decode records incrementally instead of holding a large response string and JSON tree. */
    @OptIn(ExperimentalSerializationApi::class)
    private fun <T> parseArray(input: InputStream, checkActive: () -> Unit, convert: (JsonObject) -> T?): List<T> {
        val bytes = PushbackInputStream(input.buffered(), 3)
        val first = ByteArray(3)
        var n = 0
        while (n < first.size) {
            val b = bytes.read()
            if (b < 0) break
            first[n++] = b.toByte()
        }
        if (n > 0 && !(n == 3 && first.contentEquals(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte())))) bytes.unread(first, 0, n)
        var seen = 0
        return buildList {
            for (entry in AppJson.decodeToSequence(bytes, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED)) {
                if (++seen % 128 == 0) checkActive()
                if (entry is JsonObject) convert(entry)?.let(::add)
            }
        }
    }

    fun episodes(json: String): List<VodEpisode> = runCatching {
        val root = AppJson.parseToJsonElement(json) as? JsonObject ?: return emptyList()
        val eps = root["episodes"]
        val lists: List<JsonArray> = when (eps) {
            is JsonObject -> eps.values.mapNotNull { it as? JsonArray }
            is JsonArray -> eps.mapNotNull { it as? JsonArray }.ifEmpty { listOf(eps) }
            else -> emptyList()
        }
        lists.flatten().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = Lenient.str(o["id"]) ?: return@mapNotNull null
            val info = o["info"] as? JsonObject
            VodEpisode(id, Lenient.int(o["season"]) ?: 1, Lenient.int(o["episode_num"]) ?: 0, Lenient.str(o["title"]) ?: "Episode",
                Lenient.str(o["container_extension"]) ?: "mkv", info?.let { Lenient.str(it["plot"]) }, info?.let { Lenient.str(it["movie_image"]) })
        }.sortedWith(compareBy({ it.season }, { it.episode }))
    }.getOrDefault(emptyList())
}

fun XtreamAccount.movieURL(streamId: String, ext: String) = "$baseURL/movie/${XtreamAccount.pathEscape(username.trim())}/${XtreamAccount.pathEscape(password.trim())}/$streamId.$ext"
fun XtreamAccount.seriesURL(episodeId: String, ext: String) = "$baseURL/series/${XtreamAccount.pathEscape(username.trim())}/${XtreamAccount.pathEscape(password.trim())}/$episodeId.$ext"
