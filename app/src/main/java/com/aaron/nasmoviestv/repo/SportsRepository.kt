package com.aaron.nasmoviestv.repo

import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.TextNorm
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.livetv.ChannelCategories
import com.aaron.nasmoviestv.data.AppSettings
import com.aaron.nasmoviestv.core.sports.HomeTeams
import com.aaron.nasmoviestv.core.sports.FavoriteTeam
import com.aaron.nasmoviestv.core.sports.SportsEventName
import com.aaron.nasmoviestv.core.sports.SportsGame
import com.aaron.nasmoviestv.core.sports.SportsLeague
import com.aaron.nasmoviestv.core.sports.SportsLocalStations
import com.aaron.nasmoviestv.core.sports.SportsNetworks
import com.aaron.nasmoviestv.core.sports.SportsTeam
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.Instant

/** Sports tab data: channels from the chosen IPTV categories sorted by league, sports networks, favorite teams, ESPN logos (cached a week). */
class SportsRepository(private val settings: SettingsStore, private val liveTv: LiveTvRepository, private val http: OkHttpClient, cacheDir: File) {
    data class Entry(val channel: LiveChannel, val league: SportsLeague, val localStation: Boolean = false)

    private val folder = File(cacheDir, "SableSports")
    private val _teams = MutableStateFlow<Map<SportsLeague, List<SportsTeam>>>(emptyMap())
    val teams: StateFlow<Map<SportsLeague, List<SportsTeam>>> = _teams
    private val loading = HashSet<SportsLeague>()

    val s get() = settings.value.sports

    data class Candidates(val entries: List<Entry>, val networks: List<Pair<String, LiveChannel>>, val locals: List<Entry> = emptyList(), val assigned: List<Entry> = emptyList())
    private data class CandidateCache(
        val channels: List<LiveChannel>, val categories: List<String>, val hidden: List<String>,
        val added: List<String>, val teams: List<FavoriteTeam>, val leagues: Map<String, LeagueChannelSelection>, val result: Candidates,
    )
    private data class GuideCache(
        val candidates: Candidates, val revision: Instant?, val at: Instant,
        val result: Map<String, List<EpgProgramme>>,
    )
    @Volatile private var candidateCache: CandidateCache? = null
    @Volatile private var guideCache: GuideCache? = null
    data class Dashboard(
        val channelList: List<Pair<String, LiveChannel>> = emptyList(),
        val games: Map<String, SportsGame> = emptyMap(),
        val groups: Map<SportsLeague, List<Entry>> = emptyMap(),
        val now: Map<String, EpgProgramme> = emptyMap(),
        val total: Int = 0,
        val favoriteGames: List<Pair<Entry, SportsGame>> = emptyList(),
        val matchups: Map<SportsLeague, List<Pair<Entry, SportsGame>>> = emptyMap(),
    )

    suspend fun visibleChannels(channels: List<LiveChannel>, settings: AppSettings): List<LiveChannel> =
        withContext(Dispatchers.Default) {
            if (!settings.englishLiveCategoriesOnly && settings.hiddenGuideCategoryIds.isEmpty()) return@withContext channels
            val groups = HashMap<String?, Boolean>()
            channels.filter { channel ->
                ensureActive()
                groups.getOrPut(channel.group) {
                    ChannelCategories.visible(channel.group, settings.englishLiveCategoriesOnly,
                        settings.shownEnglishCategoryIds, settings.hiddenGuideCategoryIds)
                }
            }
        }

