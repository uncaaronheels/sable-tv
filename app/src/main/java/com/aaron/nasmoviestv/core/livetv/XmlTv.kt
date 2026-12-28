package com.aaron.nasmoviestv.core.livetv

import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream

/** XMLTV timestamps "YYYYMMDDhhmmss +hhmm" (seconds/minutes/offset optional; no offset = UTC). Port of XMLTVDate. */
object XmlTvDate {
    fun parse(raw: String): Instant? {
        val s = raw.trim()
        var i = 0
        val digits = StringBuilder()
        while (i < s.length && s[i].isDigit()) { digits.append(s[i]); i++ }
        if (digits.length < 8) return null
        fun num(a: Int, n: Int) = if (digits.length >= a + n) digits.substring(a, a + n).toInt() else 0
        val rest = s.substring(i).trim()
        var offset = 0
        if (rest.isNotEmpty() && (rest[0] == '+' || rest[0] == '-')) {
            val od = rest.substring(1).filter { it.isDigit() }
            val sign = if (rest[0] == '-') -1 else 1
            if (od.length >= 4) offset = (od.substring(0, 2).toInt() * 3600 + od.substring(2, 4).toInt() * 60) * sign
            else if (od.isNotEmpty()) offset = od.take(2).toInt() * 3600 * sign
        }
        return runCatching {
            LocalDateTime.of(num(0, 4), num(4, 2), num(6, 2), num(8, 2), num(10, 2), num(12, 2)).toInstant(ZoneOffset.UTC).minusSeconds(offset.toLong())
        }.getOrNull()
    }
}

/** xmltv_ns "1.4.0/1" (zero-based) and onscreen "S02E05". */
object EpisodeNumber {
    data class Parsed(val season: Int?, val episode: Int?, val label: String?)
    private val onscreen = Regex("""[Ss](\d{1,3})\s*[Ee](\d{1,4})""")

    fun parse(system: String?, value: String): Parsed {
        val v = value.trim()
        if (system == "xmltv_ns") {
            val parts = v.split('.').map { it.split('/').first().trim() }
            val s = parts.getOrNull(0)?.toIntOrNull()?.plus(1)
            val e = parts.getOrNull(1)?.toIntOrNull()?.plus(1)
            return Parsed(s, e, label(s, e))
        }
        if (system == null || system == "onscreen" || system == "SxxExx") {
            onscreen.find(v)?.let { m ->
                val s = m.groupValues[1].toInt(); val e = m.groupValues[2].toInt()
                return Parsed(s, e, label(s, e))
            }
            return Parsed(null, null, v.ifEmpty { null })
        }
        return Parsed(null, null, null)
    }

    fun label(s: Int?, e: Int?): String? = when {
        s != null && e != null -> "S%02dE%02d".format(s, e)
        e != null -> "E%02d".format(e)
        s != null -> "S%02d".format(s)
        else -> null
    }
}

/**
 * Streaming XMLTV reader (pull parser), works for .xml and .xml.gz (auto-detected by the gzip magic bytes).
 * Programmes outside [keepFrom, keepUntil] are skipped. Port of XMLTVParser (callbacks per channel/programme).
 */
