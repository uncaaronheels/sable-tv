package com.aaron.nasmoviestv.data

import android.content.Context
import android.util.Log
import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.LibrarySort
import com.aaron.nasmoviestv.core.SmbSource
import com.aaron.nasmoviestv.core.livetv.GuideSource
import com.aaron.nasmoviestv.core.livetv.PlaylistSource
import com.aaron.nasmoviestv.core.recording.RecorderSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
enum class ThemePreset(val label: String, val accent: Long, val bgTop: Long, val bgMid: Long, val bgBottom: Long, val glow: Long) {
    SABLE("Sable Teal", 0xFF00C2B3, 0xFF102C39, 0xFF091D27, 0xFF06131C, 0xFF1E3A4A),
    DEEP_BLUE("Deep Blue (default)", 0xFF5B9BFF, 0xFF0D2A6B, 0xFF0A1F52, 0xFF07163B, 0xFF1D4FBF),
    MIDNIGHT("Midnight", 0xFF8AB4FF, 0xFF141A2E, 0xFF0D1220, 0xFF070A12, 0xFF2A3A6B),
    OCEAN("Ocean Teal", 0xFF3FD0C9, 0xFF0B3A4A, 0xFF082B38, 0xFF051A24, 0xFF14708A),
    PURPLE("Royal Purple", 0xFFB58CFF, 0xFF2A1659, 0xFF1E1042, 0xFF120A2A, 0xFF5B2DBF),
    CRIMSON("Cinema Red", 0xFFFF6B6B, 0xFF3A0F18, 0xFF2A0B12, 0xFF16060A, 0xFF8A1B2E),
    FOREST("Forest Green", 0xFF5FD38A, 0xFF0F3324, 0xFF0B271B, 0xFF061710, 0xFF1D7A4A),
    GRAPHITE("Charcoal", 0xFFC7CAD0, 0xFF2A2D33, 0xFF1F2226, 0xFF131518, 0xFF4A505A),
    BURGUNDY("Burgundy", 0xFFE9A0BE, 0xFF371724, 0xFF2A101B, 0xFF170A11, 0xFF7B314D),
    SLATE("Blue Slate", 0xFFACC8E8, 0xFF26384D, 0xFF1B2A3B, 0xFF101A26, 0xFF425D7C),
    AMBER("Amber Bronze", 0xFFF5BA73, 0xFF392718, 0xFF281A10, 0xFF170F09, 0xFF82502C),
    PLUM("Twilight Plum", 0xFFE5ACF4, 0xFF351B3C, 0xFF25122D, 0xFF140A1A, 0xFF733A7C),
    JADE("Jade", 0xFF81DFC7, 0xFF103930, 0xFF0B2A24, 0xFF051A15, 0xFF236D59),
}

@Serializable
enum class GuideLayout(val label: String, val targetRows: Int, val previewFraction: Float) {
    CINEMA("Cinema (6–8 channels)", 7, 0.43f),
    BALANCED("Balanced (10–12 channels)", 11, 0.34f),
    COMPACT("Compact (15–18 channels)", 16, 0.25f),
}

@Serializable
enum class StartupScreen(val label: String) { HOME("Home"), LIVE_TV("Live TV"), MOVIES("Movies"), SERIES("Series") }

@Serializable
enum class SmbPlayback(val label: String) { DIRECT("Direct (VLC smb://)"), PROXY("Through the app (compatibility)") }


@Serializable
enum class CatalogSort(val label: String) {
    FEATURED("Featured"),
    TITLE_AZ("Title A-Z"),
    TITLE_ZA("Title Z-A"),
    RECENT("Recently added"),
    YEAR_NEW("Year (newest)"),
    YEAR_OLD("Year (oldest)"),
    RATING("Rating"),
}

@Serializable
enum class WatchFilter(val label: String) { ALL("All"), UNWATCHED("Unwatched"), IN_PROGRESS("In progress"), WATCHED("Watched") }

