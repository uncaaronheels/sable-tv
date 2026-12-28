package com.aaron.nasmoviestv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.livetv.LiveChannel

/** What to play. */
sealed interface PlayRequest {
    /** A library file (NAS over SMB, or the Shield drive). [queue] = following episodes for "Next episode". */
    data class File(val item: LibraryItem, val title: String, val startAt: Double = 0.0, val queue: List<Pair<LibraryItem, String>> = emptyList(),
                    val next: NextUp? = null, val target: StreamTarget? = null,
                    val continueRef: com.aaron.nasmoviestv.repo.ContinueRef? = null,
                    val triedSources: Set<String> = emptySet(), val currentSourceId: String? = null) : PlayRequest
    /** A direct URL (Real-Debrid). */
    data class Url(val url: String, val title: String, val resumeId: String? = null, val startAt: Double = 0.0,
                   val next: NextUp? = null, val nasDownload: NasDownload? = null, val target: StreamTarget? = null,
                   val triedSources: Set<String> = emptySet(), val currentSourceId: String? = null,
                   val continueRef: com.aaron.nasmoviestv.repo.ContinueRef? = null) : PlayRequest
    /** A live channel; channel up/down moves through [channels]. */
    data class Live(val channels: List<LiveChannel>, val index: Int, val returnToOriginOnBack: Boolean = false) : PlayRequest
}

/** Filled only when a known Real-Debrid file was resolved for playback. */
data class NasDownload(val url: String, val fileName: String, val direct: Boolean)

/** The next episode of a streamed show (resolved when it's time to play it). */
data class StreamTarget(val ref: com.aaron.nasmoviestv.repo.TitleRef, val season: Int?, val episode: Int?,
                        val requiredResolutionRank: Int? = null, val pinnedMovie: Pair<String, String>? = null)
data class NextUp(val ref: com.aaron.nasmoviestv.repo.TitleRef, val season: Int, val episode: Int, val label: String, val thumbnail: String? = null)

enum class Tab(val label: String) { GUIDE("Live TV"), MOVIES("Movies"), TV("TV Shows"), FAVORITES("Favorites"), SPORTS("Sports"), RECORDINGS("Recordings"), HOME("Home"), SEARCH("Search"), SETTINGS("Settings") }

sealed interface Route {
    data object Home : Route
    data class MovieDetail(val item: LibraryItem) : Route
    data class ShowDetail(val showId: String) : Route
    data class Title(val ref: com.aaron.nasmoviestv.repo.TitleRef, val vodKey: Pair<String, String>? = null) : Route
    data object RealDebridFiles : Route
    data object NasMovies : Route
    data object NasShows : Route
    data object Search : Route
    data class SettingsSection(val section: com.aaron.nasmoviestv.ui.settings.SettingsSection) : Route
    data object SourceSettings : Route
    data class SportsLeaguePage(val league: com.aaron.nasmoviestv.core.sports.SportsLeague) : Route
    data object SportsSettings : Route
    data class TorrentFiles(val id: String, val name: String) : Route
    data class EditSource(val id: String?) : Route
    data class EditPlaylist(val id: String?) : Route
    data object GuideSources : Route
    data object GuideCategories : Route
    data object RecordingSettings : Route
    data object ThemeSettings : Route
    data object PlaybackSettings : Route
    data object TmdbSettings : Route
    data object RecorderApiSettings : Route
    data object RealDebridSignIn : Route
    data object Downloads : Route
}

data class GuideJump(val channelKey: String, val at: java.time.Instant?)

class Navigator {
    val stack = mutableStateListOf<Route>(Route.Home)
    var tab by androidx.compose.runtime.mutableStateOf(Tab.SPORTS)
    /** Set by AppRoot: starts the shared player (full screen). */
    var playback: com.aaron.nasmoviestv.ui.player.PlaybackController? = null
    var guideJump by androidx.compose.runtime.mutableStateOf<GuideJump?>(null)
    fun jumpToGuide(channelKey: String, at: java.time.Instant? = null) {
        guideJump = GuideJump(channelKey, at)
        goTab(Tab.GUIDE)
    }
    var firstHome = true
    var catalogEntryPending by androidx.compose.runtime.mutableStateOf(false)
    /** Bumped when the full-screen player closes or shrinks, so the screen underneath re-takes focus. */
    var refocusTick by androidx.compose.runtime.mutableIntStateOf(0)
    var lastFocusKey: String? = null
    /** Set by the home screen: focus the side menu. */
    var focusRail: () -> Unit = {}
    /** Last focused item per screen key, so returning from a detail/player puts focus back where it was. */
    val focusMemory = HashMap<String, String>()
    val current get() = stack.last()
    fun push(r: Route) { stack.add(r) }
    /** Set when returning to a screen, so it can put focus back on the item that was selected. */
    var restoreFocus = false
    fun pop(): Boolean { if (stack.size <= 1) return false; stack.removeAt(stack.lastIndex); restoreFocus = true; return true }
    fun replace(r: Route) { if (stack.size > 1) stack[stack.lastIndex] = r else stack.add(r) }
    fun play(r: PlayRequest) { playback?.play(r) }
    /** Live playback launched by a screen that should stay open when the player closes. */
    fun playLiveFromOrigin(channels: List<LiveChannel>, index: Int) =
        play(PlayRequest.Live(channels, index, returnToOriginOnBack = true))
    /** Back to the home screen on a tab (pops detail pages). */
    fun goTab(t: Tab) {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        if (tab != t) catalogEntryPending = t == Tab.MOVIES || t == Tab.TV
        tab = t
    }
}

val LocalNav = staticCompositionLocalOf<Navigator> { error("No navigator") }
