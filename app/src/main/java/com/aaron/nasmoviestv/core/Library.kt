package com.aaron.nasmoviestv.core

import kotlinx.serialization.Serializable
import java.time.LocalDateTime

/** What a library folder holds. Matches the iOS v3 "folder roles" (Movies / TV / Recordings). */
@Serializable
enum class FolderRole(val label: String) {
    MOVIES("Movies"), TV("TV Shows"), RECORDINGS("Recordings"), AUTO("Mixed (detect)"), IGNORE("Ignore")
}

@Serializable
data class LibraryFolder(val path: String, val role: FolderRole)

/** Folder → role table (iOS FolderRoles.swift). Longest matching prefix wins. */
object LibraryFolders {
    fun assignment(folders: List<LibraryFolder>, path: String): LibraryFolder? {
        val p = NasPath.normalize(path)
        return folders.filter { val r = NasPath.normalize(it.path); r == "/" || p == r || p.startsWith("$r/") }
            .maxByOrNull { NasPath.normalize(it.path).length }
    }

    /** Folders to start scanning from: not ignored, and not nested inside another root. */
    fun scanRoots(folders: List<LibraryFolder>): List<LibraryFolder> {
        val roots = folders.filter { it.role != FolderRole.IGNORE }
        return roots.filter { r -> val rp = NasPath.normalize(r.path); roots.none { o -> val op = NasPath.normalize(o.path); op != rp && (op == "/" || rp.startsWith("$op/")) } }
    }

    private val seasonDir = Regex("""(?i)(^|/)(season|series|staffel|saison)\s*\d{1,3}(/|$)""")

    /** The final role of a scanned file: nearest assignment; Mixed decides per file (SxxEyy / 1x02 / Season N → TV). */
    fun resolve(folders: List<LibraryFolder>, item: LibraryItem): LibraryItem? {
        val a = assignment(folders, item.path) ?: return item
        val role = when (a.role) {
            FolderRole.IGNORE -> return null
            FolderRole.AUTO -> if (TitleCleaner.clean(item.fileName).episode != null || seasonDir.containsMatchIn(NasPath.parent(item.path))) FolderRole.TV else FolderRole.MOVIES
            else -> a.role
        }
        return item.copy(role = role, rootFolder = NasPath.normalize(a.path))
    }

    private fun words(name: String) = TextNorm.normalize(name).split(' ').filter { it.isNotEmpty() }.toSet()

    /** Suggested role for a top-level folder (tuned for the WD "Public" share; FolderRoleDetector.swift). */
    fun suggest(name: String): FolderRole {
        val w = words(name); val lower = name.lowercase()
        val ignore = setOf("music", "audio", "mp3", "pictures", "picture", "photos", "photo", "images", "camera", "dcim", "backup", "backups", "iphone", "ipad",
            "android", "documents", "docs", "software", "apps", "timemachine", "books", "ebooks", "podcasts", "scans")
        if (w.any { it in ignore } || "time machine" in lower || "camera roll" in lower) return FolderRole.IGNORE
        if (w.any { it in setOf("recordings", "recording", "recorded", "dvr", "tivimate") }) return FolderRole.RECORDINGS
        if (w.any { it in setOf("tv", "television", "series", "shows", "show", "episodes", "sitcoms", "anime") }) return FolderRole.TV
        if (w.any { it in setOf("movies", "movie", "films", "film", "cinema", "4k", "uhd") }) return FolderRole.MOVIES
        return FolderRole.AUTO
    }

    fun suggest(topLevel: List<String>, parent: String = "/"): List<LibraryFolder> =
        topLevel.filter { !VideoFiles.shouldSkipFolder(it) }.map { LibraryFolder(NasPath.join(parent, it), suggest(it)) }
            .sortedWith { a, b -> NaturalOrder.compare(a.path, b.path) }
}

/**
 * One SMB server + share (the NAS "Public" share by default; more can be added).
 * The password is NOT stored here; it lives in EncryptedSharedPreferences under "smb-<id>".
 */
