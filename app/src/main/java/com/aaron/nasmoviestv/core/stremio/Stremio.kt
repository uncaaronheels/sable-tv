package com.aaron.nasmoviestv.core.stremio

import com.aaron.nasmoviestv.core.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder

// Port of the iPhone's Stremio add-on code (StremioAddonClient.swift, StreamInfoParser.swift, TorrentDiscoveryModel.swift).
// Built in on the Shield: a metadata add-on (Cinemeta by default, or the user's AIOMetadata link) and a torrent
// add-on (Torrentio by default). Real-Debrid turns the chosen torrent into a playable link (see RdTorrentResolver).

object BuiltInAddons {
    /** Stremio's official catalog/metadata add-on: works without any setup (AIOMetadata needs a personal configure link). */
    const val METADATA = "https://v3-cinemeta.strem.io"
    const val TORRENTIO = "https://torrentio.strem.fun"

    /** Torrentio with Real-Debrid marks cached releases ("[RD+]") and returns direct links. Needs a permanent RD API token. */
    fun torrentioWithRealDebrid(apiToken: String) = "$TORRENTIO/realdebrid=${apiToken.trim()}"
}

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content?.takeIf { it.isNotEmpty() && it != "null" }
private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.let { it.intOrNull ?: it.content.toDoubleOrNull()?.toInt() }
private fun JsonElement?.dbl(): Double? = (this as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() }
private fun JsonElement?.strList(): List<String> = (this as? JsonArray)?.mapNotNull { it.str() } ?: emptyList()

@Serializable
data class StremioMeta(
    val id: String, val type: String, val name: String,
    val poster: String? = null, val background: String? = null, val logo: String? = null,
    val description: String? = null, val year: Int? = null, val releaseInfo: String? = null,
    val imdbRating: Double? = null, val genres: List<String> = emptyList(), val cast: List<String> = emptyList(),
    val runtime: String? = null, val popularity: Double? = null, val trailers: List<String> = emptyList(),
    val videos: List<StremioVideo> = emptyList(), val imdbId: String? = null,
) {
    val isSeries get() = type == "series"
    /** IMDb ID for torrent lookups ("tt…"), from id or imdb_id. */
    val imdb: String? get() = imdbId ?: id.takeIf { it.startsWith("tt") }?.substringBefore(':')
    val seasons: List<Int> get() = videos.mapNotNull { it.season }.distinct().sorted().let { s -> s.filter { it > 0 } + s.filter { it == 0 } }
}

@Serializable
data class StremioVideo(val id: String, val title: String, val season: Int? = null, val episode: Int? = null, val overview: String? = null, val thumbnail: String? = null, val released: String? = null)

data class AddonStream(
    val name: String?, val title: String?, val description: String?, val url: String?, val infoHash: String?, val fileIdx: Int?,
    val filename: String?, val videoSize: Long?, val bingeGroup: String?,
) {
    val torrentHash: String? get() {
        infoHash?.trim()?.let { if (TorrentHash.isValid(it)) return it.lowercase() }
        url?.takeIf { it.lowercase().startsWith("magnet:") }?.let { return TorrentHash.fromMagnet(it) }
        return null
    }
    val directUrl: String? get() = url?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    val text: String get() = listOfNotNull(name, title ?: description).joinToString("\n")
}

object TorrentHash {
    fun isValid(h: String) = (h.length == 40 && h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) ||
        (h.length == 32 && h.uppercase().all { it in 'A'..'Z' || it in '2'..'7' })
    fun fromMagnet(m: String): String? {
        val i = m.indexOf("urn:btih:", ignoreCase = true); if (i < 0) return null
        val h = m.substring(i + 9).takeWhile { it.isLetterOrDigit() }
        return if (isValid(h)) h.lowercase() else null
    }
}