    /** Classify each channel only once per playlist/settings change, away from the TV focus thread. */
    suspend fun candidates(channels: List<LiveChannel>, settings: SportsSettings): Candidates =
        withContext(Dispatchers.Default) {
            candidateCache?.let { cached ->
                if (cached.channels === channels && cached.categories == settings.categories &&
                    cached.hidden == settings.hidden && cached.added == settings.added && cached.teams == settings.favoriteTeams && cached.leagues == settings.leagueChannels) return@withContext cached.result
            }
            val wanted = settings.categories.map { it.lowercase() }.toSet()
            val assignedGroups = settings.leagueChannels.values.flatMap { it.categories.orEmpty() }
                .mapTo(HashSet(), LeagueChannelSelection::categoryKey)
            val assigned = mutableListOf<Entry>()
            val hidden = settings.hidden.toSet()
            val added = settings.added.toSet()
            val seen = HashSet<String>()
            val entries = mutableListOf<Entry>()
            val networks = mutableListOf<Pair<String, LiveChannel>>()
            val locals = mutableListOf<Entry>()
            val localLookup = SportsLocalStations.Lookup(settings.favoriteTeams)
            for (c in channels) {
                ensureActive()
                if (c.key in hidden || !seen.add(c.key)) continue
                val group = c.group
                if (group != null) {
                    val manual = LeagueChannelSelection.categoryKey(group) in assignedGroups
                    val automatic = group.lowercase() in wanted
                    if (manual || automatic) {
                        val byName = SportsLeague.classify(c.name)
                        val entry = Entry(c, if (byName != SportsLeague.OTHER) byName else SportsLeague.classify(group))
                        if (automatic) entries += entry
                        if (manual) assigned += entry
                    }
                }
                val network = SportsNetworks.match(c.name) ?: if (c.key in added) "manual:" + c.key else null
                if (network != null) networks += network to c
                if (localLookup.matches(c)) locals += Entry(c, SportsLeague.OTHER, localStation = true)
            }
            Candidates(entries, networks, locals, assigned).also {
                candidateCache = CandidateCache(channels, settings.categories, settings.hidden, settings.added, settings.favoriteTeams, settings.leagueChannels, it)
            }
        }

    data class NextBroadcast(val entry: Entry, val game: SportsGame, val programme: EpgProgramme)
    suspend fun nextBroadcast(channels: List<LiveChannel>, settings: SportsSettings, team: FavoriteTeam): NextBroadcast? =
        withContext(Dispatchers.Default) {
            val league = SportsLeague.entries.firstOrNull { it.label == team.league } ?: return@withContext null
            load(league)
            val at = Instant.now()
            val picked = candidates(channels, settings.copy(favoriteTeams = listOf(team)))
            val pool = (picked.locals + picked.entries + picked.networks.map { (_, c) ->
                Entry(c, SportsLeague.classify(c.name))
            } + picked.assigned).distinctBy { it.channel.key }
                .filter { it.league == league || it.league == SportsLeague.OTHER }

            suspend fun find(pool: List<Entry>): NextBroadcast? {
                var best: NextBroadcast? = null
                for (batch in pool.chunked(48)) {
                    ensureActive()
                    val end = best?.programme?.start?.plusSeconds(1) ?: at.plusSeconds(7 * 86400L)
                    val listings = liveTv.programmes(batch.map { it.channel }, at, end)
                    best = earliestBroadcast(batch, listings, team, at, _teams.value, best)
                }
                return best
            }
            val best = find(pool)
            if (best != null) return@withContext best
            // If the saved guide has no match, ask only a small set of home affiliate feeds for more listings.
            val local = picked.locals.take(6)
            withTimeoutOrNull(10_000L) {
                coroutineScope { local.map { entry -> async { liveTv.fillShortEpg(entry.channel) } }.awaitAll() }
            }
            find(local)
        }