@Serializable
data class SmbSource(
    val id: String,
    val name: String,
    val host: String,
    val share: String,
    val username: String = "",
    val domain: String = "",
    val folders: List<LibraryFolder> = defaultFolders(),
    val enabled: Boolean = true,
) {
    /** smb://host/share/path (each segment percent-encoded; credentials never in the URL). */
    fun mediaUrl(path: String): String {
        val segs = listOf(share) + NasPath.components(path)
        return "smb://${urlHost()}/" + segs.joinToString("/") { encodeSegment(it) }
    }

    /** jcifs-ng style URL (needs a trailing slash for folders). */
    fun jcifsUrl(path: String, folder: Boolean = false): String {
        val segs = listOf(share) + NasPath.components(path)
        return "smb://${urlHost()}/" + segs.joinToString("/") + if (folder) "/" else ""
    }

    private fun urlHost() = if (host.contains(":") && !host.startsWith("[")) "[$host]" else host

    companion object {
        fun defaultFolders() = listOf(
            LibraryFolder("/Shared Movies", FolderRole.MOVIES),
            LibraryFolder("/Shared Television Series", FolderRole.TV),
            LibraryFolder("/Recordings", FolderRole.RECORDINGS),
        )

        fun encodeSegment(s: String): String {
            val sb = StringBuilder()
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt() and 0xff
                val ch = c.toChar()
                if (ch.isLetterOrDigit() && c < 128 || ch in "-._~") sb.append(ch) else sb.append("%%%02X".format(c))
            }
            return sb.toString()
        }

        /** "smb://192.168.1.20/Public/Movies", "\\\\192.168.1.20\\Public", "192.168.1.20/" → host, share?, folder? */
        fun parseAddress(raw: String): Triple<String, String?, String?> {
            var s = raw.trim().replace('\\', '/')
            for (p in listOf("smb://", "cifs://", "afp://", "http://", "https://")) if (s.lowercase().startsWith(p)) s = s.substring(p.length)
            s = s.trimStart('/')
            val at = s.indexOf('@'); val slash = s.indexOf('/').let { if (it < 0) s.length else it }
            if (at in 0 until slash) s = s.substring(at + 1)
            val parts = s.split('/').filter { it.isNotEmpty() }
            val host = parts.firstOrNull() ?: return Triple("", null, null)
            return Triple(host, parts.getOrNull(1), if (parts.size > 2) "/" + parts.drop(2).joinToString("/") else null)
        }
    }
}

/** A video file found on an SMB source (or the Shield's drive). */
@Serializable
data class LibraryItem(
    val sourceId: String,
    val path: String,
    val size: Long = 0,
    val modified: Long = 0,
    val role: FolderRole = FolderRole.MOVIES,
    /** Path of the library folder this file was found in (to group TV shows). */
    val rootFolder: String = "/",
) {
    val id: String get() = "$sourceId:$path"
    val fileName: String get() = NasPath.lastComponent(displayPath)
    /** content:// URIs (Shield drive via SAF) decoded to a readable path. */
    val displayPath: String get() = if (path.startsWith("content://")) java.net.URLDecoder.decode(path.substringAfterLast("/document/"), "UTF-8").substringAfter(':') else path
    val folder: String get() = NasPath.parent(path)
    @kotlinx.serialization.Transient
    val cleaned: CleanedTitle = Library.bestTitle(displayPath, role)
    val title: String get() = cleaned.displayTitle
    val year: Int? get() = cleaned.year
    val ext: String get() = VideoFiles.fileExtension(fileName)
}

/** A TV show assembled from episode files (folder structure + SxxEyy markers). */
data class TvShow(val name: String, val seasons: Map<Int, List<TvEpisode>>, val sourceId: String) {
    val id get() = "$sourceId|${TextNorm.normalize(name)}"
    val episodeCount get() = seasons.values.sumOf { it.size }
    val latestModified get() = seasons.values.flatten().maxOfOrNull { it.item.modified } ?: 0
}

data class TvEpisode(val item: LibraryItem, val season: Int, val episode: Int?, val title: String)

enum class LibrarySort(val label: String) { TITLE("Title"), RECENTLY_ADDED("Recently added"), YEAR("Year") }

object Library {
    private val generic = setOf("movie", "video", "film", "main", "feature", "title", "title t00", "title_t00")
    private val titleT = Regex("""^(title|t)[ _]?t?\d+$""")

