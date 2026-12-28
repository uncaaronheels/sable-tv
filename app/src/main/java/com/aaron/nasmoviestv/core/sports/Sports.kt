package com.aaron.nasmoviestv.core.sports

import com.aaron.nasmoviestv.core.TextNorm
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Port of the iPhone Sports tab logic (SportsView.swift). */
enum class SportsLeague(val label: String, val short: String, val color: Long, val espnPath: String?) {
    NFL("NFL", "NFL", 0xFF1E5BD8, "football/nfl"),
    NBA("NBA", "NBA", 0xFFF26B1D, "basketball/nba"),
    NHL("NHL", "NHL", 0xFF9AA7B8, "hockey/nhl"),
    MLB("MLB", "MLB", 0xFFE0313B, "baseball/mlb"),
    NCAAB("NCAA Basketball", "NCAA BB", 0xFFF5A524, "basketball/mens-college-basketball"),
    NCAAF("NCAA Football", "NCAA FB", 0xFF2EAF5C, "football/college-football"),
    OTHER("Other", "Other", 0xFF8E6CF0, null);

    companion object {
        /** College before pro so "NCAA Football" never lands in NFL. */
        fun classify(text: String): SportsLeague {
            val t = " " + text.uppercase().replace("|", " ").replace(":", " ").replace("-", " ").replace("_", " ") + " "
            fun has(vararg w: String) = w.any { t.contains(it) }
            return when {
                has("NCAAF", "NCAA FOOTBALL", "COLLEGE FOOTBALL", " CFB ", "CFB ") -> NCAAF
                has("NCAAB", "NCAA BASKETBALL", "COLLEGE BASKETBALL", " CBB ", "MARCH MADNESS") -> NCAAB
                has("NFL", "REDZONE", "RED ZONE") -> NFL
                has("NBA") -> NBA
                has("NHL") -> NHL
                has("MLB") -> MLB
                else -> OTHER
            }
        }
    }
}