@Serializable
enum class CatalogSource(val label: String) { NAS("NAS"), ONLINE("Online/RD"), XTREAM("Xtream VOD") }

/** Sort and filter remembered separately for Movies and TV Shows. */
@Serializable
data class CatalogBrowsePrefs(
    val sort: CatalogSort = CatalogSort.FEATURED,
    val genres: List<String> = emptyList(),
    val decades: List<Int> = emptyList(),
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    val watch: WatchFilter = WatchFilter.ALL,
    val sources: List<CatalogSource> = emptyList(),
    val studios: List<String> = emptyList(),
    val christmas: Boolean = false,
) {
    val hasFilters: Boolean
        get() = genres.isNotEmpty() || decades.isNotEmpty() || yearFrom != null || yearTo != null || watch != WatchFilter.ALL || sources.isNotEmpty() || studios.isNotEmpty() || christmas
    fun cleared() = copy(genres = emptyList(), decades = emptyList(), yearFrom = null, yearTo = null, watch = WatchFilter.ALL, sources = emptyList(), studios = emptyList(), christmas = false)
    fun chips(): List<String> = buildList {
        genres.forEach { add(it) }
        decades.forEach { add("${it}s") }
        if (yearFrom != null || yearTo != null) add(listOfNotNull(yearFrom?.toString(), yearTo?.toString()).joinToString("–").let { if (yearFrom != null && yearTo != null) it else if (yearFrom != null) "From $yearFrom" else "Until $yearTo" })
        if (watch != WatchFilter.ALL) add(watch.label)
        sources.forEach { add(it.label) }
        studios.forEach { add(it) }
        if (christmas) add("Christmas")
    }
}

/** Non-secret preferences (secrets go in [SecureStore]). Stored as one JSON blob. */
@Serializable
data class AppSettings(
    val onboardingComplete: Boolean = false,
    val sources: List<SmbSource> = emptyList(),
    val playlists: List<PlaylistSource> = emptyList(),
    val guideSources: List<GuideSource> = emptyList(),
    val guideRefreshHours: Int = 12,
    val guideDays: Int = 7,
    val recordingBackupFeeds: Boolean = true,
    val recordingWarmStandby: Boolean = false,
    /** Provider category IDs excluded from the Guide, not from the playlist. */
    val hiddenGuideCategoryIds: Set<String> = emptySet(),
    val englishLiveCategoriesOnly: Boolean = false,
    val shownEnglishCategoryIds: Set<String> = emptySet(),
    val smartGuideMatching: Boolean = true,
    val tmdbEnabled: Boolean = false,
    val themePreset: ThemePreset = ThemePreset.DEEP_BLUE,
    /** Migrate the former uncustomized default so existing installs keep the blue Guide. */
    val fullThemeApplied: Boolean = false,
    /** Custom accent colour (ARGB) overriding the preset's accent. */
    val customAccent: Long? = null,
    val networkCachingMs: Int = 2000,
    /** Positive delays audio; negative moves it earlier relative to the picture. */
    val audioSyncMs: Int = 0,
    val smbPlayback: SmbPlayback = SmbPlayback.DIRECT,
    val librarySort: LibrarySort = LibrarySort.TITLE,
    val guidePreviewVideo: Boolean = false,
    val guideLayout: GuideLayout = GuideLayout.BALANCED,
    // Retained for compatibility with previously saved settings. Launch now always opens Live TV.
    val startupScreen: StartupScreen = StartupScreen.LIVE_TV,
    val recorder: RecorderSettings = RecorderSettings(),
    /** Expose the pairing API on port 8765 (+52180) so the iPhone app can schedule recordings on the Shield. */
    val recorderApiEnabled: Boolean = false,
    val skipSeconds: Int = 10,
    /** Remembered destination for Real-Debrid downloads (null = ask). */
    val downloadDestination: com.aaron.nasmoviestv.core.recording.SavedDestination? = null,
    val favoritesOrder: List<String> = emptyList(),
    /** Guide channel column width (dp); wide enough for full names by default. */
    val guideChannelWidth: Int = 260,
    /** Manual guide matches: channel key → XMLTV channel id ("" = show no guide for this channel). */
    val epgOverrides: Map<String, String> = emptyMap(),
    // ---- Sable ----
    /** One-time switch of existing installs to the Sable navy theme. */
    val sableThemeApplied: Boolean = false,
    /** One-time: recordings default to Shield internal storage. */
    val recordingDefaultApplied: Boolean = false,
    /** Favorited movies / shows (pinned channels live in the favorites table). */
    val favoriteTitles: List<com.aaron.nasmoviestv.repo.TitleRef> = emptyList(),
    /** Optional metadata add-on link (null = built-in Cinemeta). E.g. an AIOMetadata manifest link. */
    val metadataAddonUrl: String? = null,
    /** Optional extra torrent/stream add-on link (the built-in Torrentio source is always on unless disabled). */
    val torrentAddonUrl: String? = null,
    val builtInTorrentsEnabled: Boolean = true,
    /** Continue Watching context for streamed titles: resume id → how to play it again. */
    val continueRefs: Map<String, com.aaron.nasmoviestv.repo.ContinueRef> = emptyMap(),
    val streamHdOnly: Boolean = false,
    val streamBestQualityOnly: Boolean = false,
    val autoplayNextEpisode: Boolean = true,
    val preferredAudioLang: String? = null,
    /** Distinguishes the legacy unset audio preference from an explicit Original audio choice. */
    val englishAudioDefaultApplied: Boolean = false,
    val preferredSubtitleLang: String? = null,
    val sports: com.aaron.nasmoviestv.repo.SportsSettings = com.aaron.nasmoviestv.repo.SportsSettings(),
    val movieBrowse: CatalogBrowsePrefs = CatalogBrowsePrefs(),
    val showBrowse: CatalogBrowsePrefs = CatalogBrowsePrefs(),
)