    /** Reuse a fresh snapshot on tab re-entry, but invalidate it when the guide is refreshed or candidates change. */
    suspend fun guideGames(candidates: Candidates, at: Instant, revision: Instant?): Map<String, List<EpgProgramme>> =
        withContext(Dispatchers.Default) {
            guideCache?.let { cached ->
                if (cached.candidates === candidates && cached.revision == revision && !at.isBefore(cached.at) &&
                    at.isBefore(cached.at.plusSeconds(300))) return@withContext cached.result
            }
            val locals = candidates.locals.map { it.channel }.distinctBy { it.key }
            val localKeys = locals.mapTo(HashSet()) { it.key }
            val all = ((candidates.entries + candidates.assigned).map { it.channel } + candidates.networks.map { it.second })
                .distinctBy { it.key }.filterNot { it.key in localKeys }
            buildMap {
                suspend fun addListings(channels: List<LiveChannel>, horizon: Long, local: Boolean) {
                    for (batch in channels.chunked(64)) {
                        ensureActive()
                        for ((key, programmes) in liveTv.programmes(batch, at, at.plusSeconds(horizon))) {
                            val sportsListings = programmes.filterIndexed { index, p ->
                                index < 2 || SportsEventName.teams(SportsEventName.parse(p.title).first) != null ||
                                    p.subtitle?.let(SportsEventName::teams) != null || (local && sportsProgramme(p) && p.desc != null)
                            }
                            if (sportsListings.isNotEmpty()) put(key, sportsListings)
                        }
                    }
                }
                addListings(all, 72 * 3600L, false)
                addListings(locals, 7 * 86400L, true)
            }.also { guideCache = GuideCache(candidates, revision, at, it) }
        }

    /** Rank duplicate networks and parse upcoming/live games off-main; guide data can enrich a first pass. */
    suspend fun dashboard(candidates: Candidates, settings: SportsSettings, favorites: Set<String>,
                          programmes: Map<String, List<EpgProgramme>>, at: Instant,
                          teamDirectory: Map<SportsLeague, List<SportsTeam>>): Dashboard =
        withContext(Dispatchers.Default) {
            val now = programmes.mapNotNull { (key, shows) ->
                shows.firstOrNull { !it.start.isAfter(at) && it.end.isAfter(at) }?.let { key to it }
            }.toMap()
            val added = settings.added.toSet()
            val best = LinkedHashMap<String, LiveChannel>()
            fun priority(c: LiveChannel): Int = (if (c.key in added) 4 else 0) +
                (if (c.key in favorites) 2 else 0) + (if (c.key in now) 1 else 0)
            for ((name, channel) in candidates.networks) {
                ensureActive()
                if (channel.streamURL.isBlank()) continue
                val current = best[name]
                if (current == null || priority(channel) > priority(current)) best[name] = channel
            }
            val channels = best.entries.sortedWith(compareBy<Map.Entry<String, LiveChannel>> { if (it.value.key in favorites) 0 else 1 }
                .thenBy { SportsNetworks.rank[it.key] ?: 999 }.thenBy { it.value.name })
                .map { (n, c) -> (if (n.startsWith("manual:")) c.name else n) to c }
            // Keep guide-backed alternate feeds even when the network grid collapses duplicates.
            val feeds = candidates.networks.filter { it.second.streamURL.isNotBlank() && it.second.key in programmes }
            val sportsChannels = (candidates.locals + candidates.entries + (channels + feeds).map { (_, ch) ->
                Entry(ch, SportsLeague.classify(ch.name))
            } + candidates.assigned).distinctBy { it.channel.key }
            val automaticKeys = (candidates.locals + candidates.entries).mapTo(HashSet()) { it.channel.key }
                .apply { (channels + feeds).forEach { add(it.second.key) } }
            fun allowedInLeague(entry: Entry, game: SportsGame): Boolean =
                (settings.leagueChannels[game.league.name] ?: LeagueChannelSelection())
                    .allows(entry.channel, entry.channel.key in automaticKeys)
            val favoriteGames = mutableListOf<Pair<Entry, SportsGame>>()
            val matchups = mutableListOf<Pair<Entry, SportsGame>>()
            val games = buildMap {
                for (entry in sportsChannels) {
                    ensureActive()
                    val key = entry.channel.key
                    val onNow = now[key]
                    val scheduled = programmes[key].orEmpty().mapNotNull { guideGame(entry, it, at, teamDirectory) }
                    val named = if (entry.localStation) null else game(entry, onNow, at, teamDirectory)
                    val card = scheduled.firstOrNull { it.isLive } ?: named ?: scheduled.firstOrNull()
                    if (card != null) put(key, card)
                    scheduled.forEach { if (allowedInLeague(entry, it)) matchups += entry to it }
                    if (named != null && isHighlightable(named, at) && allowedInLeague(entry, named)) matchups += entry to named
                    if (settings.favoriteTeams.isNotEmpty()) {
                        for (game in scheduled) if (isHighlightable(game, at) &&
                            isFavoriteGame(game, settings.favoriteTeams, teamDirectory)) favoriteGames += entry to game
                        if (named != null && isHighlightable(named, at) &&
                            isFavoriteGame(named, settings.favoriteTeams, teamDirectory)) favoriteGames += entry to named
                    }
                }
            }
            val highlights = favoriteGames
                .distinctBy { (e, g) -> Triple(e.channel.key, g.start, g.away to g.home) }
                .sortedWith(compareByDescending<Pair<Entry, SportsGame>> { it.second.isLive }.thenBy { it.second.start })
            val byLeague = matchups
                .distinctBy { (e, g) -> Triple(e.channel.key, g.start, g.away to g.home) }
                .groupBy { it.second.league }
            Dashboard(channels, games, candidates.entries.groupBy { games[it.channel.key]?.league ?: it.league }, now,
                candidates.entries.size, highlights, byLeague)
        }

