package com.aaron.nasmoviestv.core.livetv

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class M3UPlaylist(val epgURLs: List<String>, val channels: List<LiveChannel>)

/** Parses #EXTM3U playlists; tolerant of IPTV dialects. Port of M3UParser.swift. */
object M3UParser {
    fun isStreamUrl(url: String): Boolean = url.toHttpUrlOrNull() != null || runCatching {
        val uri = java.net.URI(url)
        val scheme = uri.scheme?.lowercase()
        scheme in setOf("rtsp", "rtsps", "rtmp", "rtmps", "udp", "rtp", "mms", "srt") &&
            !uri.rawAuthority.isNullOrBlank()
    }.getOrDefault(false)

    fun parse(text: String, playlistID: String): M3UPlaylist {
        val epg = mutableListOf<String>()
        val channels = mutableListOf<LiveChannel>()
        var pending: Map<String, String> = emptyMap()
        var pendingTitle: String? = null
        var pendingGroup: String? = null
        var userAgent: String? = null
        var referrer: String? = null
        val used = HashSet<String>()
        val body = text.removePrefix("\uFEFF")
        for (raw in body.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTM3U") -> {
                    val attrs = attributes(line.substring(7))
                    for (k in listOf("url-tvg", "x-tvg-url", "tvg-url")) attrs[k]?.split(',')?.forEach {
                        val u = it.trim(); if (u.isNotEmpty() && u !in epg) epg.add(u)
                    }
                }
                line.startsWith("#EXTINF:") -> {
                    val (attrPart, title) = splitTitle(line.substring(8))
                    pending = attributes(attrPart); pendingTitle = title
                }
                line.startsWith("#EXTGRP:") -> pendingGroup = line.substring(8).trim()
                line.startsWith("#EXTVLCOPT:") -> {
                    val opt = line.substring(11)
                    optionValue(opt, "http-user-agent")?.let { userAgent = it }
                    (optionValue(opt, "http-referrer") ?: optionValue(opt, "http-referer"))?.let { referrer = it }
                }
                line.startsWith("#") -> {}
                else -> {
                    val url = line
                    if (!isStreamUrl(url)) continue
                    val tvgName = nonEmpty(pending["tvg-name"])
                    val name = (nonEmpty(pendingTitle) ?: tvgName ?: fallbackName(url)).trim()
                    val tvgID = nonEmpty(pending["tvg-id"])
                    val base = "$playlistID|${tvgID ?: name}"
                    var key = base; var n = 2
                    while (key in used) { key = "$base#$n"; n++ }
                    used.add(key)
                    val number = (pending["tvg-chno"] ?: pending["channel-number"] ?: pending["tvg-num"])?.trim()?.toIntOrNull()
                    channels.add(
                        LiveChannel(
                            key = key, playlistID = playlistID, name = name, tvgID = tvgID, tvgName = tvgName,
                            logo = nonEmpty(pending["tvg-logo"] ?: pending["logo"]),
                            group = nonEmpty(pending["group-title"]) ?: nonEmpty(pendingGroup),
                            number = number, streamURL = url,
                            catchup = nonEmpty(pending["catchup"] ?: pending["catchup-type"]),
                            catchupDays = (pending["catchup-days"] ?: pending["timeshift"])?.toIntOrNull(),
                            catchupSource = nonEmpty(pending["catchup-source"]),
                            userAgent = nonEmpty(pending["user-agent"]) ?: userAgent,
                            referrer = referrer, sortIndex = channels.size,
                        ),
                    )
                    pending = emptyMap(); pendingTitle = null; pendingGroup = null; userAgent = null; referrer = null
                }
            }
        }
        return M3UPlaylist(epg, channels)
    }

    /** `-1 tvg-id="a" group-title="News, Local",Channel Name` → (attributes, "Channel Name"). */
    fun splitTitle(s: String): Pair<String, String> {
        var quote: Char? = null
        var previous: Char? = null
        for (i in s.indices) {
            val c = s[i]
            if (quote != null) {
                if (c == quote) quote = null
            } else {
                if (c == ',') return s.substring(0, i) to s.substring(i + 1).trim()
                if ((c == '"' || c == '\'') && previous == '=') quote = c
            }
            if (!c.isWhitespace()) previous = c
        }
        return s to ""
    }

    fun attributes(s: String): Map<String, String> {
        val out = HashMap<String, String>()
        var i = 0
        while (i < s.length) {
            while (i < s.length && s[i].isWhitespace()) i++
            val ks = i
            while (i < s.length && s[i] != '=' && !s[i].isWhitespace()) i++
            val key = s.substring(ks, i).lowercase()
            while (i < s.length && s[i].isWhitespace()) i++
            if (i >= s.length || s[i] != '=') continue
            i++
            while (i < s.length && s[i].isWhitespace()) i++
            val value: String
            if (i < s.length && (s[i] == '"' || s[i] == '\'')) {
                val q = s[i]; i++
                val vs = i
                while (i < s.length && s[i] != q) i++
                value = s.substring(vs, minOf(i, s.length)); i++
            } else {
                val vs = i
                while (i < s.length && !s[i].isWhitespace()) i++
                value = s.substring(vs, i)
            }
            if (key.isNotEmpty()) out[key] = value
        }
        return out
    }

    private fun optionValue(option: String, name: String): String? =
        if (option.lowercase().startsWith("$name=")) option.substring(name.length + 1) else null

    private fun nonEmpty(s: String?): String? = s?.trim()?.ifEmpty { null }

    private fun fallbackName(url: String): String {
        val last = url.substringBefore('?').trimEnd('/').substringAfterLast('/').substringBeforeLast('.')
        return last.ifEmpty { url }
    }
}

