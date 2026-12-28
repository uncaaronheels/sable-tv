package com.aaron.nasmoviestv.ui.sports

import com.aaron.nasmoviestv.ui.tabEntry
import com.aaron.nasmoviestv.repo.recordKey
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.rememberCoroutineScope
import com.aaron.nasmoviestv.core.recording.JobStatus
import com.aaron.nasmoviestv.core.sports.SportsEventName
import com.aaron.nasmoviestv.ui.library.PlayLauncherHost
import com.aaron.nasmoviestv.ui.library.rememberPlayLauncher
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.livetv.ChannelCategories
import com.aaron.nasmoviestv.core.sports.SportsGame
import com.aaron.nasmoviestv.core.sports.SportsLeague
import com.aaron.nasmoviestv.core.sports.SportsTeam
import com.aaron.nasmoviestv.core.sports.FavoriteTeam
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.aaron.nasmoviestv.core.TextNorm
import com.aaron.nasmoviestv.repo.SportsRepository
import com.aaron.nasmoviestv.repo.LeagueChannelSelection
import com.aaron.nasmoviestv.ui.components.SettingRow
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.Route
import com.aaron.nasmoviestv.ui.components.AppDialog
import com.aaron.nasmoviestv.ui.components.ChannelLogo
import com.aaron.nasmoviestv.ui.components.EmptyState
import com.aaron.nasmoviestv.ui.components.MenuOption
import com.aaron.nasmoviestv.ui.components.OptionsDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.RecordFlowHost
import com.aaron.nasmoviestv.ui.components.rememberRecordFlow
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.TvTextField
import com.aaron.nasmoviestv.ui.components.rememberFocusMemory
import com.aaron.nasmoviestv.ui.library.ScreenHeader
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.toast
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFmt = DateTimeFormatter.ofPattern("h:mm a").withZone(ZoneId.systemDefault())

private val dateChipFmt = DateTimeFormatter.ofPattern("EEE, MMM d")
private val dateFmt = DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a").withZone(ZoneId.systemDefault())
private val leagueTabs = listOf(SportsLeague.NFL, SportsLeague.NHL, SportsLeague.NBA, SportsLeague.MLB, SportsLeague.NCAAB, SportsLeague.NCAAF)
private fun SportsLeague.tabLabel() = when (this) {
    SportsLeague.NCAAB -> "College Basketball"
    SportsLeague.NCAAF -> "College Football"
    else -> short
}

private const val CHANNELS_CATEGORY = "sports-channels"

private data class SportsCardMenu(
    val channel: LiveChannel,
    val game: SportsGame?,
    val category: String,
)