    /** Home only shows games verified as current by the EPG, never timed placeholder channels. */
    suspend fun liveFavoriteGames(candidates: Candidates, settings: SportsSettings, at: Instant,
                                  directory: Map<SportsLeague, List<SportsTeam>>): List<Pair<Entry, SportsGame>> =
        withContext(Dispatchers.Default) {
            if (settings.favoriteTeams.isEmpty()) return@withContext emptyList()
            val entries = (candidates.locals + candidates.entries + candidates.networks.map { (_, c) -> Entry(c, SportsLeague.classify(c.name)) })
                .distinctBy { it.channel.key }
            val result = mutableListOf<Pair<Entry, SportsGame>>()
            for (batch in entries.chunked(64)) {
                ensureActive()
                val scheduled = liveTv.programmes(batch.map { it.channel }, at, at.plusSeconds(60))
                for (entry in batch) {
                    val current = scheduled[entry.channel.key]?.firstOrNull { p -> !p.start.isAfter(at) && p.end.isAfter(at) } ?: continue
                    val game = guideGame(entry, current, at, directory) ?: continue
                    if (game.isLive && isFavoriteGame(game, settings.favoriteTeams, directory)) result += entry to game
                }
            }
            result.distinctBy { (_, g) -> Triple(g.league, com.aaron.nasmoviestv.core.TextNorm.normalize(g.away), com.aaron.nasmoviestv.core.TextNorm.normalize(g.home)) }
                .sortedBy { it.second.start }.take(8)
        }

    fun game(e: Entry, now: EpgProgramme?, at: Instant = Instant.now(), directory: Map<SportsLeague, List<SportsTeam>> = _teams.value): SportsGame? {
        if (isReplay(e.channel.name) || (now != null && isReplay(now))) return null
        val (title, time) = SportsEventName.parse(e.channel.name)
        val t = SportsEventName.teams(title) ?: return null
        val start = time?.let { SportsEventName.startDate(it, at) }
        val live = start?.let { SportsEventName.isLive(it, at) } ?: (now != null && SportsEventName.teams(now.title) != null)
        return SportsGame(e.channel.key, resolveLeague(e.league, t, directory), t.away, t.home, t.separator, time, start ?: now?.start?.takeIf { live }, live, now?.desc)
    }

    fun team(name: String, league: SportsLeague): SportsTeam? = matchTeam(name, league, _teams.value)