@Serializable
data class SportsTeam(
    val displayName: String, val shortDisplayName: String? = null, val nickname: String? = null, val location: String? = null,
    val abbreviation: String? = null, val color: String? = null, val alternateColor: String? = null, val logo: String? = null,
) {
    companion object {
        /** Best team for a name from a channel title ("Bills", "Buffalo Bills", "BUF", "Michigan"). */
        fun match(raw: String, teams: List<SportsTeam>): SportsTeam? {
            val n = TextNorm.normalize(raw.replace(Regex("""^#?\d+\s+"""), ""))
            if (n.isEmpty()) return null
            val padded = " $n "
            var best: Pair<SportsTeam, Int>? = null
            for (t in teams) {
                val full = TextNorm.normalize(t.displayName)
                val keys = listOfNotNull(full, t.shortDisplayName?.let(TextNorm::normalize), t.nickname?.let(TextNorm::normalize)).filter { it.isNotEmpty() }
                val loc = t.location?.let(TextNorm::normalize)
                val score = when {
                    n in keys -> 1000 + n.length
                    t.abbreviation != null && t.abbreviation.lowercase() == n && n.length <= 4 -> 900
                    loc != null && loc == n -> if (teams.count { it.location?.let(TextNorm::normalize) == n } == 1) 800 else 0
                    padded.contains(" $full ") -> 500 + full.length
                    else -> keys.filter { it.length >= 4 && padded.contains(" $it ") }.maxByOrNull { it.length }?.let { 100 + it.length } ?: 0
                }
                if (score > 0 && score > (best?.second ?: 0)) best = t to score
            }
            return best?.first
        }

        fun parseESPN(json: String): List<SportsTeam> = runCatching {
            val root = Json.parseToJsonElement(json) as JsonObject
            (root["sports"] as JsonArray).flatMap { sp -> ((sp as JsonObject)["leagues"] as JsonArray).flatMap { lg -> ((lg as JsonObject)["teams"] as? JsonArray).orEmpty() } }
                .mapNotNull { w ->
                    val t = (w as? JsonObject)?.get("team") as? JsonObject ?: return@mapNotNull null
                    fun s(k: String) = (t[k] as? JsonPrimitive)?.content?.takeIf { it != "null" && it.isNotEmpty() }
                    val name = s("displayName") ?: return@mapNotNull null
                    val logo = ((t["logos"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("href")?.let { (it as? JsonPrimitive)?.content }
                    SportsTeam(name, s("shortDisplayName"), s("name") ?: s("nickname"), s("location"), s("abbreviation"), s("color"), s("alternateColor"), logo)
                }
        }.getOrDefault(emptyList())
    }
}

@Serializable
data class FavoriteTeam(val league: String, val team: SportsTeam) {
    val id: String get() = TextNorm.normalize(team.displayName)
}

data class SportsGame(
    val channelKey: String, val league: SportsLeague, val away: String, val home: String, val separator: String,
    val time: String?, val start: Instant?, val isLive: Boolean, val description: String?,
)

object SportsNetworks {
    val aliases: List<Pair<String, List<String>>> = listOf(
        "NFL Network" to listOf("NFL NETWORK", "NFLN"), "NFL RedZone" to listOf("NFL REDZONE", "REDZONE", "NFL RED ZONE", "RED ZONE"),
        "ESPN" to listOf("ESPN"), "ESPN2" to listOf("ESPN2", "ESPN 2"), "ESPNU" to listOf("ESPNU", "ESPN U"), "ESPNews" to listOf("ESPNEWS", "ESPN NEWS"),
        "ESPN Deportes" to listOf("ESPN DEPORTES"), "SEC Network" to listOf("SEC NETWORK", "SECN", "SEC"), "ACC Network" to listOf("ACC NETWORK", "ACCN", "ACC"),
        "Big Ten Network" to listOf("BIG TEN NETWORK", "BTN", "BIG TEN", "B1G NETWORK"), "Pac-12 Network" to listOf("PAC 12 NETWORK", "PAC12 NETWORK", "PAC 12", "PAC12"),
        "Longhorn Network" to listOf("LONGHORN NETWORK", "LHN"), "FS1" to listOf("FS1", "FOX SPORTS 1", "FOX SPORTS1"), "FS2" to listOf("FS2", "FOX SPORTS 2", "FOX SPORTS2"),
        "Fox Soccer Plus" to listOf("FOX SOCCER PLUS", "FOX SOCCER+"), "NBA TV" to listOf("NBA TV", "NBATV"), "MLB Network" to listOf("MLB NETWORK", "MLBN", "MLB NETWORK STRIKE ZONE"),
        "NHL Network" to listOf("NHL NETWORK", "NHLN"), "Golf Channel" to listOf("GOLF CHANNEL", "GOLF", "GOLF TV"), "Tennis Channel" to listOf("TENNIS CHANNEL", "TENNIS"),
        "CBS Sports Network" to listOf("CBS SPORTS NETWORK", "CBSSN", "CBS SPORTS"), "CBS Sports HQ" to listOf("CBS SPORTS HQ"),
        "beIN Sports" to listOf("BEIN SPORTS", "BEIN SPORT", "BEIN", "BEIN SPORTS USA"), "beIN Sports en Español" to listOf("BEIN SPORTS EN ESPANOL", "BEIN SPORTS ESPANOL", "BEIN ESPANOL"),
        "TNT Sports" to listOf("TNT SPORTS", "TNT"), "Olympic Channel" to listOf("OLYMPIC CHANNEL"), "YES Network" to listOf("YES NETWORK", "YES"), "NESN" to listOf("NESN"),
        "SNY" to listOf("SNY"), "MSG" to listOf("MSG", "MSG NETWORK"), "Marquee Sports Network" to listOf("MARQUEE SPORTS NETWORK", "MARQUEE"),
        "Outdoor Channel" to listOf("OUTDOOR CHANNEL"), "Big Ten Plus" to listOf("BIG TEN PLUS", "B1G+"),
    )
    private val lookup: Map<String, String> = buildMap { for ((n, l) in aliases) for (a in l) put(a, n) }
    private val drop = setOf("EAST", "WEST", "US", "USA", "HD", "FHD", "UHD", "SD", "4K", "HEVC", "BACKUP", "ALT", "1080P", "720P", "1080", "720", "60FPS", "50FPS", "RAW", "TV")
    val rank: Map<String, Int> = aliases.mapIndexed { i, p -> p.first to i }.toMap()
    private val accents = Regex("\\p{M}+")
    private val qualifiers = Regex("""\[[^\]]*\]|\([^)]*\)""")
    private val otherCharacters = Regex("[^A-Z0-9+]+")
    private val prefixes = setOf("US", "USA")

    fun normalize(raw: String): String {
        var t = Normalizer.normalize(SportsEventName.stripPrefix(raw), Normalizer.Form.NFD).replace(accents, "").uppercase()
        t = t.replace("&", " AND ").replace(qualifiers, " ").replace(otherCharacters, " ")
        val w = t.split(" ").filter { it.isNotEmpty() }.toMutableList()
        while (w.isNotEmpty() && w.last() in drop) w.removeAt(w.lastIndex)
        while (w.isNotEmpty() && w.first() in prefixes) w.removeAt(0)
        return w.joinToString(" ")
    }

    fun match(channelName: String): String? {
        val n = normalize(channelName)
        if (n.isEmpty()) return null
        return lookup[n] ?: lookup["$n TV"]
    }
}

object SportsEventName {
    private fun re(s: String, p: String, with: String) = s.replace(Regex(p), with)
    private val letters = Regex("[A-Za-z]{2}")

    fun parse(raw: String): Pair<String, String?> {
        val name = raw.replace('\u00A0', ' ')
        val time = findTime(name)
        var s = name
        if (time != null) s = s.replace(time, " ")
        s = re(s, """\[[^\]]*\]|\([^)]*\)|\{[^}]*\}""", " ")
        s = stripPrefix(s)
        Regex("""^[^:|]{1,40}?(?::|\s\|\s|\s[-–]\s)""").find(s)?.let { m ->
            val head = m.value; val rest = s.substring(m.range.last + 1).trim()
            val label = Regex("""\d|NFL|NBA|NHL|MLB|NCAA|NCAAF|NCAAB|CFB|CBB|PPV|EVENT|LEAGUE|PASS|TICKET|GAME|SUNDAY|MONDAY|TUESDAY|WEDNESDAY|THURSDAY|FRIDAY|SATURDAY|NIGHT|ESPN|PEACOCK|PRIME|PARAMOUNT|SPORTS|FOOTBALL|BASKETBALL|HOCKEY|BASEBALL|COLLEGE""", RegexOption.IGNORE_CASE).containsMatchIn(head)
            if (label && letters.containsMatchIn(rest)) s = rest
        }
        s = clean(s)
        if (!letters.containsMatchIn(s)) { s = clean(stripPrefix(name)); if (s.isEmpty()) s = name.trim() }
        return s to time
    }

    data class Teams(val away: String, val home: String, val separator: String)
    fun teams(title: String): Teams? {
        val m = Regex("""^\s*(.+?)\s+(vs\.?|v\.?|at|@)\s+(.+?)\s*$""", RegexOption.IGNORE_CASE).find(title) ?: return null
        fun tidy(x: String) = x.trim(' ', '-', '–', '|', ':', ',', '.')
        val away = tidy(m.groupValues[1]); val home = tidy(m.groupValues[3])
        if (!letters.containsMatchIn(away) || !letters.containsMatchIn(home) || away.length > 40 || home.length > 40) return null
        val sep = m.groupValues[2].lowercase()
        return Teams(away, home, if (sep.startsWith("v")) "vs" else if (sep == "@") "@" else "at")
    }

    private val zones = mapOf("ET" to "America/New_York", "EST" to "America/New_York", "EDT" to "America/New_York", "CT" to "America/Chicago", "CST" to "America/Chicago",
        "CDT" to "America/Chicago", "MT" to "America/Denver", "MST" to "America/Denver", "PT" to "America/Los_Angeles", "PST" to "America/Los_Angeles",
        "PDT" to "America/Los_Angeles", "UK" to "Europe/London", "BST" to "Europe/London", "GMT" to "GMT", "UTC" to "GMT")

    fun startDate(text: String, now: Instant = Instant.now(), local: ZoneId = ZoneId.systemDefault()): Instant? {
        val t = text.uppercase()
        val zone = Regex("""\b(ET|EST|EDT|CT|CST|CDT|MT|MST|PT|PST|PDT|UK|BST|GMT|UTC)\b""").find(t)?.let { zones[it.value]?.let(ZoneId::of) } ?: local
        // LocalDate.ofInstant is API 34; Shield TV uses older Android versions.
        var date = now.atZone(zone).toLocalDate()
        Regex("""(\d{4})-(\d{2})-(\d{2})""").find(t)?.let { m -> runCatching { date = LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) } }
            ?: Regex("""\b(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?""").find(t)?.let { m ->
                val y = m.groupValues[3].toIntOrNull()?.let { if (it < 100) 2000 + it else it } ?: date.year
                runCatching { date = LocalDate.of(y, m.groupValues[1].toInt(), m.groupValues[2].toInt()) }
            }
        val timePart = t.replace(Regex("""\d{4}-\d{2}-\d{2}|\b\d{1,2}/\d{1,2}(?:/\d{2,4})?"""), " ")
        val m = Regex("""(\d{1,2})(?::(\d{2}))?\s*([AP])?\.?M?""").find(timePart) ?: return null
        val hr = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull(); val ampm = m.groupValues[3].ifEmpty { null }
        if (ampm == null && minute == null) return null
        var hour = hr
        if (ampm == "P" && hour < 12) hour += 12
        if (ampm == "A" && hour == 12) hour = 0
        if (hour >= 24 || (minute ?: 0) >= 60) return null
        return LocalDateTime.of(date, java.time.LocalTime.of(hour, minute ?: 0)).atZone(zone).toInstant()
    }

    /** On now: started and less than 3½ hours ago. */
    fun isLive(start: Instant, now: Instant = Instant.now()) = !now.isBefore(start) && now.epochSecond - start.epochSecond < 3.5 * 3600

    fun findTime(s: String): String? {
        val zone = """(?:\s*(?:ET|EST|EDT|CT|CST|CDT|MT|MST|PT|PST|PDT|UK|GMT|UTC|BST))?"""
        val patterns = listOf(
            """\b\d{4}-\d{2}-\d{2}(?:[ T]\d{1,2}:\d{2})?""",
            """\b\d{1,2}/\d{1,2}(?:/\d{2,4})?\s*[-,@]?\s*\d{1,2}:\d{2}(?:\s*[AaPp]\.?[Mm]\.?)?$zone""",
            """\b\d{1,2}(?::\d{2})?\s*[AaPp]\.?[Mm]\.?$zone""",
            """\b\d{1,2}:\d{2}$zone""",
            """\b\d{1,2}/\d{1,2}(?:/\d{2,4})?\b""",
        )
        for (p in patterns) Regex(p).find(s)?.let { return it.value.trim() }
        return null
    }

    private val prefixPattern = Regex("""^(?:\|\s*[A-Za-z]{2,4}\s*\||[A-Z]{2,3}\s*[:|]|(?:USA|US|UK|CA|CAN)\b\s*[-:|]?)\s*""")

    fun stripPrefix(s: String): String {
        var t = s.trim()
        while (true) { val m = prefixPattern.find(t) ?: break; if (m.value.isEmpty()) break; t = t.substring(m.value.length) }
        return t
    }

    fun clean(s: String): String {
        var t = re(s, """(?i)\b(?:HD|FHD|UHD|SD|4K|HEVC|H\.?26[45]|1080[pi]?|720p|60fps|50fps)\b""", " ")
        t = t.replace("*", " ")
        t = re(t, """\s+""", " ")
        t = re(t, """^[\s\-–|:@,.]+|[\s\-–|:@,.]+$""", "")
        return t
    }
}