    /** File name, falling back to the folder name for generic names ("movie.mkv"), borrowing the folder's year. */
    fun bestTitle(path: String, role: FolderRole = FolderRole.MOVIES): CleanedTitle {
        val fileName = NasPath.lastComponent(path)
        if (role == FolderRole.RECORDINGS) {
            val r = RecordingNames.parse(fileName)
            return CleanedTitle(r.title, null, r.episode)
        }
        val fromFile = TitleCleaner.clean(fileName)
        val folderName = NasPath.lastComponent(NasPath.parent(path))
        if (folderName.isEmpty()) return fromFile
        val base = VideoFiles.baseName(fileName).lowercase()
        val looksGeneric = base in generic || base.length <= 2 || titleT.matches(base)
        if (looksGeneric) return TitleCleaner.clean(folderName).copy(episode = fromFile.episode)
        if (fromFile.year == null) {
            val ff = TitleCleaner.clean(folderName)
            if (ff.year != null && TextNorm.normalize(ff.title) == TextNorm.normalize(fromFile.title)) return fromFile.copy(year = ff.year)
        }
        return fromFile
    }

    /** Every word of the query must appear in the title, year or file name. */
    fun filter(items: List<LibraryItem>, query: String): List<LibraryItem> {
        val words = TextNorm.normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return items
        return items.filter { item ->
            val hay = TextNorm.normalize(item.title + " " + (item.year ?: "") + " " + item.fileName)
            words.all { hay.contains(it) }
        }
    }

    fun sortKey(title: String): String {
        val lower = title.lowercase()
        for (a in listOf("the ", "a ", "an ")) if (lower.startsWith(a) && lower.length > a.length) return title.substring(a.length)
        return title
    }

    fun sort(items: List<LibraryItem>, sort: LibrarySort): List<LibraryItem> = when (sort) {
        LibrarySort.TITLE -> items.sortedWith { l, r ->
            val c = NaturalOrder.compare(sortKey(l.title), sortKey(r.title))
            if (c != 0) c else (l.year ?: 0) - (r.year ?: 0)
        }
        LibrarySort.RECENTLY_ADDED -> items.sortedByDescending { it.modified }
        LibrarySort.YEAR -> items.sortedWith(compareByDescending<LibraryItem> { it.year ?: 0 }.thenComparator { l, r -> NaturalOrder.compare(sortKey(l.title), sortKey(r.title)) })
    }

    private val seasonFolder = Regex("""(?i)^(season|series|staffel|saison|s)\s*0*(\d{1,3})$""")

    /** Groups TV-role files into shows: show = first folder below the TV root; season from SxxEyy or "Season N" folder. */
    fun groupShows(items: List<LibraryItem>): List<TvShow> {
        val byShow = LinkedHashMap<String, MutableList<TvEpisode>>()
        val names = HashMap<String, String>()
        val sources = HashMap<String, String>()
        for (item in items.filter { it.role == FolderRole.TV }) {
            val rel = NasPath.components(item.path).drop(NasPath.components(item.rootFolder).size)
            val cleaned = TitleCleaner.clean(item.fileName)
            val showName = if (rel.size >= 2) TitleCleaner.clean(rel[0]).title else cleaned.title
            val se = TitleCleaner.seasonEpisode(cleaned.episode)
            val folderSeason = rel.dropLast(1).drop(1).firstNotNullOfOrNull { seasonFolder.find(it.trim())?.groupValues?.get(2)?.toInt() }
            val season = se?.first ?: folderSeason ?: 1
            val epTitle = episodeTitle(item.fileName) ?: cleaned.displayTitle
            val key = item.sourceId + "|" + TextNorm.normalize(showName)
            names.putIfAbsent(key, showName); sources[key] = item.sourceId
            byShow.getOrPut(key) { mutableListOf() }.add(TvEpisode(item, season, se?.second, epTitle))
        }
        return byShow.map { (key, eps) ->
            val seasons = eps.groupBy { it.season }.toSortedMap().mapValues { (_, list) ->
                list.sortedWith(compareBy<TvEpisode> { it.episode ?: Int.MAX_VALUE }.thenComparator { a, b -> NaturalOrder.compare(a.item.fileName, b.item.fileName) })
            }
            TvShow(names[key]!!, seasons, sources[key]!!)
        }.sortedWith { a, b -> NaturalOrder.compare(sortKey(a.name), sortKey(b.name)) }
    }