    companion object {
        private val replayText = Regex("""(?i)\breplay\b|\breair(?:ing|ed)?\b|\brebroadcast\b|\btape[ -]delay\b|^classic games?\b""")
        private fun isReplay(text: String): Boolean = replayText.containsMatchIn(text)
        private fun isReplay(p: EpgProgramme): Boolean =
            p.previouslyShown || isReplay(p.title) || p.subtitle?.let(::isReplay) == true || p.categories.any(::isReplay)

        private val nonGame = Regex("""(?i)\b(?:preview|recap|highlights|pregame|pre-game|postgame|post-game|news|sportscenter|countdown|kickoff show)\b""")
        private val sportsCategory = Regex("""(?i)\b(?:sports|football|basketball|baseball|hockey)\b""")
        private fun sportsProgramme(p: EpgProgramme) =
            SportsLeague.classify(p.title + " " + p.categories.joinToString(" ")) != SportsLeague.OTHER ||
                p.categories.any(sportsCategory::containsMatchIn)

        internal fun guideGame(entry: Entry, p: EpgProgramme, at: Instant, directory: Map<SportsLeague, List<SportsTeam>> = emptyMap()): SportsGame? {
            if (!p.end.isAfter(at) || isReplay(p) || isReplay(entry.channel.name)) return null
            if (nonGame.containsMatchIn(p.title) || p.subtitle?.let(nonGame::containsMatchIn) == true) return null
            val title = SportsEventName.parse(p.title).first
            val metadata = listOfNotNull(p.title, p.subtitle, p.categories.joinToString(" ")).joinToString(" ")
            val explicit = SportsLeague.classify(metadata)
            val hint = if (explicit != SportsLeague.OTHER) explicit else entry.league
            if (hint == SportsLeague.NCAAF && Regex("(?i)basketball|baseball|soccer|volleyball").containsMatchIn(metadata)) return null
            if (hint == SportsLeague.NCAAB && Regex("(?i)women|wncaab|girls|football|baseball|soccer|volleyball").containsMatchIn(metadata)) return null
            if (hint == SportsLeague.NFL && Regex("(?i)hockey|nhl|florida panthers|boston bruins").containsMatchIn(metadata)) return null
            val t = p.subtitle?.let(SportsEventName::teams)?.takeIf { entry.localStation }
                ?: SportsEventName.teams(title) ?: p.subtitle?.let(SportsEventName::teams)
                ?: (if (entry.localStation && sportsProgramme(p)) descriptionMatchup(p.desc, hint, directory) else null)
                ?: return null
            val league = resolveLeague(hint, t, directory)
            if (entry.localStation && (!sportsProgramme(p) && league == SportsLeague.OTHER ||
                    matchTeam(t.away, league, directory) == null || matchTeam(t.home, league, directory) == null)) return null
            return SportsGame(entry.channel.key, league, t.away, t.home, t.separator, null, p.start,
                !p.start.isAfter(at), p.desc)
        }

        private fun descriptionMatchup(desc: String?, league: SportsLeague, directory: Map<SportsLeague, List<SportsTeam>>): SportsEventName.Teams? {
            if (league == SportsLeague.OTHER || desc == null) return null
            val normalized = " " + TextNorm.normalize(desc) + " "
            val teams = (directory[league].orEmpty() + offlineTeams[league].orEmpty()).distinctBy { it.displayName }
            val hits = teams.mapNotNull { team ->
                normalized.indexOf(" " + TextNorm.normalize(team.displayName) + " ").takeIf { it >= 0 }?.let { it to team }
            }.sortedBy { it.first }
            if (hits.size != 2) return null
            val between = normalized.substring(hits[0].first, hits[1].first)
            if (!Regex("""\b(?:face|faces|host|hosts|visit|visits|take on|takes on|play|plays|vs|at|against|meet|meets)\b""").containsMatchIn(between)) return null
            return SportsEventName.Teams(hits[0].second.displayName, hits[1].second.displayName, "vs")
        }

        internal fun earliestBroadcast(entries: List<Entry>, listings: Map<String, List<EpgProgramme>>,
                                      favorite: FavoriteTeam, now: Instant,
                                      directory: Map<SportsLeague, List<SportsTeam>> = emptyMap(),
                                      existing: NextBroadcast? = null): NextBroadcast? {
            var best = existing
            val comparator = compareBy<NextBroadcast>({ it.programme.start }, { !it.entry.localStation }, { it.entry.channel.name })
            for (entry in entries) for (p in listings[entry.channel.key].orEmpty()) {
                if (!p.start.isAfter(now) || best?.programme?.start?.isBefore(p.start) == true) continue
                val game = guideGame(entry, p, now, directory) ?: continue
                if (game.league.label != favorite.league || !isFavoriteGame(game, listOf(favorite), directory)) continue
                val result = NextBroadcast(entry, game, p)
                if (best == null || comparator.compare(result, best) < 0) best = result
            }
            return best
        }

        internal fun isHighlightable(game: SportsGame, at: Instant): Boolean =
            game.isLive || (game.start?.let { it.isAfter(at) } == true)

        private val offlineTeams = mapOf(
            SportsLeague.NHL to listOf(
                SportsTeam("Boston Bruins", "Bruins", "Bruins", "Boston", "BOS", logo = "https://a.espncdn.com/i/teamlogos/nhl/500/bos.png"),
                SportsTeam("Florida Panthers", "Panthers", "Panthers", "Florida", "FLA", logo = "https://a.espncdn.com/i/teamlogos/nhl/500/fla.png"),
            ),
            SportsLeague.NFL to listOf(
                SportsTeam("Carolina Panthers", "Panthers", "Panthers", "Carolina", "CAR", logo = "https://a.espncdn.com/i/teamlogos/nfl/500/car.png"),
                SportsTeam("New Orleans Saints", "Saints", "Saints", "New Orleans", "NO"),
            ),
        )

        internal fun resolveLeague(hint: SportsLeague, pair: SportsEventName.Teams, directory: Map<SportsLeague, List<SportsTeam>>): SportsLeague {
            val sides = listOf(HomeTeams.clean(pair.away), HomeTeams.clean(pair.home))
            if ("florida panthers" in sides || ("panthers" in sides && sides.any { it in setOf("bruins", "boston bruins", "hurricanes", "carolina hurricanes") })) return SportsLeague.NHL
            if (hint != SportsLeague.OTHER) return hint
            val exact = HomeTeams.clubs.filter { HomeTeams.clean(it.name) in sides && !it.league.name.startsWith("NCAA") }
                .map { it.league }.distinct()
            if (exact.size == 1) return exact.single()
            val both = SportsLeague.entries.filter {
                it != SportsLeague.OTHER && matchTeam(pair.away, it, directory) != null && matchTeam(pair.home, it, directory) != null
            }
            return both.singleOrNull() ?: SportsLeague.OTHER
        }

        private fun matchTeam(name: String, league: SportsLeague, directory: Map<SportsLeague, List<SportsTeam>>): SportsTeam? =
            if (league == SportsLeague.OTHER) SportsLeague.entries.asSequence().filter { it != SportsLeague.OTHER }
                .mapNotNull { matchTeam(name, it, directory) }.distinctBy { it.displayName }.toList().singleOrNull()
            else HomeTeams.clubs.firstOrNull { it.league == league && HomeTeams.clean(name) in it.labels }?.favorite?.team
                ?: SportsTeam.match(name, directory[league].orEmpty()) ?: SportsTeam.match(name, offlineTeams[league].orEmpty())

        internal fun isFavoriteGame(game: SportsGame, favorites: List<FavoriteTeam>, directory: Map<SportsLeague, List<SportsTeam>>): Boolean {
            if (favorites.mapNotNull(HomeTeams::club).any { HomeTeams.matches(game, it, directory) }) return true
            val choices = favorites.filter { HomeTeams.club(it) == null }.filter { it.league == game.league.label || game.league == SportsLeague.OTHER }
            if (choices.isEmpty()) return false
            fun matches(name: String): Boolean {
                if (game.league == SportsLeague.OTHER) {
                    // Do not guess a league based on a favorite's bare nickname.
                    val key = com.aaron.nasmoviestv.core.TextNorm.normalize(name)
                    return choices.count { it.id == key } == 1
                }
                val canonical = matchTeam(name, game.league, directory)?.displayName
                val key = com.aaron.nasmoviestv.core.TextNorm.normalize(canonical ?: name)
                return choices.any { it.id == key } || (canonical == null && SportsTeam.match(name, choices.map { it.team }) != null)
            }
            return matches(game.away) || matches(game.home)
        }
    }

