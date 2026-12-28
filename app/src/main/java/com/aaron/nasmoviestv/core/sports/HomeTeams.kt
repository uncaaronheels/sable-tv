package com.aaron.nasmoviestv.core.sports

import com.aaron.nasmoviestv.core.TextNorm

data class Club(val league: SportsLeague, val slug: String, val name: String, val nickname: String,
                val location: String, val code: String, val primary: String, val secondary: String,
                val aliases: Set<String> = emptySet()) {
    val favorite = FavoriteTeam(league.label, SportsTeam(name, nickname, nickname, location, code, primary, secondary,
        "https://a.espncdn.com/i/teamlogos/" + (if (league.name.startsWith("NCAA")) "ncaa" else league.name.lowercase()) + "/500/$slug.png"))
    val labels = (aliases + listOf(name, nickname, location, code)).map(TextNorm::normalize).toSet()
}

object HomeTeams {
    val clubs = listOf(
        Club(SportsLeague.NFL, "car", "Carolina Panthers", "Panthers", "Carolina", "CAR", "0085CA", "BFC0BF"),
        Club(SportsLeague.NFL, "pit", "Pittsburgh Steelers", "Steelers", "Pittsburgh", "PIT", "FFB612", "101010"),
        Club(SportsLeague.NHL, "car", "Carolina Hurricanes", "Hurricanes", "Carolina", "CAR", "CC0000", "111111", setOf("Canes")),
        Club(SportsLeague.MLB, "atl", "Atlanta Braves", "Braves", "Atlanta", "ATL", "13274F", "CE1141"),
        Club(SportsLeague.NBA, "cha", "Charlotte Hornets", "Hornets", "Charlotte", "CHA", "1D1160", "1DA8A1"),
        Club(SportsLeague.NCAAB, "153", "North Carolina Tar Heels", "Tar Heels", "North Carolina", "UNC", "7BAFD4", "13294B", setOf("UNC Tar Heels")),
        Club(SportsLeague.NCAAF, "2026", "App State Mountaineers", "Mountaineers", "App State", "APP", "FFCC00", "222222",
            setOf("Appalachian State", "Appalachian State Mountaineers", "Appalachian St", "App St"))
    )
    val favorites = clubs.map { it.favorite }
    private val prefix = Regex("""^(?:(?:nfl|nba|nhl|mlb|ncaaf|ncaab|college football|college basketball|live|[0-9]+) )+""")
    fun clean(s: String) = TextNorm.normalize(s).replace(prefix, "")
    fun club(f: FavoriteTeam) = clubs.firstOrNull { it.favorite.id == f.id && it.league.label == f.league }

    // Require an exact side, never a substring like "Florida Panthers" or "North Carolina State".
    fun matches(game: SportsGame, club: Club, directory: Map<SportsLeague, List<SportsTeam>>): Boolean {
        if (game.league != club.league) return false
        val sides = listOf(clean(game.away), clean(game.home))
        return sides.indices.any { i ->
            val side = sides[i]
            val opponent = sides[1-i]
            if (side !in club.labels || side == "mountaineers") return@any false
            if (side in setOf("panthers", "carolina", "car", "hurricanes", "canes")) {
                // NHL Winnipeg and NFL New York both use Jets. The nickname pair alone is insufficient.
                if (opponent in setOf("jets", "giants", "cardinals", "rangers") && club.league == SportsLeague.NFL) return@any false
                val known = directory[club.league].orEmpty() + favorites.filter { it.league == club.league.label }.map { it.team }
                val exact = known.any { t -> listOfNotNull(t.displayName, t.nickname, t.abbreviation, t.shortDisplayName)
                    .any { TextNorm.normalize(it) == opponent } }
                val fallback = when (club.league) {
                    SportsLeague.NFL -> setOf("saints","new orleans saints","falcons","atlanta falcons","buccaneers","tampa bay buccaneers","bills","buffalo bills")
                    SportsLeague.NHL -> setOf("bruins","boston bruins","florida panthers","panthers","rangers","new york rangers")
                    else -> emptySet()
                }
                return@any exact || opponent in fallback
            }
            true
        }
    }
}
