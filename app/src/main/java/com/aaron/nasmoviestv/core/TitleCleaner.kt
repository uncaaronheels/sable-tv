package com.aaron.nasmoviestv.core

import kotlinx.serialization.Serializable

/** A human friendly title derived from a messy file name (port of the iOS `CleanedTitle`). */
@Serializable
data class CleanedTitle(val title: String, val year: Int? = null, val episode: String? = null) {
    /** "Breaking Bad · S01E02" or just "The Matrix". */
    val displayTitle: String get() = if (episode != null) "$title · $episode" else title
}

/** Turns `The.Matrix.1999.1080p.BluRay.x264-YIFY.mkv` into "The Matrix" (1999). Same rules as iOS TitleCleaner.swift. */
object TitleCleaner {
    val strongJunk = setOf(
        "480p", "576p", "720p", "1080p", "1080i", "2160p", "4320p", "4k", "8k", "uhd", "fhd",
        "bluray", "blu-ray", "bdrip", "brrip", "bdremux", "remux", "dvdrip", "dvdscr", "dvd5", "dvd9",
        "webrip", "web-dl", "webdl", "hdtv", "hdrip", "pdtv", "tvrip", "hdcam", "telesync",
        "x264", "x265", "h264", "h265", "hevc", "avc", "xvid", "divx", "av1", "vp9", "mpeg2",
        "hdr", "hdr10", "hdr10+", "dovi", "sdr", "10bit", "8bit", "12bit",
        "aac", "aac2", "ac3", "eac3", "dd5", "ddp5", "ddp", "dts", "dts-hd", "truehd", "atmos", "flac",
        "yify", "yts", "rarbg", "etrg", "fgt", "sparks", "amzn", "dsnp", "hmax", "atvp",
    )
    val weakJunk = setOf(
        "hd", "sd", "bd", "dd", "dv", "ts", "cam", "web", "dvd", "dual", "complete", "limited", "internal",
        "multi", "multisubs", "subbed", "dubbed", "evo", "nf", "hulu", "mp3", "opus", "5.1", "7.1", "2.0",
        "proper", "repack", "rerip", "extended", "unrated", "uncut", "remastered", "imax", "criterion",
        "directors", "director's", "theatrical",
    )
    private val roman = setOf("ii", "iii", "iv", "vi", "vii", "viii", "ix", "xi", "xii", "xiii")

    private val bracketedYear = Regex("""[.]?\[((?:19|20)\d{2})\]""")

    fun clean(fileName: String): CleanedTitle {
        var name = fileName
        if (VideoFiles.isVideo(fileName) || VideoFiles.isSubtitle(fileName)) name = VideoFiles.baseName(fileName)
        // Some NAS names put the release year in brackets, alongside other tagged metadata.
        name = name.replace(bracketedYear) { " ${it.groupValues[1]} " }
        name = name.replace(Regex("""\[[^\]]*\]|\{[^}]*\}"""), " ")
        name = name.replace("_", " ")
        name = if (name.contains(" ")) name.replace(Regex("""\.(?! )"""), " ") else name.replace(".", " ")
        name = name.replace(Regex("[()]"), " ")
        var tokens = name.split(' ', '\t').filter { it.isNotEmpty() }

        var episode: String? = null
        val epIdx = tokens.indexOfFirst { episodeMarker(it) != null }
        if (epIdx > 0) {
            episode = episodeMarker(tokens[epIdx])
            tokens = tokens.subList(0, epIdx)
        }

        val lastStrong = tokens.indices.lastOrNull { isJunk(tokens[it]) } ?: -1
        val cut = tokens.indices.drop(1).firstOrNull { i -> isJunk(tokens[i]) || (isWeakJunk(tokens[i]) && lastStrong > i) }
        if (cut != null) tokens = tokens.subList(0, cut)

        var year: Int? = null
        val yIdx = tokens.indices.drop(1).lastOrNull { yearValue(tokens[it]) != null }
        if (yIdx != null) {
            year = yearValue(tokens[yIdx])
            tokens = tokens.subList(0, yIdx)
        }

        val t = tokens.toMutableList()
        while (t.isNotEmpty() && (t.last() == "-" || t.last() == "–" || t.last().none { it.isLetterOrDigit() })) t.removeAt(t.lastIndex)
        if (t.isNotEmpty()) {
            val last = t.last()
            val dash = last.lastIndexOf('-')
            if (dash > 0) {
                val suffix = last.substring(dash + 1).lowercase()
                if (isJunk(suffix) || isWeakJunk(suffix)) t[t.lastIndex] = last.substring(0, dash)
            }
        }
        while (t.isNotEmpty() && (t.first() == "-" || t.first() == "–")) t.removeAt(0)

        var title = t.joinToString(" ").trim()
        if (title.isEmpty()) title = VideoFiles.baseName(fileName)
        if (title == title.lowercase()) title = capitalise(title)
        return CleanedTitle(title, year, episode)
    }

    fun isJunk(token: String): Boolean {
        val t = token.lowercase().trim('-', ',', ';', ':')
        if (t in strongJunk) return true
        val dash = t.indexOf('-')
        return dash > 0 && t.substring(0, dash) in strongJunk
    }

    fun isWeakJunk(token: String) = token.lowercase().trim('-', ',', ';', ':') in weakJunk