    fun toggleTeam(team: SportsTeam, league: SportsLeague) = settings.update { st ->
        val id = com.aaron.nasmoviestv.core.TextNorm.normalize(team.displayName)
        val list = st.sports.favoriteTeams
        val favorite = FavoriteTeam(league.label, team)
        val keep = list.filterNot { it.recordKey == favorite.recordKey }
        st.copy(sports = st.sports.copy(favoriteTeams = if (keep.size == list.size) list + favorite else keep,
            autoTeams = st.sports.autoTeams - favorite.recordKey))
    }
    fun hide(key: String) = settings.update { it.copy(sports = it.sports.copy(hidden = (it.sports.hidden + key).distinct(), added = it.sports.added - key)) }
    fun unhide(key: String) = settings.update { it.copy(sports = it.sports.copy(hidden = it.sports.hidden - key)) }
    fun toggleAdded(key: String) = settings.update { st ->
        val a = st.sports.added
        st.copy(sports = st.sports.copy(added = if (key in a) a - key else a + key, hidden = st.sports.hidden - key))
    }
    private fun editLeague(league: SportsLeague, edit: (LeagueChannelSelection) -> LeagueChannelSelection) = settings.update { st ->
        val config = st.sports.leagueChannels
        st.copy(sports = st.sports.copy(leagueChannels = config + (league.name to edit(config[league.name] ?: LeagueChannelSelection()))))
    }
    fun toggleLeagueCategory(league: SportsLeague, name: String) = editLeague(league) { it.toggleCategory(name) }
    fun resetLeagueCategories(league: SportsLeague) = editLeague(league) { it.copy(categories = null) }
    fun setLeagueChannelRemoved(league: SportsLeague, key: String, removed: Boolean) = editLeague(league) {
        it.copy(removedChannelKeys = if (removed) it.removedChannelKeys + key else it.removedChannelKeys - key)
    }

