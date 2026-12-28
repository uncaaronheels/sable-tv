package com.aaron.nasmoviestv.core.sports

import com.aaron.nasmoviestv.core.TextNorm
import com.aaron.nasmoviestv.core.livetv.ChannelCategories
import com.aaron.nasmoviestv.core.livetv.LiveChannel

/** Find local affiliates from existing playlist metadata, never by channel number alone. */
internal object SportsLocalStations {
    private val affiliates = Regex("""\b(?:ABC|CBS|FOX|NBC|CW|MYTV|LOCAL)\s*\d*\b""", RegexOption.IGNORE_CASE)
    private val callsByMarket = mapOf(
        "raleigh" to setOf("WRAL", "WNCN", "WRAZ", "WTVD"),
        "atlanta" to setOf("WSB", "WAGA", "WXIA", "WANF"),
        "charlotte" to setOf("WBTV", "WSOC", "WCNC", "WJZY", "WCCB", "WMYT"),
        "new orleans" to setOf("WWL", "WDSU", "WGNO", "WVUE", "WNOL"),
        "pittsburgh" to setOf("KDKA", "WTAE", "WPXI", "WPGH", "WPKD"),
        "miami" to setOf("WFOR", "WTVJ", "WSVN", "WPLG", "WBFS"),
        "sunrise" to setOf("WSFL", "WPLG"),
    )
    private val marketByTeam = mapOf(
        "north carolina tar heels" to setOf("raleigh", "durham", "chapel hill"),
        "app state mountaineers" to setOf("boone", "charlotte"),
        "carolina panthers" to setOf("charlotte"),
        "carolina hurricanes" to setOf("raleigh", "durham"),
        "florida panthers" to setOf("miami", "fort lauderdale", "sunrise"),
        "new england patriots" to setOf("boston", "providence"),
        "golden state warriors" to setOf("san francisco", "oakland"),
        "tampa bay buccaneers" to setOf("tampa", "st petersburg"),
        "tampa bay lightning" to setOf("tampa", "st petersburg"),
        "tampa bay rays" to setOf("tampa", "st petersburg"),
    )

    class Lookup(favorites: List<FavoriteTeam>) {
        private val cities = favorites.flatMap { favorite ->
            marketByTeam[favorite.id] ?: setOfNotNull(favorite.team.location?.let(TextNorm::normalize)?.takeIf { it.length >= 4 })
        }.toSet()
        private val callSigns = cities.flatMap { callsByMarket[it].orEmpty() }.map(TextNorm::normalize).toSet()

        fun matches(ch: LiveChannel): Boolean {
            if (cities.isEmpty() || ChannelCategories.is247(ch.group) || ChannelCategories.is247(ch.name)) return false
            val label = listOfNotNull(ch.name, ch.tvgName, ch.tvgID).joinToString(" ")
            val words = " " + TextNorm.normalize(label) + " "
            if (callSigns.any { words.contains(" $it ") }) return true
            if (!affiliates.containsMatchIn(label)) return false
            return cities.any { words.contains(" $it ") }
        }
    }
}
