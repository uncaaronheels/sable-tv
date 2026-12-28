package com.aaron.nasmoviestv.ui.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.sports.*
import com.aaron.nasmoviestv.repo.*
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.components.*
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

private val mint = Color(0xFF53E9C8)
private val dim = Color(0xFFB5C4D6)
private val gameTime = DateTimeFormatter.ofPattern("EEE MMM d · h:mm a").withZone(ZoneId.systemDefault())
private fun paint(hex: String) = Color(android.graphics.Color.parseColor("#$hex"))

@Composable
private fun ClubHeader(club: Club, large: Boolean, enabled: Boolean, hidden: Boolean, hint: String) {
    val app = LocalApp.current
    val data by produceState<Pulse?>(null, club) {
        value = null
        while (true) {
            value = app.pulse.fetch(club)
            delay(30000)
        }
    }
    val a = paint(club.primary)
    val b = paint(club.secondary)
    Row(Modifier.fillMaxWidth().height(if (large) 110.dp else 75.dp)
        .background(Brush.horizontalGradient(listOf(a.copy(alpha = .48f), Color(0xFF101B2B), b.copy(alpha = .28f))), RoundedCornerShape(12.dp))
        .padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(a))
        ChannelLogo(club.name, club.favorite.team.logo, if (large) 66.dp else 40.dp)
        Column(Modifier.weight(1f)) {
            Text(club.league.short + "   /   " + if (hidden) "Scores hidden" else data?.record ?: "Record unavailable",
                color = dim, style = MaterialTheme.typography.labelMedium)
            Text(club.name, style = if (large) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                color = Color.White, maxLines = 1)
            if (large && !hidden) data?.standing?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = dim, maxLines = 1) }
        }
        Column(Modifier.width(275.dp), horizontalAlignment = Alignment.End) {
            Text(if (enabled) "● AUTO REC" else "AUTO REC OFF", color = if (enabled) mint else dim, style = MaterialTheme.typography.labelMedium)
            Text(if (hidden) hint else data?.score ?: hint.ifBlank { data?.next ?: "No listing" },
                color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun GameCenter(team: FavoriteTeam?, groups: List<List<Broadcast>>, hidden: Boolean,
               onTeam: (FavoriteTeam) -> Unit, onBack: () -> Unit,
               onWatch: (List<Broadcast>, LiveChannel) -> Unit, onScan: (FavoriteTeam) -> Unit,
               onRecord: (Broadcast) -> Unit) {
    val app = LocalApp.current
    val nav = com.aaron.nasmoviestv.ui.LocalNav.current
    val settings by app.settings.state.collectAsState()
    val auto = settings.sports.autoTeams
    val directory by app.sports.teams.collectAsState()
    val state by app.recorder.state.collectAsState()
    val status by app.finder.status.collectAsState()
    val byTeam = remember(groups, directory) {
        HomeTeams.clubs.associateWith { club -> groups.filter { HomeTeams.matches(it.first().game, club, directory) } }
    }
    val club = team?.let(HomeTeams::club)
    AppDialog(onBack, width = 880.dp) {
        key(club) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { delay(80); runCatching { focus.requestFocus() } }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (club == null) "Game Center" else "Game Center   /   " + club.league.short,
                    style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Spacer(Modifier.weight(1f))
                Text(status, style = MaterialTheme.typography.labelMedium, color = mint)
                Spacer(Modifier.width(16.dp))
                PillButton("Back", onBack)
            }
            if (club == null) {
                LazyColumn(Modifier.heightIn(max = 355.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    items(HomeTeams.clubs, key = { it.favorite.recordKey }) { c ->
                        val feed = byTeam[c]?.firstOrNull()?.first()
                        val hint = feed?.let { if (it.game.isLive) "LIVE · " + safeLabel(it.entry.channel.name) else gameTime.format(it.programme.start) }.orEmpty()
                        TvCard({ onTeam(c.favorite) }, if (c == HomeTeams.clubs.first()) Modifier.focusRequester(focus) else Modifier,
                            focusedScale = 1.015f) {
                            ClubHeader(c, false, c.favorite.recordKey in auto, hidden, hint)
                        }
                    }
                }
            } else {
                val favorite = club.favorite
                val enabled = favorite.recordKey in auto
                val games = byTeam[club].orEmpty()
                ClubHeader(club, true, enabled, hidden, games.firstOrNull()?.let { gameTime.format(it.first().programme.start) }.orEmpty())
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillButton(if (enabled) "Auto-record: On" else "Auto-record: Off",
                        { app.finder.enable(favorite, !enabled) }, Modifier.focusRequester(focus), primary = enabled)
                    PillButton("Find next broadcast", { onScan(favorite) })
                }
                Text("Guide games only · 2 min early / 30 min late minimum · Turning off keeps bookings",
                    style = MaterialTheme.typography.labelMedium, color = dim)
                LazyColumn(Modifier.heightIn(max = 158.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (games.isEmpty()) item { Text("No confirmed broadcasts. Check your playlist and sports categories.", color = dim) }
                    items(games) { feeds ->
                        val first = feeds.first()
                        val game = first.game
                        val job = state.jobs.firstOrNull { j -> j.programmeStart == first.programme.start &&
                            feeds.any { it.entry.channel.key == j.channelKey } }
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(safeLabel(game.away + "  " + game.separator + "  " + game.home),
                                color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            Text(gameTime.format(first.programme.start) + "   ·   " + feeds.size + " feeds" +
                                (job?.let { "   ·   " + if (it.isConflict) "Conflict" else it.status.name } ?: ""),
                                style = MaterialTheme.typography.labelMedium, color = mint)
                            if (!game.isLive && job != null) {
                                PillButton("Open Recordings · " + safeLabel(job.channelName), {
                                    nav.goTab(com.aaron.nasmoviestv.ui.Tab.RECORDINGS)
                                })
                            } else feeds.forEach { feed ->
                                val ch = feed.entry.channel
                                val action = if (game.isLive) "Watch" else "Record"
                                PillButton(action + "   ·   " + safeLabel(ch.name), {
                                    if (game.isLive) onWatch(feeds, ch)
                                    else onRecord(feed)
                                }, Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
    }
}