    fun setCategories(names: List<String>) = settings.update { it.copy(sports = it.sports.copy(categories = names)) }

    suspend fun load(league: SportsLeague) {
        if (league == SportsLeague.OTHER) { listOf(SportsLeague.NFL, SportsLeague.NBA, SportsLeague.NHL, SportsLeague.MLB).forEach { load(it) }; return }
        val path = league.espnPath ?: return
        synchronized(loading) { if (_teams.value.containsKey(league) || !loading.add(league)) return }
        try {
            val list = withContext(Dispatchers.IO) {
                val file = File(folder, league.name + ".json")
                val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < 7 * 86_400_000L
                if (fresh) runCatching { AppJson.decodeFromString(ListSerializer(SportsTeam.serializer()), file.readText()) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
                val body = runCatching {
                    http.newCall(Request.Builder().url("https://site.api.espn.com/apis/site/v2/sports/$path/teams?limit=1000").build()).execute().use { it.body?.string() }
                }.getOrNull()
                val parsed = body?.let { SportsTeam.parseESPN(it) }.orEmpty()
                if (parsed.isNotEmpty()) { folder.mkdirs(); runCatching { file.writeText(AppJson.encodeToString(ListSerializer(SportsTeam.serializer()), parsed)) } }
                else if (file.exists()) return@withContext runCatching { AppJson.decodeFromString(ListSerializer(SportsTeam.serializer()), file.readText()) }.getOrDefault(emptyList())
                parsed
            }
            if (list.isNotEmpty()) _teams.update { it + (league to list) }
        } finally { synchronized(loading) { loading.remove(league) } }
    }
}