class XmlTvParser(
    private val newParser: () -> XmlPullParser,
    var keepFrom: Instant = Instant.MIN,
    var keepUntil: Instant = Instant.MAX,
) {
    var channelCount = 0; private set
    var programmeCount = 0; private set

    fun parse(input: InputStream, onChannel: (EpgChannel) -> Unit, onProgramme: (EpgProgramme) -> Unit) {
        val stream = maybeGunzip(input)
        val p = newParser()
        runCatching { p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false) }
        runCatching { p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        p.setInput(stream, null)

        var chId: String? = null; var chNames = mutableListOf<String>(); var chIcon: String? = null
        var inProg = false; var skip = false
        var pc = ""; var pStart: Instant? = null; var pStop: Instant? = null
        var title = ""; var sub: String? = null; var desc: String? = null; val cats = mutableListOf<String>()
        var season: Int? = null; var episode: Int? = null; var epLabel: String? = null
        var isNew = false; var prev = false; var icon: String? = null; var epSystem: String? = null
        val text = StringBuilder()
        var depth = 0
        var closedTV = false

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    depth++
                    text.setLength(0)
                    when (p.name) {
                        "channel" -> if (!inProg && depth <= 2) { chId = p.getAttributeValue(null, "id") ?: ""; chNames = mutableListOf(); chIcon = null }
                        "programme" -> {
                            val start = p.getAttributeValue(null, "start")?.let(XmlTvDate::parse)
                            val stop = p.getAttributeValue(null, "stop")?.let(XmlTvDate::parse)
                            val ch = p.getAttributeValue(null, "channel")
                            inProg = true
                            if (start != null && ch != null) {
                                skip = (stop ?: start.plusSeconds(4 * 3600)) < keepFrom || start > keepUntil
                                pc = ch; pStart = start; pStop = stop
                            } else skip = true
                            title = ""; sub = null; desc = null; cats.clear(); season = null; episode = null; epLabel = null
                            isNew = false; prev = false; icon = null
                        }
                        "icon" -> { val src = p.getAttributeValue(null, "src"); if (inProg) icon = src else if (chId != null) chIcon = src }
                        "episode-num" -> epSystem = p.getAttributeValue(null, "system")
                        "new" -> if (inProg) isNew = true
                        "previously-shown" -> if (inProg) prev = true
                    }
                }
                XmlPullParser.TEXT -> text.append(p.text)
                XmlPullParser.END_TAG -> {
                    val value = text.toString().trim()
                    val name = p.name
                    if (name == "tv" && depth == 1) closedTV = true
                    if (!inProg && chId != null) {
                        if (name == "display-name" && value.isNotEmpty()) chNames.add(value)
                        if (name == "channel") { onChannel(EpgChannel(chId!!, chNames, chIcon)); channelCount++; chId = null }
                    } else if (inProg) {
                        when (name) {
                            "title" -> if (title.isEmpty() && value.isNotEmpty()) title = value
                            "sub-title" -> if (sub == null && value.isNotEmpty()) sub = value
                            "desc" -> if (desc == null && value.isNotEmpty()) desc = value
                            "category" -> if (value.isNotEmpty() && value !in cats) cats.add(value)
                            "episode-num" -> {
                                val e = EpisodeNumber.parse(epSystem, value)
                                if (season == null && e.season != null) season = e.season
                                if (episode == null && e.episode != null) episode = e.episode
                                if (e.label != null && (epLabel == null || (e.season != null && epLabel?.startsWith("S") == false))) epLabel = e.label
                            }
                            "programme" -> {
                                if (!skip && pStart != null) {
                                    onProgramme(EpgProgramme(pc, pStart!!, pStop, title.ifEmpty { "Untitled" }, sub, desc, cats.toList(), season, episode, epLabel, isNew, prev, icon))
                                    programmeCount++
                                }
                                inProg = false
                            }
                        }
                    }
                    depth--
                    text.setLength(0)
                }
            }
            ev = p.next()
        }
        require(closedTV) { "Incomplete XMLTV guide" }
    }

    companion object {
        fun maybeGunzip(input: InputStream): InputStream {
            val b = if (input.markSupported()) input else BufferedInputStream(input, 64 * 1024)
            b.mark(4)
            val m1 = b.read(); val m2 = b.read()
            b.reset()
            return if (m1 == 0x1f && m2 == 0x8b) BufferedInputStream(GZIPInputStream(b, 64 * 1024), 64 * 1024) else b
        }
    }
}

/** Geometry helpers for the guide grid (GuideTimeline.swift). Only current+future times are shown on TV. */
object GuideTime {
    fun floorToHalfHour(i: Instant): Instant = Instant.ofEpochSecond(Math.floorDiv(i.epochSecond, 1800L) * 1800L)

    private const val LOOKAHEAD_BUCKET = 12 * 3600L
    fun browseCacheStart(window: Instant): Instant =
        Instant.ofEpochSecond(Math.floorDiv(window.epochSecond, LOOKAHEAD_BUCKET) * LOOKAHEAD_BUCKET)

    // A 12-hour bucket plus a six-hour overlap contains any six-hour screen
    // beginning within that bucket, without creating a day of Compose boxes.
    fun browseCacheEnd(start: Instant): Instant = start.plusSeconds(LOOKAHEAD_BUCKET + 6 * 3600L)

    fun adjacentWindow(start: Instant, end: Instant, live: Instant, horizon: Instant, forward: Boolean): Instant? =
        if (forward) end.takeIf { it.isBefore(horizon) && it.isAfter(start) }
        else maxOf(live, start.minusSeconds(6 * 3600L)).takeIf { it.isBefore(start) }

    /** Avoid remote lookups for old windows and for rows that already have coverage to the end. */
    fun needsProviderListings(programmes: List<EpgProgramme>, from: Instant, to: Instant, now: Instant): Boolean =
        !from.isAfter(now.plusSeconds(36 * 3600L)) &&
            programmes.none { it.start.isBefore(to) && it.end.isAfter(from) && !it.end.isBefore(to.minusSeconds(1800)) }

    data class Cell(val programme: EpgProgramme?, val start: Instant, val end: Instant)

    /** Cells covering [from, to): programmes clipped to the window, gaps filled with "No information". */
    fun cells(programmes: List<EpgProgramme>, from: Instant, to: Instant): List<Cell> {
        if (!from.isBefore(to)) return emptyList()
        val out = mutableListOf<Cell>()
        var cursor = from
        for (p in programmes.sortedBy { it.start }) {
            val pEnd = p.end
            if (!pEnd.isAfter(from) || !p.start.isBefore(to)) continue
            val e = minOf(pEnd, to)
            if (!e.isAfter(cursor)) continue
            val start = maxOf(maxOf(p.start, from), cursor)
            if (start.isAfter(cursor)) out += Cell(null, cursor, start)
            out += Cell(p, start, e)
            cursor = e
        }
        if (cursor.isBefore(to)) out += Cell(null, cursor, to)
        return out
    }
}