    /** "Show.S01E02.The.Pilot.1080p.mkv" → "The Pilot" (text after the episode marker, junk removed). */
    fun episodeTitle(fileName: String): String? {
        val base = VideoFiles.baseName(fileName).replace('_', ' ').replace('.', ' ')
        val m = Regex("""(?i)\bS\d{1,2}E\d{1,3}\b[\s\-]*(.*)$""").find(base) ?: return null
        val rest = m.groupValues[1].trim()
        if (rest.isEmpty()) return null
        val tokens = rest.split(' ').filter { it.isNotEmpty() }
        val cut = tokens.indexOfFirst { TitleCleaner.isJunk(it) || TitleCleaner.yearValue(it) != null }
        val kept = (if (cut >= 0) tokens.take(cut) else tokens).joinToString(" ").trim(' ', '-')
        return kept.ifEmpty { null }
    }
}

/**
 * Recording file names → clean titles. Handles TiviMate's recordings (title from the guide plus a date/time, e.g.
 * "Evening News_2026_10_10_18_00_00.ts", "Evening News - 2026-10-10 - 18-00.ts", "Evening News (Channel 4) 20261010_1800.ts")
 * and this app's / the Mac recorder's own names ("Evening News - S03E12 - Storm Watch.ts", "Evening News - 2026-10-10 1800.ts").
 */
object RecordingNames {
    data class Parsed(val title: String, val recordedAt: LocalDateTime?, val episode: String?, val subtitle: String?)

    private val dateTime = Regex("""(?<!\d)(\d{4})[-_. ](\d{2})[-_. ](\d{2})(?:[ _\-T.]{1,3}(\d{2})[-_.:h ]?(\d{2})(?:[-_.: ]?(\d{2}))?)?(?!\d)""")
    private val compact = Regex("""(?<!\d)(20\d{2})(\d{2})(\d{2})(?:[ _\-T]?(\d{2})(\d{2})(\d{2})?)?(?!\d)""")
    private val sxe = Regex("""(?i)\bS(\d{1,2})\s?E(\d{1,3})\b""")

    fun parse(fileName: String): Parsed {
        var s = VideoFiles.baseName(fileName)
        if (s.endsWith(".ts", true)) s = s.dropLast(3)
        s = s.replace('_', ' ')
        var at: LocalDateTime? = null
        val m = dateTime.find(s) ?: compact.find(s)
        if (m != null) {
            val g = m.groupValues
            at = runCatching {
                LocalDateTime.of(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].ifEmpty { "0" }.toInt(), g[5].ifEmpty { "0" }.toInt(), g.getOrNull(6)?.ifEmpty { "0" }?.toInt() ?: 0)
            }.getOrNull()
            if (at != null) s = s.removeRange(m.range)
        }
        var episode: String? = null
        var subtitle: String? = null
        sxe.find(s)?.let { e ->
            episode = "S%02dE%02d".format(e.groupValues[1].toInt(), e.groupValues[2].toInt())
            val after = s.substring(e.range.last + 1).trim(' ', '-', '.')
            if (after.isNotEmpty()) subtitle = after
            s = s.substring(0, e.range.first)
        }
        // A channel name in brackets/parentheses: "(Channel 4)" / "[BBC One]".
        s = s.replace(Regex("""\s*[\[(][^\])]*[\])]\s*"""), " ")
        // Remaining " - " separated parts: keep the first non-empty part as the title, the rest as sub-title.
        val parts = s.split(Regex("""\s+-\s+|\s+–\s+""")).map { it.trim(' ', '-', '.', ',') }.filter { it.isNotEmpty() }
        var title = parts.firstOrNull() ?: VideoFiles.baseName(fileName)
        if (subtitle == null && parts.size > 1) subtitle = parts.drop(1).joinToString(" - ")
        title = title.replace(Regex("\\s+"), " ").trim()
        if (title.isNotEmpty() && title == title.lowercase()) title = TitleCleaner.capitalise(title)
        return Parsed(title.ifEmpty { "Recording" }, at, episode, subtitle)
    }
}
