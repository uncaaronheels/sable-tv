package com.aaron.nasmoviestv.repo

import com.aaron.nasmoviestv.NASMoviesApp
import com.aaron.nasmoviestv.core.TextNorm
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.recording.*
import com.aaron.nasmoviestv.core.sports.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.UUID

val FavoriteTeam.recordKey get() = "$league:$id"

internal fun gameKey(game: SportsGame, directory: Map<SportsLeague, List<SportsTeam>>): String {
    fun canonical(name: String): String {
        val side = HomeTeams.clean(name)
        val club = HomeTeams.clubs.firstOrNull { it.league == game.league && side in it.labels && side != "mountaineers" }
        if (club != null) return club.favorite.id
        val matches = directory[game.league].orEmpty().filter { team ->
            listOfNotNull(team.displayName, team.shortDisplayName, team.nickname, team.abbreviation).any { TextNorm.normalize(it) == side }
        }
        return matches.singleOrNull()?.let { TextNorm.normalize(it.displayName) } ?: side
    }
    return game.league.name + ":" + listOf(canonical(game.away), canonical(game.home)).sorted().joinToString("|")
}

typealias Broadcast = SportsRepository.NextBroadcast

class GameFinder(private val app: NASMoviesApp) {
    private val lock = Mutex()
    val status = MutableStateFlow("Waiting for guide")
    @Volatile private var live = emptyMap<String, List<Broadcast>>()

    fun enable(favorite: FavoriteTeam, enabled: Boolean) = app.settings.update { state ->
        val keys = state.sports.autoTeams
        state.copy(sports = state.sports.copy(autoTeams = if (enabled) keys + favorite.recordKey else keys - favorite.recordKey))
    }

    fun alternatives(key: String): List<LiveChannel> {
        val now = Instant.now()
        val feeds = live[key].orEmpty()
        if (feeds.none { it.entry.channel.key == key && it.programme.end > now }) return emptyList()
        return feeds.filter { it.programme.start <= now && it.programme.end > now }
            .map { it.entry.channel }.filter { it.key != key }
    }

    fun index(groups: List<List<Broadcast>>) {
        live = buildMap {
            for (group in groups) for (feed in group) if (feed.game.isLive) put(feed.entry.channel.key, group)
        }
    }

    fun groups(board: SportsRepository.Dashboard, listings: Map<String, List<com.aaron.nasmoviestv.core.livetv.EpgProgramme>>,
               at: Instant): List<List<Broadcast>> {
        val directory = app.sports.teams.value
        val stars = app.liveTv.favorites.value.toSet() + app.settings.value.sports.favoriteChannelsByCategory.values.flatten()
        val enabled = app.settings.value.playlists.filter { it.enabled }.mapTo(hashSetOf()) { it.id }
        val broadcasts = board.matchups.values.flatten().mapNotNull { (entry, game) ->
            val ch = entry.channel
            if (ch.streamURL.isBlank() || ch.playlistID !in enabled) return@mapNotNull null
            val p = listings[ch.key]?.firstOrNull { it.start == game.start } ?: return@mapNotNull null
            val verified = SportsRepository.guideGame(entry, p, at, directory) ?: return@mapNotNull null
            Broadcast(entry, verified, p)
        }.distinctBy { it.entry.channel.key to it.programme.start }
        return broadcasts.groupBy { gameKey(it.game, directory) to it.programme.start }.values.map { feeds ->
            feeds.sortedWith(compareBy<Broadcast>({ it.entry.channel.key !in stars }, { !it.entry.localStation }, { it.entry.channel.name }))
        }.sortedBy { it.first().programme.start }
    }

    suspend fun scan(): Unit = lock.withLock {
        val settings = app.settings.value
        val selected = settings.sports.favoriteTeams.filter { it.recordKey in settings.sports.autoTeams }
        if (selected.isEmpty()) { status.value = "Automatic recording off"; return@withLock }
        status.value = "Checking listings…"
        try {
            val channels = withTimeoutOrNull(15000) { app.liveTv.channels.first { it.isNotEmpty() } }
                ?: run { status.value = "Waiting for playlist"; return@withLock }
            val repo = app.sports
            // The guide remains usable offline even if the ESPN directory cannot be refreshed.
            selected.mapNotNull(HomeTeams::club).map { it.league }.distinct().forEach { league ->
                if (league !in repo.teams.value) app.scope.launch { repo.load(league) }
            }
            val pool = repo.candidates(repo.visibleChannels(channels, settings), settings.sports)
            val at = Instant.now()
            val guide = repo.guideGames(pool, at, app.liveTv.status.value.lastRefresh)
            val board = repo.dashboard(pool, settings.sports, emptySet(), guide, at, repo.teams.value)
            val groups = groups(board, guide, at)
            index(groups)
            var conflicts = 0
            var count = 0
            for (feeds in groups) {
                currentCoroutineContext().ensureActive()
                val first = feeds.first()
                val game = first.game
                if (game.league == SportsLeague.OTHER || !SportsRepository.isFavoriteGame(game, selected, repo.teams.value)) continue
                if (app.settings.value.sports != settings.sports) break
                val identity = gameKey(game, repo.teams.value)
                val id = identity + "@" + first.programme.start
                val pad = settings.recorder.padding
                val programme = first.programme.let { p ->
                    if (p.stop == null) p.copy(stop = p.start.plusSeconds(3 * 3600L)) else p
                }
                val rule = RecordingRule.once(programme, first.entry.channel, null, settings.recorder.defaultDestination)
                    .copy(id = "sport-" + UUID.nameUUIDFromBytes(id.toByteArray()),
                        padding = RecordingPadding(maxOf(pad.before, 120.0), maxOf(pad.after, 1800.0)),
                        matchup = identity, gameFeeds = feeds.map { it.entry.channel.key })
                when (app.recorder.bookGame(rule)) {
                    "conflict" -> conflicts++
                    "booked" -> count++
                }
            }
            status.value = "$count booked · $conflicts conflicts · " + java.time.LocalTime.now().toString().take(5)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { status.value = "Guide scan failed · retry pending"; android.util.Log.e("GameFinder", "Scan failed", e) }
    }
}