object AddonUrl {
    /** Accepts https://, http:// and stremio:// links, with or without /manifest.json. Returns base and optional query. */
    fun parse(entered: String): Pair<String, String?> {
        var raw = entered.trim()
        if (raw.lowercase().startsWith("stremio://")) raw = "https://" + raw.substring("stremio://".length)
        if (!raw.lowercase().startsWith("http://") && !raw.lowercase().startsWith("https://")) throw IOException("Enter a link that starts with https:// (usually ending in /manifest.json).")
        val q = raw.substringAfter('?', "").ifEmpty { null }
        var base = raw.substringBefore('?').substringBefore('#')
        if (base.endsWith("/manifest.json")) base = base.removeSuffix("/manifest.json")
        base = base.trimEnd('/')
        if (base.toHttpUrlOrNull() == null) throw IOException("That doesn't look like a valid link.")
        return base to q
    }
    fun build(base: String, path: String, query: String? = null): String = base.trimEnd('/') + path + (query?.let { "?$it" } ?: "")
    fun seg(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

/** What Sable could read from an add-on's stream text (Torrentio-style). Port of StreamInfoParser.swift. */
data class StreamInfo(
    val resolution: String? = null, val resolutionRank: Int = 0, val source: String? = null, val hdr: List<String> = emptyList(),
    val codec: String? = null, val audio: String? = null, val sizeBytes: Long? = null, val seeders: Int? = null,
) {
    val sizeText: String? get() = sizeBytes?.let { b -> if (b >= 1L shl 30) "%.1f GB".format(b / 1073741824.0) else "%d MB".format(b / 1048576) }
    val badges: List<String> get() = listOfNotNull(resolution) + hdr + listOfNotNull(codec, source, audio, sizeText, seeders?.let { "👤 $it" })
}

object StreamInfoParser {
    private fun has(pattern: String, t: String) = Regex("(?<![a-z0-9])(?:$pattern)(?![a-z0-9])").containsMatchIn(t)

    private val resolutions = listOf(
        Triple("4320p|8k|7680\\s*[x×]\\s*\\d{3,4}", "8K", 4320),
        Triple("2160p|4k|uhd|(?:3840|4096)\\s*[x×]\\s*\\d{3,4}", "4K", 2160),
        Triple("1440p|2k|qhd|2560\\s*[x×]\\s*\\d{3,4}", "1440p", 1440),
        Triple("1080p|1080i|fhd|full[ ._-]?hd|1920\\s*[x×]\\s*\\d{3,4}", "1080p", 1080),
        Triple("720p|1280\\s*[x×]\\s*\\d{3,4}", "720p", 720),
        Triple("576p", "576p", 576), Triple("480p|sd", "480p", 480), Triple("360p", "360p", 360),
    )

    private fun resolution(text: String?): Pair<String, Int>? = text?.lowercase()?.let { value ->
        if (value.trim() == "hd") "720p" to 720 else resolutions.firstOrNull { has(it.first, value) }?.let { it.second to it.third }
    }

    fun parse(s: AddonStream): StreamInfo = parse(s.name, s.title ?: s.description, s.filename, s.videoSize)

    fun parse(name: String?, title: String?, filename: String? = null, videoSize: Long? = null): StreamInfo {
        val all = listOfNotNull(name, title, filename).joinToString("\n")
        val t = all.lowercase()
        val resolution = resolution(filename) ?: resolution(title) ?: resolution(name)
        val hdr = mutableListOf<String>()
        if (has("dolby[ ._-]?vision|dv|dovi", t)) hdr += "DV"
        if (has("hdr10\\+|hdr10plus", t)) hdr += "HDR10+" else if (has("hdr10|hdr", t)) hdr += "HDR"
        val codec = when { has("x265|h[ .]?265|hevc", t) -> "HEVC"; has("av1", t) -> "AV1"; has("x264|h[ .]?264|avc", t) -> "H.264"; has("xvid|divx", t) -> "XviD"; else -> null }
        val source = listOf("remux" to "REMUX", "blu[ .-]?ray|bdrip|brrip|bdremux" to "BluRay", "web[ .-]?dl" to "WEB-DL", "webrip|web[ .-]rip" to "WEBRip",
            "web" to "WEB", "hdtv" to "HDTV", "dvdrip|dvd" to "DVD", "hdcam|cam|camrip|telesync|hdts|tele[ .-]?cine" to "CAM").firstOrNull { has(it.first, t) }?.second
        val audio = listOf("atmos" to "Atmos", "truehd" to "TrueHD", "dts[ .-]?hd|dts[ .-]?x" to "DTS-HD", "dts" to "DTS", "ddp|dd\\+|eac3|e-ac-3" to "DD+",
            "dd5|ac3|dd2" to "DD", "aac" to "AAC").firstOrNull { has(it.first, t) }?.second
        return StreamInfo(resolution?.first, resolution?.second ?: 0, source, hdr, codec, audio, videoSize?.takeIf { it > 0 } ?: parseSize(all), parseSeeders(all))
    }

    fun parseSize(text: String): Long? {
        val re = Regex("(\\d+(?:[.,]\\d+)?)\\s*(tib|tb|gib|gb|mib|mb)\\b")
        val scope = text.substringAfter("💾", text).lowercase()
        val m = re.find(scope) ?: re.find(text.lowercase()) ?: return null
        val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val unit = when (m.groupValues[2]) { "tb", "tib" -> 1099511627776.0; "gb", "gib" -> 1073741824.0; else -> 1048576.0 }
        return (v * unit).toLong()
    }

    fun parseSeeders(text: String): Int? {
        Regex("👤\\s*(\\d+)").find(text)?.let { return it.groupValues[1].toInt() }
        Regex("(?:seeders?|seeds)\\s*[:=]?\\s*(\\d+)").find(text.lowercase())?.let { return it.groupValues[1].toInt() }
        return null
    }

    /** Best first: higher resolution, then larger file, then more seeders (stable). */
    fun <T> sorted(items: List<T>, info: (T) -> StreamInfo): List<T> = items.withIndex().sortedWith { a, b ->
        val x = info(a.value); val y = info(b.value)
        when {
            x.resolutionRank != y.resolutionRank -> y.resolutionRank.compareTo(x.resolutionRank)
            (x.sizeBytes ?: -1) != (y.sizeBytes ?: -1) -> (y.sizeBytes ?: -1).compareTo(x.sizeBytes ?: -1)
            (x.seeders ?: -1) != (y.seeders ?: -1) -> (y.seeders ?: -1).compareTo(x.seeders ?: -1)
            else -> a.index.compareTo(b.index)
        }
    }.map { it.value }
}

/** One source row on a detail page (port of TorrentSourceRow). */
data class SourceRow(val addonName: String, val stream: AddonStream, val info: StreamInfo) {
    val id: String get() = listOf(addonName, stream.torrentHash ?: stream.url ?: "", stream.fileIdx?.toString() ?: "", stream.title ?: stream.name ?: "").joinToString("|")
    val heading: String get() = (stream.name ?: addonName).replace("\n", " ")
    val detail: String get() = stream.filename ?: (stream.title ?: stream.description ?: "").lineSequence().firstOrNull().orEmpty()
    val isTorrent get() = stream.torrentHash != null
    /** Real-Debrid refuses names with these tags (HTTP 451 / error 35). */
    val rdLikelyBlocked: Boolean get() {
        if (!isTorrent) return false
        val names = listOf((stream.title ?: stream.description ?: "").lineSequence().firstOrNull().orEmpty(), stream.filename.orEmpty())
        return names.any { rdBlockedName(it) }
    }
    /** The add-on says it's already on Real-Debrid ("[RD+]", "⚡", "Instant", "Cached"). */
    val looksRDCached: Boolean get() {
        val text = listOf(stream.name.orEmpty(), stream.title.orEmpty(), stream.description.orEmpty()).joinToString(" ")
        if (text.contains("RD+") || text.contains("⚡")) return true
        if (Regex("\\b(RD download|uncached|not cached)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) return false
        return Regex("\\b(instant|cached)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
    }

    companion object {
        fun rdBlockedName(n: String): Boolean {
            if (listOf("WEB-DL", "WEB.x264", "WEB.H264").any { n.contains(it) }) return true
            return Regex("WEBRip|BDRip|HDRip|DVDRip|HDTV\\.x264|HDTV\\.XviD|BluRay\\.x264|\\d{3,4}p\\.BluRay\\.DTS", RegexOption.IGNORE_CASE).containsMatchIn(n)
        }

        /** Likely RD-cached first, then best quality; likely-refused last (Sable's Sources order). */
        fun order(rows: List<SourceRow>): List<SourceRow> {
            val sorted = StreamInfoParser.sorted(rows) { it.info }
            val ok = sorted.filter { !it.rdLikelyBlocked }
            return ok.filter { it.looksRDCached } + ok.filter { !it.looksRDCached } + sorted.filter { it.rdLikelyBlocked }
        }
    }
}

/** HTTP client for Stremio add-ons (manifest, catalog, meta, stream). */
class StremioClient(private val http: OkHttpClient) {
    private suspend fun get(url: String): JsonObject = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("Accept", "application/json").header("User-Agent", "Sable/2.0 (Android TV)").build()
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val call = http.newCall(req)
            cont.invokeOnCancellation { call.cancel() }
            fun finish(result: Result<JsonObject>) {
                if (cont.isActive) cont.resumeWith(result)
            }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: IOException) = finish(Result.failure(e))
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    finish(runCatching { response.use { r ->
                        val body = r.body?.string() ?: ""
                        if (!r.isSuccessful) throw IOException("The add-on answered HTTP ${r.code}.")
                        AppJson.parseToJsonElement(body) as? JsonObject ?: throw IOException("The add-on sent something Sable Sports couldn't read.")
                    } })
                }
            })
        }
    }

    suspend fun manifestName(base: String, query: String? = null): Pair<String, List<String>> {
        val m = get(AddonUrl.build(base, "/manifest.json", query))
        val resources = (m["resources"] as? JsonArray)?.mapNotNull { e -> e.str() ?: (e as? JsonObject)?.get("name").str() } ?: emptyList()
        return (m["name"].str() ?: "Add-on") to resources
    }

    data class ManifestCatalog(val type: String, val id: String, val name: String, val needsExtra: Boolean)
    /** Catalogs a metadata add-on offers (those not requiring a search/genre to browse). */
    suspend fun manifestCatalogs(base: String, query: String? = null): List<ManifestCatalog> {
        val m = get(AddonUrl.build(base, "/manifest.json", query))
        return (m["catalogs"] as? JsonArray)?.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val req = (o["extra"] as? JsonArray)?.any { x -> (x as? JsonObject)?.get("isRequired")?.let { (it as? JsonPrimitive)?.content == "true" } == true } == true ||
                (o["extraRequired"] as? JsonArray)?.isNotEmpty() == true
            ManifestCatalog(o["type"].str() ?: return@mapNotNull null, o["id"].str() ?: return@mapNotNull null, o["name"].str() ?: o["id"].str()!!, req)
        } ?: emptyList()
    }

    suspend fun catalog(base: String, type: String, id: String, query: String? = null, search: String? = null, genre: String? = null, skip: Int = 0): List<StremioMeta> {
        val extras = listOfNotNull(search?.let { "search=" + AddonUrl.seg(it) }, genre?.let { "genre=" + AddonUrl.seg(it) }, skip.takeIf { it > 0 }?.let { "skip=$it" })
        val path = "/catalog/$type/$id" + (if (extras.isEmpty()) "" else "/" + extras.joinToString("&")) + ".json"
        val o = get(AddonUrl.build(base, path, query))
        return (o["metas"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::parseMeta) } ?: emptyList()
    }

    suspend fun meta(base: String, type: String, id: String, query: String? = null): StremioMeta? {
        val o = get(AddonUrl.build(base, "/meta/$type/${AddonUrl.seg(id)}.json", query))
        return (o["meta"] as? JsonObject)?.let(::parseMeta)
    }

    suspend fun streams(base: String, type: String, id: String, query: String? = null): List<AddonStream> {
        val o = get(AddonUrl.build(base, "/stream/$type/${AddonUrl.seg(id)}.json", query))
        return (o["streams"] as? JsonArray)?.mapNotNull { e ->
            val s = e as? JsonObject ?: return@mapNotNull null
            val hints = s["behaviorHints"] as? JsonObject
            AddonStream(s["name"].str(), s["title"].str(), s["description"].str(), s["url"].str(), s["infoHash"].str(), s["fileIdx"].int(),
                hints?.get("filename").str(), (hints?.get("videoSize") as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }, hints?.get("bingeGroup").str())
        } ?: emptyList()
    }

    companion object {
        fun parseMeta(o: JsonObject): StremioMeta? {
            val id = o["id"].str() ?: o["imdb_id"].str() ?: return null
            val name = o["name"].str() ?: return null
            val yearText = o["year"].str() ?: o["releaseInfo"].str()
            val year = yearText?.take(4)?.toIntOrNull() ?: o["released"].str()?.take(4)?.toIntOrNull()
            val trailers = ((o["trailerStreams"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.get("ytId").str() } ?: emptyList()) +
                ((o["trailers"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.get("source").str() } ?: emptyList())
            val pops = o["popularities"] as? JsonObject
            val videos = (o["videos"] as? JsonArray)?.mapNotNull { v ->
                val vo = v as? JsonObject ?: return@mapNotNull null
                val vid = vo["id"].str() ?: return@mapNotNull null
                StremioVideo(vid, vo["name"].str() ?: vo["title"].str() ?: "Episode", vo["season"].int(), vo["episode"].int() ?: vo["number"].int(),
                    vo["overview"].str() ?: vo["description"].str(), vo["thumbnail"].str(), vo["released"].str() ?: vo["firstAired"].str())
            } ?: emptyList()
            return StremioMeta(
                id = id, type = o["type"].str() ?: "movie", name = name, poster = o["poster"].str(), background = o["background"].str(), logo = o["logo"].str(),
                description = o["description"].str(), year = year, releaseInfo = o["releaseInfo"].str(), imdbRating = o["imdbRating"].dbl(),
                genres = o["genres"].strList().ifEmpty { o["genre"].strList() }, cast = o["cast"].strList(), runtime = o["runtime"].str(),
                popularity = pops?.get("moviedb").dbl() ?: o["popularity"].dbl(), trailers = trailers.distinct(),
                videos = videos.sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 })), imdbId = o["imdb_id"].str(),
            )
        }
    }
}

/** Asks every source add-on for streams in parallel; rows deduped by hash+file and ordered like the iPhone. */
suspend fun searchSources(client: StremioClient, addons: List<Pair<String, String>>, type: String, streamId: String): Pair<List<SourceRow>, List<String>> = coroutineScope {
    val results = addons.map { (name, base) ->
        async { name to runCatching { client.streams(base, type, streamId) } }
    }.awaitAll()
    val rows = linkedMapOf<String, SourceRow>(); val errors = mutableListOf<String>()
    for ((name, r) in results) {
        r.onSuccess { list ->
            for (s in list) {
                if (s.torrentHash == null && s.directUrl == null) continue
                val row = SourceRow(name.substringBefore(" ("), s, StreamInfoParser.parse(s))
                val key = s.torrentHash?.let { "$it#${s.fileIdx ?: -1}" } ?: row.id
                val previous = rows[key]
                if (previous == null || (previous.info.resolutionRank == 0 && row.info.resolutionRank > 0)) rows[key] = row
            }
        }.onFailure { errors += "$name: ${it.message}" }
    }
    SourceRow.order(rows.values.toList()) to errors
}