    fun yearValue(token: String): Int? {
        if (token.length != 4) return null
        val v = token.toIntOrNull() ?: return null
        return if (v in 1900..2099) v else null
    }

    private val sxe = Regex("""^S(\d{1,2})E(\d{1,3})""")
    private val nxn = Regex("""^(\d{1,2})X(\d{2})$""")

    fun episodeMarker(token: String): String? {
        val t = token.uppercase()
        sxe.find(t)?.let { m ->
            return "S%02dE%02d".format(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
        nxn.find(t)?.let { m ->
            return "S%02dE%02d".format(m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
        return null
    }

    fun capitalise(text: String): String = text.split(" ").joinToString(" ") { w ->
        when {
            w in roman -> w.uppercase()
            w.isEmpty() -> w
            else -> w.substring(0, 1).uppercase() + w.substring(1)
        }
    }

    /** Season/episode numbers from a marker like "S01E02". */
    fun seasonEpisode(marker: String?): Pair<Int, Int>? {
        val m = marker?.let { Regex("""S(\d+)E(\d+)""").find(it) } ?: return null
        return m.groupValues[1].toInt() to m.groupValues[2].toInt()
    }
}

/** Which files count as movies / subtitles, and which folders to skip (VideoFiles.swift). */
object VideoFiles {
    val videoExtensions = setOf("mkv", "mp4", "m4v", "avi", "mov", "wmv", "ts", "m2ts", "webm", "mpg", "mpeg")
    val subtitleExtensions = setOf("srt", "ass", "ssa", "vtt", "sub")
    val ignoredFolderNames = setOf(
        "\$recycle.bin", "@recycle", "@eadir", ".wdmc", ".appledouble", ".trashes",
        ".spotlight-v100", ".fseventsd", ".temporaryitems", "system volume information",
        "lost+found", "#recycle", ".recycle", ".streams", "in progress",
    )

    fun fileExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return ""
        val ext = name.substring(dot + 1)
        return if (ext.contains('/')) "" else ext.lowercase()
    }

    fun baseName(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) name else name.substring(0, dot)
    }

    fun isVideo(name: String) = !name.startsWith(".") && fileExtension(name) in videoExtensions
    fun isSubtitle(name: String) = !name.startsWith(".") && fileExtension(name) in subtitleExtensions
    fun shouldSkipFolder(name: String) = name.startsWith(".") || name.lowercase() in ignoredFolderNames
    fun videos(names: List<String>) = names.filter(::isVideo).sortedWith(NaturalOrder)
}

/** Finder-like ordering ("Part 2" before "Part 10"), case-insensitive. */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]; val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i; while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j; while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0'); val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei; j = ej
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++; j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}

/** Paths inside a share: always "/a/b", never trailing slash ("/" for the root). */
object NasPath {
    fun normalize(path: String): String {
        val parts = components(path)
        return if (parts.isEmpty()) "/" else "/" + parts.joinToString("/")
    }
    fun components(path: String): List<String> = path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
    fun join(base: String, child: String): String = normalize(normalize(base) + "/" + child)
    fun parent(path: String): String {
        val c = components(path)
        return if (c.size <= 1) "/" else "/" + c.dropLast(1).joinToString("/")
    }
    fun lastComponent(path: String): String = components(path).lastOrNull() ?: ""
}

/** Text helpers shared by search and matching. */
object TextNorm {
    private val marks = Regex("\\p{Mn}+")
    /** Lowercased, accent-free, punctuation-free ("Amélie!" -> "amelie"). */
    fun normalize(text: String): String {
        val folded = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replace(marks, "").lowercase()
        return folded.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    /**
     * Loose title match for pairing a catalog title with a NAS file or IPTV VOD name:
     * exact after normalize, a substantial substring, or every meaningful word of the shorter name in the longer.
     */
    fun fuzzyMatch(a: String, b: String): Boolean {
        val na = normalize(a)
        val nb = normalize(b)
        if (na.isEmpty() || nb.isEmpty()) return false
        if (na == nb) return true
        val shorter = if (na.length <= nb.length) na else nb
        val longer = if (na.length <= nb.length) nb else na
        if (longer.contains(shorter) && shorter.length >= 4 && shorter.length * 5 >= longer.length * 3) return true
        val stop = setOf("the", "a", "an", "and", "of", "or", "to")
        fun words(s: String) = s.split(' ').filter { it.isNotEmpty() && it !in stop }
        val wa = words(na)
        val wb = words(nb)
        if (wa.isEmpty() || wb.isEmpty()) return false
        val inter = wa.toSet().intersect(wb.toSet())
        val minSz = minOf(wa.size, wb.size)
        val maxSz = maxOf(wa.size, wb.size)
        if (inter.size != minSz) return false
        if (minSz >= 2) return true
        val only = inter.first()
        return only.length >= 5 && maxSz <= 3
    }
}

object TimeFormat {
    fun clock(seconds: Double): String {
        if (!seconds.isFinite() || seconds <= 0) return "0:00"
        val total = seconds.toLong()
        val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
    fun remaining(seconds: Double): String {
        val minutes = kotlin.math.ceil(seconds / 60).toInt()
        return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min left" else "${maxOf(minutes, 1)} min left"
    }
    fun fileSize(bytes: Long): String {
        val gb = bytes / 1_000_000_000.0
        return if (gb >= 1) "%.1f GB".format(gb) else "%.0f MB".format(bytes / 1_000_000.0)
    }
}