/** Name normalisation for EPG matching and search (ChannelNames in M3UParser.swift). */
object ChannelNames {
    private val quality = setOf("hd", "fhd", "uhd", "sd", "4k", "hq", "lq", "hevc", "h265", "1080p", "720p", "50fps", "60fps", "raw", "backup", "plus1")
    private val prefix = Regex("""^\s*(\[[a-z]{2,4}\]|[a-z]{2,4}\s*[:|])\s*""")

    /** "US: CNN HD ᴴᴰ" → "cnn"; "Channel 4 News (East)" → "channel4newseast". */
    private val bareUsPrefix = Regex("""^\s*(?:usa|us)\s+(?!network\b)(?=[\p{L}\p{N}])""")

    fun normalize(name: String): String {
        var s = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKD).replace(Regex("\\p{Mn}+"), "").lowercase()
        prefix.find(s)?.let { s = s.removeRange(it.range) }
        bareUsPrefix.find(s)?.let { s = s.removeRange(it.range) }
        val tokens = s.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val kept = tokens.filter { it !in quality }
        return (kept.ifEmpty { tokens }).joinToString("")
    }

    fun initials(name: String): String {
        val words = name.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.size >= 2) {
            val a = words[0].first().toString()
            val b = words.drop(1).firstOrNull { it.first().isDigit() }?.first()?.toString() ?: words[1].first().toString()
            return (a + b).uppercase()
        }
        return name.take(2).uppercase()
    }
}

/** Playlist channel → XMLTV channel id: tvg-id first (case-insensitive), then normalised names (ChannelMapper). */
object ChannelMapper {
    class EpgIndex {
        val ids = HashSet<String>()
        val byName = HashMap<String, String>()
        private val ambiguousNames = HashSet<String>()
        private fun addName(name: String, id: String) {
            if (name.isEmpty() || name in ambiguousNames) return
            val old = byName[name]
            if (old != null && old != id) { byName.remove(name); ambiguousNames.add(name) } else byName[name] = id
        }
        fun add(ch: EpgChannel) {
            val id = ch.id.lowercase()
            ids.add(id)
            for (n in ch.displayNames) {
                val norm = ChannelNames.normalize(n)
                addName(norm, id)
            }
            val idNorm = ChannelNames.normalize(ch.id.replace('.', ' '))
            addName(idNorm, id)
        }
    }

    fun epgID(channel: LiveChannel, index: EpgIndex, smart: Boolean = true): String? {
        val tvg = channel.tvgID?.lowercase()?.ifEmpty { null }
        if (tvg != null && tvg in index.ids) return tvg
        for (cand in if (smart) listOfNotNull(channel.tvgName, channel.name) else emptyList()) {
            val norm = ChannelNames.normalize(cand)
            if (norm.isNotEmpty()) index.byName[norm]?.let { return it }
        }
        if (tvg != null && index.ids.isEmpty()) return tvg
        return null
    }
}