/** Sports-only watchlist, channel grid, league schedules, and Multiview. */
@Composable
fun SportsScreen(selectedLeague: SportsLeague? = null) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    val repo = app.sports
    val settings by app.settings.state.collectAsState()
    val channels by app.liveTv.channels.collectAsState()
    val teams by repo.teams.collectAsState()
    val favKeys by app.liveTv.favorites.collectAsState()
    val guideStatus by app.liveTv.status.collectAsState()
    val league = selectedLeague?.name
    val leagueBack = remember { FocusRequester() }
    val fm = rememberFocusMemory(league?.let { "sports:league:$it" } ?: "sports", initial = leagueBack.takeIf { selectedLeague != null })
    val prefs = remember { ctx.getSharedPreferences("sports_ui", 0) }
    var hidden by remember { mutableStateOf(prefs.getBoolean("hidden", false)) }
    var showLive by rememberSaveable { mutableStateOf(false) }
    var showMyTeams by rememberSaveable { mutableStateOf(true) }
    val showTeams = selectedLeague == null && showMyTeams
    var sportDay by rememberSaveable(league) { mutableStateOf<Long?>(null) }
    val showChannels = selectedLeague == null && !showLive
    var picker by remember { mutableStateOf(false) }
    var leaguePicker by remember { mutableStateOf<SportsLeague?>(null) }
    var center by remember { mutableStateOf(false) }
    var teamPage by remember { mutableStateOf<FavoriteTeam?>(null) }
    var scanTeam by remember { mutableStateOf<FavoriteTeam?>(null) }
    var menu by remember { mutableStateOf<SportsCardMenu?>(null) }
    val recordFlow = rememberRecordFlow()
    val recordedFiles by app.library.recordings.collectAsState()
    val recorder by app.recorder.state.collectAsState()
    val (recordedLauncher, playRecorded) = rememberPlayLauncher()
    val scope = rememberCoroutineScope()
    var focusedChannel by remember { mutableStateOf<String?>(null) }
    var multiviewOpen by rememberSaveable { mutableStateOf(false) }
    var multiviewInitial by remember { mutableStateOf<LiveChannel?>(null) }
    fun openMultiview(channel: LiveChannel? = null) {
        multiviewInitial = channel
        multiviewOpen = true
    }

    val sports = settings.sports
    val visibleChannels by produceState(emptyList<LiveChannel>(), channels, settings.englishLiveCategoriesOnly,
        settings.shownEnglishCategoryIds, settings.hiddenGuideCategoryIds) {
        value = repo.visibleChannels(channels, settings)
    }
    val candidates by produceState<SportsRepository.Candidates?>(null, visibleChannels, sports.categories, listOf(sports.added, sports.hidden, sports.favoriteTeams, sports.leagueChannels)) {
        value = repo.candidates(visibleChannels, sports)
    }
    val schedule by produceState<Map<String, List<EpgProgramme>>>(emptyMap(), candidates, guideStatus.lastRefresh) {
        val source = candidates ?: return@produceState
        value = emptyMap()
        while (true) {
            val refreshed = try { repo.guideGames(source, Instant.now(), guideStatus.lastRefresh) } catch (e: Exception) {
                ensureActive()
                null
            }
            if (refreshed != null) value = refreshed
            delay(5 * 60_000L)
        }
    }
    val now by produceState(Instant.now()) {
        while (true) {
            delay(60_000L)
            value = Instant.now()
        }
    }
    val dashboard by produceState(SportsRepository.Dashboard(), candidates, schedule, sports, favKeys, teams, now) {
        val source = candidates ?: return@produceState
        value = repo.dashboard(source, sports, favKeys.toSet() + sports.favoriteChannelsByCategory[CHANNELS_CATEGORY].orEmpty(), schedule, now, teams)
    }
    val finderGroups by produceState(emptyList<List<com.aaron.nasmoviestv.repo.Broadcast>>(), dashboard, schedule, teams, now) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { app.finder.groups(dashboard, schedule, now) }
        app.finder.index(value)
    }
    val nowMap = dashboard.now
    val category = league ?: CHANNELS_CATEGORY
    val categoryFavorites = remember(sports.favoriteChannelsByCategory, category) {
        sports.favoriteChannelsByCategory[category].orEmpty().toSet()
    }
    val chanList = remember(dashboard.channelList, categoryFavorites) {
        dashboard.channelList.sortedWith(compareBy(
            { (_, ch) -> ChannelCategories.is247(ch.group) || ChannelCategories.is247(ch.name) },
            { (_, ch) -> ch.key !in categoryFavorites },
        ))
    }
    val channelSections = remember(chanList) {
        val (regular, loops) = chanList.partition { (_, ch) ->
            !ChannelCategories.is247(ch.group) && !ChannelCategories.is247(ch.name)
        }
        listOf("Sports networks & live feeds" to regular, "24/7 feeds" to loops).filter { it.second.isNotEmpty() }
    }
    val sportsQueue = remember(chanList) { chanList.map { it.second } }
    val games = dashboard.games
    val myGames = dashboard.favoriteGames
    val teamRecordings by produceState(emptyList<com.aaron.nasmoviestv.core.LibraryItem>(), recordedFiles, recorder.recorded, sports.favoriteTeams, teams) {
        value = if (selectedLeague != null || sports.favoriteTeams.isEmpty()) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val resultsByPath = buildMap {
                for (r in recorder.recorded) if (r.status == JobStatus.COMPLETED) {
                    listOfNotNull(r.nasPath, r.localPath, r.contentUri).forEach { put(it, r) }
                }
            }
            recordedFiles.asSequence().filter { file ->
                ensureActive()
                val recorded = resultsByPath[file.path] ?: resultsByPath[file.displayPath]
                val title = recorded?.title ?: file.title
                val matchup = SportsEventName.teams(title) ?: recorded?.subtitle?.let(SportsEventName::teams) ?: return@filter false
                val league = SportsRepository.resolveLeague(SportsLeague.classify("$title ${recorded?.channelName.orEmpty()}"), matchup, teams)
                val game = SportsGame(file.id, league, matchup.away, matchup.home, matchup.separator, null, null, false, null)
                SportsRepository.isFavoriteGame(game, sports.favoriteTeams, teams)
            }.sortedByDescending { it.modified }.toList()
        }
    }
    val localKeys = remember(candidates) { candidates?.locals.orEmpty().mapTo(HashSet()) { it.channel.key } }
    fun programmeFor(ch: LiveChannel, game: SportsGame?): EpgProgramme? =
        (if (game == null) nowMap[ch.key] else game.start?.let { start ->
            schedule[ch.key].orEmpty().firstOrNull {
                it.start == start && SportsRepository.guideGame(SportsRepository.Entry(ch, game.league, ch.key in localKeys), it, now, teams) != null
            }
        })?.takeIf { it.end.isAfter(now) }

    if (multiviewOpen) {
        androidx.compose.runtime.CompositionLocalProvider(HideResults provides hidden) {
            SportsMultiviewScreen(multiviewInitial, onExit = { multiviewOpen = false; multiviewInitial = null; nav.refocusTick++ })
        }
        return
    }

    val gameLeagues = remember(games) { games.values.map { it.league }.toSet() }
    LaunchedEffect(dashboard.groups.keys, sports.favoriteTeams, gameLeagues) {
        (dashboard.groups.keys + gameLeagues +
            sports.favoriteTeams.mapNotNull { f -> SportsLeague.entries.firstOrNull { it.label == f.league } }).forEach { repo.load(it) }
    }
    fun play(list: List<LiveChannel>, ch: LiveChannel) = nav.playLiveFromOrigin(list, list.indexOf(ch).coerceAtLeast(0))

    androidx.compose.runtime.CompositionLocalProvider(HideResults provides hidden) {
    Column(Modifier.fillMaxSize().padding(horizontal = if (selectedLeague == null) 48.dp else 36.dp)) {
        if (selectedLeague == null) {
            Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Sable Sports", style = MaterialTheme.typography.headlineLarge)
                Spacer(Modifier.weight(1f))
                PillButton("Sports categories", { nav.push(Route.SportsSettings) }, fm.item("settings"), Icons.Filled.Tune)
                if (settings.playlists.isEmpty()) {
                    PillButton("Add playlist", { nav.push(Route.EditPlaylist(null)) }, fm.item("setup"), Icons.Filled.Add)
                } else PillButton("Multiview", { openMultiview() }, fm.item("multiview"), Icons.Filled.LiveTv)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                item {
                    PillButton("Live Now", { showLive = true; showMyTeams = false },
                        fm.item("live").let { if (showLive) it.tabEntry() else it }, primary = showLive)
                }
                item {
                    PillButton("Game Center", { center = true }, fm.item("center"))
                }
                item {
                    PillButton("My Teams", { showLive = false; showMyTeams = true }, fm.item("tab-teams").let { if (showTeams) it.tabEntry() else it }, primary = showTeams)
                }
                item {
                    PillButton("Sports Channels", { showLive = false; showMyTeams = false },
                        fm.item("tab-channels").let { if (showChannels && !showTeams) it.tabEntry() else it }, primary = showChannels && !showTeams)
                }
                item {
                    PillButton(if (hidden) "Show scores" else "Hide scores", {
                        hidden = !hidden
                        prefs.edit().putBoolean("hidden", hidden).apply()
                    }, fm.item("scores"), primary = hidden)
                }
                items(leagueTabs, key = { it.name }) { option ->
                    PillButton(option.tabLabel(), { nav.push(Route.SportsLeaguePage(option)) }, fm.item("tab-${option.name}"))
                }
            }
        }
        if (selectedLeague == null && showLive) {
            val feeds = remember(dashboard, categoryFavorites, favKeys) {
                liveFeeds(dashboard, categoryFavorites + favKeys)
            }
            Header("LIVE BROADCASTS", feeds.size, c.record) {
                Text("OK to watch · Hold OK for options", color = c.muted)
            }
            if (feeds.isEmpty()) Text(when {
                settings.playlists.isEmpty() -> "Add a playlist to find live games."
                candidates == null -> "Finding broadcasts…"
                else -> "No live matchups found. Check Sports categories or browse Sports Channels."
            }, color = c.muted)
            val queue = remember(feeds) { feeds.map { it.first.channel } }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 32.dp)) {
                items(feeds, key = { it.first.channel.key }) { (entry, game) ->
                    val ch = entry.channel
                    ScoreCard(game, repo, fm.item("broadcast:" + ch.key), now, ch.name,
                        onLongClick = { menu = SportsCardMenu(ch, game, CHANNELS_CATEGORY) },
                        onClick = { play(queue, ch) }, action = game.league.short,
                        favorite = ch.key in categoryFavorites || ch.key in favKeys)
                }
            }
        } else if (showTeams) {
            Header("MY TEAMS", sports.favoriteTeams.size, c.favorite) {
                PillButton("Auto-record", { nav.push(Route.SportsSettings) }, fm.item("editteams"), Icons.Filled.Edit)
            }
            if (sports.favoriteTeams.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(sports.favoriteTeams, key = { "saved:${it.league}:${it.id}" }) { favorite ->
                        TvCard({ teamPage = favorite },
                            fm.item("saved:${favorite.league}:${favorite.id}").width(172.dp), focusedScale = 1.025f) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                ChannelLogo(favorite.team.displayName, favorite.team.logo, 28.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(favorite.team.shortDisplayName ?: favorite.team.displayName,
                                    style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 34.dp)) {
                val live = myGames.filter { it.second.isLive }
                val upcoming = myGames.filterNot { it.second.isLive }
                if (sports.favoriteTeams.isEmpty()) item { Text("Use My Teams to choose teams to follow.", color = c.muted) }
                else if (myGames.isEmpty()) item { Text("No live or upcoming games found for your teams in the available guide.", color = c.muted) }
                if (live.isNotEmpty()) item { Header("LIVE NOW", live.size, c.record) {} }
                items(live, key = { (e, g) -> "live:${e.channel.key}:${g.start}:${g.away}:${g.home}" }) { (e, g) ->
                    val ch = e.channel
                    ScoreCard(g, repo, fm.item("my-live:${ch.key}:${g.start}"), now, ch.name,
                        onLongClick = { menu = SportsCardMenu(ch, g, CHANNELS_CATEGORY) }, action = "Watch",
                        onClick = { play(listOf(ch), ch) })
                }
                if (upcoming.isNotEmpty()) item { Header("UPCOMING", upcoming.size, c.accent) {} }
                items(upcoming, key = { (e, g) -> "next:${e.channel.key}:${g.start}:${g.away}:${g.home}" }) { (e, g) ->
                    val ch = e.channel
                    val programme = programmeFor(ch, g)
                    ScoreCard(g, repo, fm.item("my-next:${ch.key}:${g.start}"), now, ch.name,
                        onLongClick = { menu = SportsCardMenu(ch, g, CHANNELS_CATEGORY) },
                        action = if (programme != null) "Record" else "View in Guide",
                        onClick = { if (programme != null) recordFlow.record(programme, ch, series = false) else nav.jumpToGuide(ch.key, g.start) })
                }
                if (teamRecordings.isNotEmpty()) item { Header("FINISHED RECORDINGS", teamRecordings.size, c.favorite) {} }
                items(teamRecordings, key = { "recorded:" + it.id }) { file ->
                    TvCard({ scope.launch { playRecorded(file, file.title, emptyList()) } },
                        fm.item("team-recording:${file.id}").fillMaxWidth().padding(vertical = 4.dp), focusedScale = 1.015f) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            androidx.tv.material3.Icon(Icons.Filled.PlayArrow, "Play recording")
                            Text(safeLabel(file.title), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Play recording", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        } else if (showChannels) {
            Header("SPORTS CHANNELS", chanList.size, c.record) {
                PillButton("Add Channel", { picker = true }, fm.item("addch"), Icons.Filled.Add)
            }
            val selection = sportsQueue.firstOrNull { it.key == focusedChannel } ?: sportsQueue.firstOrNull()
            if (selection != null) {
                val current = nowMap[selection.key]
                val next = schedule[selection.key].orEmpty().firstOrNull { it.start.isAfter(now) }
                Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(safeLabel(selection.name), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(safeLabel("Now · ${current?.title ?: "No guide listing"}"), color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Next · " + if (next == null) "No guide listing" else timeFmt.format(next.start) + " · " + safeLabel(next.title),
                        color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (settings.playlists.isEmpty()) Text("Choose Add playlist above to connect your Xtream or M3U service.", color = c.muted)
            else if (candidates == null) Text("Loading sports channels…", color = c.muted)
            else if (chanList.isEmpty()) Text("No sports networks found. Use Add Channel to pick some.", color = c.muted)
            LazyVerticalGrid(columns = GridCells.Adaptive(180.dp), modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 6.dp)) {
                channelSections.forEach { (label, entries) ->
                    item(key = "header:$label", span = { GridItemSpan(maxLineSpan) }) {
                        Text(label, style = MaterialTheme.typography.titleSmall, color = c.muted)
                    }
                    gridItems(entries, key = { "c:" + it.second.key }) { (name, ch) ->
                    TvCard({ play(sportsQueue, ch) },
                        fm.item("c:" + ch.key).fillMaxWidth().onFocusChanged { if (it.isFocused) focusedChannel = ch.key },
                        onLongClick = { menu = SportsCardMenu(ch, games[ch.key], category) }, focusedScale = 1.025f) {
                        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 9.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            ChannelLogo(ch.name, ch.logo, 36.dp)
                            Text(safeLabel(name), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (ch.key in categoryFavorites) androidx.tv.material3.Icon(Icons.Filled.Star, "Favorite", Modifier.size(15.dp), tint = c.favorite)
                        }
                    }
                    }
                }
            }
        } else {
            val picked = selectedLeague!!
            val selection = sports.leagueChannels[picked.name] ?: LeagueChannelSelection()
            val savedChannels by produceState(emptyList<LiveChannel>(), selection, candidates, sports.hidden, categoryFavorites) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    candidates?.assigned.orEmpty().asSequence().map { it.channel }
                        .filter { selection.allows(it, automatic = false) }
                        .sortedWith(compareBy<LiveChannel>({ ChannelCategories.is247(it.group) || ChannelCategories.is247(it.name) },
                            { it.key !in categoryFavorites }, { it.name.lowercase() }))
                        .toList()
                }
            }
            val allGames = remember(dashboard.matchups, picked, categoryFavorites) {
                dashboard.matchups[picked].orEmpty()
                    .sortedWith(compareBy<Pair<SportsRepository.Entry, SportsGame>> { !it.second.isLive }
                        .thenBy { it.first.channel.key !in categoryFavorites }.thenBy { it.second.start })
            }
            val zone = ZoneId.systemDefault()
            val today = now.atZone(zone).toLocalDate()
            fun dayOf(game: SportsGame) = game.start?.atZone(zone)?.toLocalDate() ?: today
            val days = remember(allGames, zone, today) {
                allGames.map { (_, game) -> dayOf(game) }.distinct().sorted()
            }
            val selectedDay = sportDay?.takeIf { day -> days.any { it.toEpochDay() == day } }
            val group = remember(allGames, zone, today, selectedDay) {
                if (selectedDay == null) allGames else allGames.filter { (_, game) -> dayOf(game).toEpochDay() == selectedDay }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("‹ Sports", { nav.pop() }, fm.item("league-back").focusRequester(leagueBack))
                Text(picked.tabLabel(), style = MaterialTheme.typography.headlineMedium)
                Text("${group.size} games", style = MaterialTheme.typography.labelLarge, color = c.muted)
                Spacer(Modifier.weight(1f))
                PillButton(if (selection.categories.isNullOrEmpty()) "Add Categories" else "Manage Categories",
                    { leaguePicker = picked }, fm.item("manage:$category"), Icons.Filled.Tune)
                if (settings.playlists.isEmpty()) {
                    PillButton("Add playlist", { nav.push(Route.EditPlaylist(null)) }, fm.item("setup"), Icons.Filled.Add)
                } else PillButton("Multiview", { openMultiview() }, fm.item("multiview"), Icons.Filled.LiveTv)
            }
            if (days.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                    item { PillButton("All dates", { sportDay = null }, fm.item("games-day:$category:all"), primary = selectedDay == null) }
                    items(days, key = { it.toEpochDay() }) { date ->
                        val day = date.toEpochDay()
                        PillButton(if (date == today) "Today" else date.format(dateChipFmt),
                            { sportDay = day }, fm.item("games-day:$category:$day"), primary = selectedDay == day)
                    }
                }
            }
            val queue = remember(group) { group.map { it.first.channel }.distinctBy { it.key } }
            androidx.compose.runtime.key(category) {
                LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp)) {
                    if (group.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        if (candidates == null) Text("Loading games…", color = c.muted)
                        else EmptyState("No matchups in the guide", "You can still watch channels from categories saved to this sport.") {
                            PillButton("Add Categories", { leaguePicker = picked }, primary = true)
                        }
                    }
                    gridItems(group, key = { (e, g) -> "league:$category:${e.channel.key}:${g.start}:${g.away}:${g.home}" }) { (e, game) ->
                        val ch = e.channel
                        val programme = programmeFor(ch, game)
                        val upcoming = !game.isLive && game.start?.isAfter(now) == true
                        val action = when {
                            game.isLive -> "Watch"
                            upcoming && programme != null -> "Record"
                            else -> "View in Guide"
                        }
                        LeagueGameCard(game, repo, fm.item("league:$category:${ch.key}:${game.start}:${game.away}:${game.home}"), now, ch.name,
                            onLongClick = { menu = SportsCardMenu(ch, game, category) },
                            onClick = {
                                when {
                                    game.isLive -> play(queue, ch)
                                    upcoming && programme != null -> recordFlow.record(programme, ch, series = false)
                                    else -> nav.jumpToGuide(ch.key, game.start)
                                }
                            }, favorite = ch.key in categoryFavorites, action = action)
                    }
                    if (savedChannels.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("Saved channels", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp))
                    }
                    gridItems(savedChannels, key = { "league-channel:$category:${it.key}" }) { ch ->
                        TvCard({ play(savedChannels, ch) }, fm.item("league-channel:$category:${ch.key}").fillMaxWidth(),
                            onLongClick = { menu = SportsCardMenu(ch, null, category) }, focusedScale = 1.02f) {
                            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                ChannelLogo(ch.name, ch.logo, 32.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(safeLabel(ch.name), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    menu?.let { (ch, g, menuCategory) ->
        val isFav = ch.key in sports.favoriteChannelsByCategory[menuCategory].orEmpty()
        val programme = programmeFor(ch, g)
        val label = SportsLeague.entries.firstOrNull { it.name == menuCategory }?.tabLabel() ?: "Sports Channels"
        val opts = mutableListOf<MenuOption>()
        if (g != null && !g.isLive && g.start?.isAfter(now) == true) {
            val labelText = if (GameReminder.pending(ctx, g) != null) "Cancel reminder" else "Remind me 10 min before"
            opts += MenuOption(labelText, Icons.Filled.Star) {
                menu = null
                GameReminder.toggle(ctx, g)
            }
        }
        if (g == null || g.isLive || menuCategory == CHANNELS_CATEGORY && !showTeams) {
            opts += MenuOption("Watch", Icons.Filled.PlayArrow) { menu = null; play(listOf(ch), ch) }
        }
        if (g?.isLive == true) {
            app.finder.alternatives(ch.key).take(4).forEach { other ->
                opts += MenuOption("Try " + safeLabel(other.name), Icons.Filled.PlayArrow) {
                    menu = null
                    play(listOf(ch, other), other)
                }
            }
        }
        if ((g?.isLive == true || g == null && nowMap[ch.key] != null) && ch.streamURL.isNotBlank()) {
            opts += MenuOption("Add to Multiview", Icons.Filled.LiveTv) { menu = null; openMultiview(ch) }
        }
        opts += MenuOption(if (isFav) "Remove favorite in $label" else "Favorite in $label",
            if (isFav) Icons.Filled.StarBorder else Icons.Filled.Star) {
            menu = null
            app.settings.update { state ->
                val old = state.sports.favoriteChannelsByCategory
                val keys = old[menuCategory].orEmpty()
                val changed = if (ch.key in keys) keys - ch.key else keys + ch.key
                state.copy(sports = state.sports.copy(favoriteChannelsByCategory =
                    if (changed.isEmpty()) old - menuCategory else old + (menuCategory to changed)))
            }
        }
        if (programme != null) opts += MenuOption("Record", Icons.Filled.FiberManualRecord) {
            menu = null
            recordFlow.record(programme, ch, series = false)
        }
        opts += MenuOption("View in Guide", Icons.Filled.LiveTv) { menu = null; nav.jumpToGuide(ch.key, programme?.start ?: g?.start) }
        val menuLeague = leagueTabs.firstOrNull { it.name == menuCategory }
        if (menuLeague != null) {
            opts += MenuOption("Remove channel from $label", Icons.Filled.VisibilityOff) {
                menu = null
                repo.setLeagueChannelRemoved(menuLeague, ch.key, true)
                toast(ctx, "Removed from $label only")
            }
        } else {
            if (ch.key in settings.sports.added) opts += MenuOption("Remove from Sports Channels", Icons.Filled.VisibilityOff) { menu = null; repo.toggleAdded(ch.key) }
            opts += MenuOption("Hide from Sports", Icons.Filled.VisibilityOff) { menu = null; repo.hide(ch.key); toast(ctx, "Hidden from Sports (undo in Sports categories)") }
        }
        OptionsDialog(safeLabel(ch.name), if (hidden) null else g?.let { "${it.away} ${it.separator} ${it.home}" }, opts) { menu = null }
    }
    RecordFlowHost(recordFlow)
    PlayLauncherHost(recordedLauncher)
    if (picker) ChannelPicker(visibleChannels, settings.sports.added.toSet(), { repo.toggleAdded(it) }) { picker = false }
    if (center || teamPage != null) GameCenter(teamPage, finderGroups, hidden,
        onTeam = { teamPage = it }, onBack = { if (teamPage != null) teamPage = null else center = false },
        onWatch = { group, ch -> center = false; teamPage = null; play(group.map { it.entry.channel }, ch) },
        onScan = { center = false; teamPage = null; scanTeam = it },
        onRecord = { feed -> center = false; teamPage = null; recordFlow.record(feed.programme, feed.entry.channel, series = false) })
    scanTeam?.let { favorite ->
        val saved = myGames.asSequence().filter { (e, g) ->
            !g.isLive && SportsRepository.isFavoriteGame(g, listOf(favorite), teams) && programmeFor(e.channel, g) != null
        }.mapNotNull { (e, g) -> programmeFor(e.channel, g)?.let { SportsRepository.NextBroadcast(e, g, it) } }.firstOrNull()
        TeamBroadcastDialog(favorite, saved, repo, { repo.nextBroadcast(visibleChannels, sports, favorite) }, {
            scanTeam = null
            recordFlow.record(it.programme, it.entry.channel, series = false)
        }, { scanTeam = null })
    }
    leaguePicker?.let { target ->
        LeagueCategoryPicker(target, visibleChannels, sports.leagueChannels[target.name] ?: LeagueChannelSelection(),
            { repo.toggleLeagueCategory(target, it) }, { repo.resetLeagueCategories(target) },
            { repo.setLeagueChannelRemoved(target, it, false) }, { leaguePicker = null })
    }
    }
}

@Composable
private fun TeamBroadcastDialog(team: FavoriteTeam, existing: SportsRepository.NextBroadcast?, repo: SportsRepository,
                                scan: suspend () -> SportsRepository.NextBroadcast?, record: (SportsRepository.NextBroadcast) -> Unit,
                                dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val c = LocalAppColors.current
    var scanning by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<SportsRepository.NextBroadcast?>(null) }
    val next = result ?: existing
    val entry = remember { FocusRequester() }
    AppDialog(dismiss, team.team.displayName, width = 760.dp) {
        if (next != null) {
            Text("Next broadcast", color = c.muted)
            ScoreCard(next.game, repo, Modifier.focusRequester(entry), Instant.now(), next.entry.channel.name,
                onClick = { record(next) }, action = "Record")
        } else {
            Text(if (scanning) "Checking sports channels and home stations…" else if (failed) "Couldn't check the guide. Try again."
                else if (checked) "No upcoming broadcast found in your guide." else "No upcoming broadcast is listed.", color = c.muted)
            PillButton(if (scanning) "Scanning…" else "Scan for next broadcast", {
                if (!scanning) {
                    scanning = true
                    failed = false
                    scope.launch {
                        try { result = scan(); checked = true }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { scanning = false }
                    }
                }
            }, Modifier.focusRequester(entry), primary = true)
        }
        PillButton("Done", dismiss)
        LaunchedEffect(next != null) {
            repeat(4) {
                androidx.compose.runtime.withFrameNanos { }
                if (runCatching { entry.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            }
        }
    }
}

@Composable
private fun LeagueCategoryPicker(league: SportsLeague, channels: List<LiveChannel>, selection: LeagueChannelSelection,
                                 onToggle: (String) -> Unit, onReset: () -> Unit,
                                 onRestore: (String) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var removed by remember { mutableStateOf(false) }
    val categories by produceState(emptyList<Pair<String, Int>>(), channels) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            channels.asSequence().mapNotNull { it.group?.takeIf(String::isNotBlank) }
                .groupingBy { it }.eachCount().toList()
                .sortedWith(ChannelCategories.order({ it.first }, sportsFirst = true))
        }
    }
    val names = remember(channels, selection.removedChannelKeys) {
        channels.asSequence().filter { it.key in selection.removedChannelKeys }.associate { it.key to it.name }
    }
    val found = remember(categories, query, selection.categories) {
        categories.filter { pair ->
            pair.first.contains(query.trim(), ignoreCase = true) ||
                ChannelCategories.region(pair.first).contains(query.trim(), ignoreCase = true) ||
                (query.trim().equals("USA", ignoreCase = true) && ChannelCategories.region(pair.first) == "United States")
        }.sortedBy { !selection.includes(it.first) }
    }
    val entry = remember { FocusRequester() }
    AppDialog(onDismiss, "${league.tabLabel()} categories", width = 760.dp) {
        LaunchedEffect(Unit) {
            repeat(4) {
                androidx.compose.runtime.withFrameNanos { }
                if (runCatching { entry.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            }
        }
        Text("Changes save automatically to this tab.", color = LocalAppColors.current.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Categories", { removed = false }, Modifier.focusRequester(entry), primary = !removed)
            PillButton("Removed channels (${selection.removedChannelKeys.size})", { removed = true }, primary = removed)
            if (selection.categories != null && !removed) PillButton("Use automatic channels", onReset)
        }
        if (!removed) TvTextField(query, { query = it }, "Find categories", placeholder = "e.g. USA or ${league.short}")
        LazyColumn(Modifier.height(340.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (removed) {
                if (selection.removedChannelKeys.isEmpty()) item { Text("No channels removed from this tab.") }
                items(selection.removedChannelKeys.toList(), key = { it }) { key ->
                    SettingRow(names[key] ?: "Unavailable channel", "Restore to ${league.tabLabel()}") { onRestore(key) }
                }
            } else {
                if (found.isEmpty()) item { Text("No categories match.") }
                items(found, key = { it.first }) { (name, count) ->
                    val selected = selection.includes(name)
                    SettingRow(name, "$count channels · " + if (selected) "Saved · OK to remove" else "OK to add") { onToggle(name) }
                }
            }
        }
        PillButton("Done", onDismiss)
    }
}

@Composable
private fun Header(text: String, count: Int, color: Color, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic))
        Text("  $count", style = MaterialTheme.typography.labelLarge, color = LocalAppColors.current.muted)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f).height(3.dp).background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(color, Color.Transparent))))
        Spacer(Modifier.width(12.dp))
        action()
    }
}

@Composable
private fun TeamBadge(name: String, team: SportsTeam?, modifier: Modifier = Modifier.width(110.dp)) {
    val bg = team?.color?.let { runCatching { Color(android.graphics.Color.parseColor("#$it")) }.getOrNull() } ?: Color.White.copy(alpha = 0.12f)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(bg.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
            if (team?.logo != null) AsyncImage(team.logo, name, Modifier.size(46.dp), contentScale = ContentScale.Fit)
            else Text(name.take(3).uppercase(), style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(6.dp))
        Text(safeLabel(team?.shortDisplayName ?: name), style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun ScoreCard(g: SportsGame, repo: SportsRepository, mod: Modifier, now: Instant, channelName: String? = null,
                      onLongClick: (() -> Unit)? = null, onClick: () -> Unit, favorite: Boolean = false, action: String? = null) {
    val c = LocalAppColors.current
    val displayTime = g.start?.let(dateFmt::format) ?: g.time.orEmpty()
    val status = when {
        g.isLive -> "LIVE"
        g.start?.isAfter(now) == true -> "UPCOMING"
        g.start != null -> "ENDED"
        else -> "TIME TBD"
    }
    TvCard(onClick, mod.fillMaxWidth().padding(vertical = 5.dp), onLongClick = onLongClick, focusedScale = 1.015f) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TeamBadge(g.away, repo.team(g.away, g.league), Modifier.weight(1f))
            Text(if (g.separator == "vs") "VS" else "@", style = MaterialTheme.typography.titleMedium, color = c.muted,
                modifier = Modifier.padding(horizontal = 8.dp))
            TeamBadge(g.home, repo.team(g.home, g.league), Modifier.weight(1f))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.width(178.dp), horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (favorite) androidx.tv.material3.Icon(Icons.Filled.Star, "Favorite", Modifier.size(15.dp), tint = c.favorite)
                    Text(status, color = if (g.isLive) c.record else c.focus, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                if (displayTime.isNotEmpty()) Text(displayTime, color = c.muted, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                Text(safeLabel(channelName ?: g.league.short), color = c.dim, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (action != null) Text(action, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

/** Compact matchup card for the full-screen league grid. */
@Composable
private fun LeagueGameCard(game: SportsGame, repo: SportsRepository, modifier: Modifier, now: Instant,
                           channelName: String, onLongClick: () -> Unit, onClick: () -> Unit,
                           favorite: Boolean, action: String) {
    val c = LocalAppColors.current
    val time = game.start?.let(dateFmt::format) ?: game.time.orEmpty()
    val status = when {
        game.isLive -> "LIVE"
        game.start?.isAfter(now) == true -> "UPCOMING"
        game.start != null -> "ENDED"
        else -> "TIME TBD"
    }
    TvCard(onClick, modifier.fillMaxWidth(), onLongClick = onLongClick, focusedScale = 1.025f) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(status, color = if (game.isLive) c.record else c.focus,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
                if (favorite) androidx.tv.material3.Icon(Icons.Filled.Star, "Favorite", Modifier.size(14.dp), tint = c.favorite)
                Spacer(Modifier.weight(1f))
                if (time.isNotEmpty()) Text(time, color = c.muted, style = MaterialTheme.typography.labelMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LeagueTeam(game.away, repo.team(game.away, game.league), Modifier.weight(1f))
                Text(if (game.separator == "vs") "VS" else "@", color = c.muted, style = MaterialTheme.typography.labelLarge)
                LeagueTeam(game.home, repo.team(game.home, game.league), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(safeLabel(channelName), Modifier.weight(1f), color = c.dim, style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(action, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

@Composable
private fun LeagueTeam(name: String, team: SportsTeam?, modifier: Modifier) {
    Row(modifier.height(42.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ChannelLogo(name, team?.logo, 36.dp)
        Text(safeLabel(team?.shortDisplayName ?: name), Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Add Channel: type to filter (on-screen keyboard), OK toggles a channel in Sports Channels. */
@Composable
fun ChannelPicker(channels: List<LiveChannel>, added: Set<String>, onToggle: (String) -> Unit, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val list = remember(q, channels) { val n = TextNorm.normalize(q); if (n.isEmpty()) channels.take(300) else channels.asSequence().filter { TextNorm.normalize(it.name).contains(n) }.take(300).toList() }
    AppDialog(onDismiss, "Add Channel to Sports", width = 760.dp) {
        TvTextField(q, { q = it }, "Search channels", placeholder = "e.g. ESPN")
        LazyColumn(Modifier.height(420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.key }) { ch ->
                TvCard({ onToggle(ch.key) }, Modifier.fillMaxWidth(), focusedScale = 1.02f) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChannelLogo(ch.name, ch.logo, 32.dp); Spacer(Modifier.width(10.dp))
                        Text(safeLabel(ch.name), Modifier.weight(1f), maxLines = 1)
                        if (ch.key in added) androidx.tv.material3.Icon(Icons.Filled.Star, "Added", tint = LocalAppColors.current.favorite)
                    }
                }
            }
        }
        PillButton("Done", onDismiss)
    }
}

/** Settings → Sports: which IPTV categories feed the tab, My Teams (ESPN), hidden channels. */
@Composable
fun SportsSettingsScreen() {
    val app = LocalApp.current
    val c = LocalAppColors.current
    val repo = app.sports
    val settings by app.settings.state.collectAsState()
    val teams by repo.teams.collectAsState()
    val channels by app.liveTv.channels.collectAsState()
    val cats by produceState(emptyList<com.aaron.nasmoviestv.repo.Category>(), channels, settings.englishLiveCategoriesOnly,
        settings.shownEnglishCategoryIds, settings.hiddenGuideCategoryIds) {
        value = app.liveTv.categories().drop(2).filter {
            ChannelCategories.visible(it.id, settings.englishLiveCategoriesOnly, settings.shownEnglishCategoryIds, settings.hiddenGuideCategoryIds)
        }.sortedWith(ChannelCategories.order({ it.name }, sportsFirst = true))
    }
    var categorySearch by remember { mutableStateOf("") }
    val visibleCategories = remember(cats, categorySearch) {
        cats.filter { it.name.contains(categorySearch.trim(), ignoreCase = true) ||
            ChannelCategories.region(it.name).contains(categorySearch.trim(), ignoreCase = true) ||
            (categorySearch.trim().equals("USA", ignoreCase = true) && ChannelCategories.region(it.name) == "United States") }
    }
    val chosen = settings.sports.categories.map { it.lowercase() }.toSet()
    val byKey = remember(channels) { channels.associateBy { it.key } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ScreenHeader("Sports", "Pick the IPTV categories that hold games; Sable Sports sorts them by league.") }
        item { Text("AUTOMATIC GAME RECORDINGS", style = MaterialTheme.typography.titleLarge) }
        items(settings.sports.favoriteTeams, key = { it.recordKey }) { favorite ->
            com.aaron.nasmoviestv.ui.components.ToggleRow(favorite.team.displayName,
                favorite.recordKey in settings.sports.autoTeams, favorite.league + " · Existing bookings stay scheduled") {
                app.finder.enable(favorite, it)
            }
        }
        item { Text("SPORTS CATEGORIES", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp)) }
        if (cats.isEmpty()) item { Text("No Live TV categories yet. Add your Xtream login in Settings → Live TV.", color = c.muted) }
        item { TvTextField(categorySearch, { categorySearch = it }, "Find sports categories", placeholder = "e.g. USA or NFL") }
        if (cats.isNotEmpty() && visibleCategories.isEmpty()) item { Text("No categories match your search.", color = c.muted) }
        items(visibleCategories, key = { "cat" + it.id }) { cat ->
            val on = cat.name.lowercase() in chosen
            com.aaron.nasmoviestv.ui.components.ToggleRow(cat.name, on, "${cat.count} channels" + SportsLeague.classify(cat.name).takeIf { it != SportsLeague.OTHER }?.let { " · ${it.label}" }.orEmpty()) {
                repo.setCategories(if (on) settings.sports.categories.filter { x -> x.lowercase() != cat.name.lowercase() } else settings.sports.categories + cat.name)
            }
        }
        if (settings.sports.hidden.isNotEmpty()) {
            item { Text("HIDDEN FROM SPORTS", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp)) }
            items(settings.sports.hidden, key = { "hid$it" }) { k ->
                com.aaron.nasmoviestv.ui.components.SettingRow(byKey[k]?.name ?: k, "OK to show it again") { repo.unhide(k) }
            }
        }
    }
}


private val HideResults = androidx.compose.runtime.compositionLocalOf { false }
private val scorePair = Regex("""(?<![0-9/])\d{1,3}\s*[-–—:]\s*\d{1,3}(?![0-9/])""")
@Composable
internal fun safeLabel(value: String): String =
    if (HideResults.current) maskScores(value) else value

internal fun maskScores(value: String) = scorePair.replace(value, "••")

internal fun liveFeeds(dashboard: SportsRepository.Dashboard, favorites: Set<String>) =
    dashboard.matchups.values.flatten()
        .filter { (entry, game) -> game.isLive && entry.channel.streamURL.isNotBlank() }
        .distinctBy { it.first.channel.key }
        .sortedWith(compareBy<Pair<SportsRepository.Entry, SportsGame>>(
            { it.first.channel.key !in favorites }, { it.second.league.name },
            { it.second.away }, { it.first.channel.name }))