/** Pick English for the first playback on a new or upgraded installation. */
internal fun AppSettings.applyEnglishAudioDefault(): AppSettings =
    if (englishAudioDefaultApplied) this
    else copy(preferredAudioLang = preferredAudioLang ?: "English", englishAudioDefaultApplied = true)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("nasmovies_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state
    val value get() = _state.value

    private fun decode(json: String?): AppSettings? = json?.let {
        runCatching { AppJson.decodeFromString(AppSettings.serializer(), it) }.getOrNull()
    }

    private fun load(): AppSettings {
        val primary = prefs.getString("settings", null)
        val valid = decode(primary)
        val backup = if (valid == null) decode(prefs.getString("settings_backup", null)) else null
        if (primary != null && valid == null) {
            Log.w("SettingsStore", "Restoring settings after an unreadable preferences record")
            val edit = prefs.edit().putString("settings_recovery", primary)
            if (backup != null) edit.putString("settings", AppJson.encodeToString(AppSettings.serializer(), backup))
            edit.apply()
        }
        val current = (valid ?: backup ?: AppSettings()).applyEnglishAudioDefault()
        return current.let {
            if (!it.fullThemeApplied) it.copy(
                themePreset = if (it.themePreset == ThemePreset.SABLE && it.customAccent == null) ThemePreset.DEEP_BLUE else it.themePreset,
                fullThemeApplied = true,
                sableThemeApplied = true,
            ) else it
        }
    }

    @Synchronized
    fun update(block: (AppSettings) -> AppSettings) {
        val previous = _state.value
        val next = block(previous)
        val encoded = AppJson.encodeToString(AppSettings.serializer(), next)
        val fallback = AppJson.encodeToString(AppSettings.serializer(), previous)
        _state.value = next
        prefs.edit().putString("settings_backup", fallback).putString("settings", encoded).apply()
    }
}
