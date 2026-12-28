package com.aaron.nasmoviestv.core.livetv

import com.aaron.nasmoviestv.core.IsoInstant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant

/** One channel from an M3U playlist or an Xtream account (LiveChannel in M3UParser.swift). */
@Serializable
data class LiveChannel(
    /** Stable key, unique across playlists: "<playlistID>|<tvg-id or name>". */
    val key: String,
    val playlistID: String,
    val name: String,
    val tvgID: String? = null,
    val tvgName: String? = null,
    val logo: String? = null,
    val group: String? = null,
    val number: Int? = null,
    val streamURL: String,
    val hlsURL: String? = null,
    val catchup: String? = null,
    val catchupDays: Int? = null,
    val catchupSource: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null,
    val sortIndex: Int = 0,
) {
    val initials: String get() = ChannelNames.initials(name)
}

/** A <programme> from an XMLTV guide (EPGProgramme in XMLTV.swift; same JSON keys for the recorder API). */
@Serializable
data class EpgProgramme(
    val channelID: String,
    val start: IsoInstant,
    val stop: IsoInstant? = null,
    val title: String,
    val subtitle: String? = null,
    val desc: String? = null,
    val categories: List<String> = emptyList(),
    val season: Int? = null,
    val episode: Int? = null,
    val episodeLabel: String? = null,
    val isNew: Boolean = false,
    val previouslyShown: Boolean = false,
    val icon: String? = null,
    val guideSourceName: String? = null,
) {
    val id: String get() = "$channelID@${start.epochSecond}"
    val end: Instant get() = stop ?: start.plusSeconds(1800)
    fun progress(now: Instant): Double {
        val total = (end.epochSecond - start.epochSecond).toDouble()
        if (total <= 0) return 0.0
        return ((now.epochSecond - start.epochSecond) / total).coerceIn(0.0, 1.0)
    }
}

data class EpgChannel(val id: String, val displayNames: List<String>, val icon: String?)

/** A playlist the user added (PlaylistSource in LiveTVSources.swift). Secrets live in EncryptedSharedPreferences. */
@Serializable
data class PlaylistSource(
    val id: String,
    val name: String,
    val kind: Kind,
    val xtreamServer: String? = null,
    val xtreamUsername: String? = null,
    val useHeaderEPG: Boolean = true,
    val enabled: Boolean = true,
    val userAgent: String? = null,
    /** Explicit opt-in for an older provider requiring insecure TLS or HTTPS-to-HTTP fallback. */
    val allowInsecureConnection: Boolean = false,
) {
    @Serializable
    enum class Kind(val label: String) {
        @SerialName("m3uURL") M3U_URL("M3U link"),
        @SerialName("m3uFile") M3U_FILE("M3U file"),
        @SerialName("xtream") XTREAM("Xtream Codes login"),
    }
}

@Serializable
data class PlaylistSecrets(
    val m3uURL: String? = null,
    val xtreamPassword: String? = null,
    /** Extra XMLTV guide URLs (.xml or .xml.gz). */
    val epgURLs: List<String> = emptyList(),
)

@Serializable
data class ResolvedPlaylist(
    val source: PlaylistSource,
    val secrets: PlaylistSecrets,
    val fileContents: String? = null,
) {
    val xtreamAccount: XtreamAccount?
        get() {
            if (source.kind != PlaylistSource.Kind.XTREAM) return null
            val server = source.xtreamServer ?: return null
            val user = source.xtreamUsername ?: return null
            val pass = secrets.xtreamPassword ?: return null
            return XtreamAccount(server, user, pass, source.allowInsecureConnection)
        }
}

/** A standalone XMLTV guide source merged into the guide (in addition to playlist guides). */
@Serializable
data class GuideSource(val id: String, val name: String, val enabled: Boolean = true)

object StableHash {
    fun fnv1a(s: String): String {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (b in s.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toLong() and 0xff)
            h *= 0x100000001b3L
        }
        return java.lang.Long.toUnsignedString(h, 16)
    }
}

/** Published, opt-in XMLTV links. Never fetched until the user saves a guide. */
object GuideCatalog {
    val feeds = listOf(
        "EPGTalk US" to "https://epgtalk.com/US_guide.xml.gz",
        "EPGTalk US Local" to "https://epgtalk.com/US_local_guide.xml.gz",
        "EPGTalk Sports" to "https://epgtalk.com/Sports_guide.xml.gz",
        "US-EPG" to "https://vcicio.github.io/US-EPG/merged_epg.xml.gz",
        "EPGShare01 US Local" to "https://epgshare01.online/epgshare01/epg_ripper_US_LOCALS1.xml.gz",
        "EPG.pw USA" to "https://epg.pw/xmltv/epg_US.xml.gz",
    )
    val durations = listOf(2, 3, 7, 14)
    fun days(value: Int) = if (value in durations) value else 7
    fun publicFeed(url: String): Boolean = runCatching { java.net.URI(url).host?.lowercase() in setOf("epgtalk.com", "www.epgtalk.com", "raw.githubusercontent.com", "vcicio.github.io", "epgshare01.online", "epg.pw") }.getOrDefault(false)
}
