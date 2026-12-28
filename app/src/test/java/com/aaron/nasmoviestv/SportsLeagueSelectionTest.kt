package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.repo.LeagueChannelSelection
import com.aaron.nasmoviestv.repo.SportsSettings
import org.junit.Assert.*
import org.junit.Test

class SportsLeagueSelectionTest {
    private val sports = LiveChannel("p|2", "p", "ESPN", group = "USA Sports", streamURL = "https://example.test/live")
    private val cbs = LiveChannel("p|3", "p", "CBS", group = "USA Local", streamURL = "https://example.test/live")

    @Test fun settingsKeepSelectionsScopedToEachSportAfterReload() {
        val nfl = LeagueChannelSelection().toggleCategory(" USA SPORTS ").toggleCategory("USA Local")
            .copy(removedChannelKeys = setOf(cbs.key))
        val nhl = LeagueChannelSelection().toggleCategory("USA Local")
        val saved = SportsSettings(leagueChannels = mapOf("NFL" to nfl, "NHL" to nhl))
        val encoded = AppJson.encodeToString(SportsSettings.serializer(), saved)
        assertFalse(encoded.contains("normalizedCategories"))
        val reload = AppJson.decodeFromString(SportsSettings.serializer(), encoded)
        assertTrue(reload.leagueChannels.getValue("NFL").allows(sports, automatic = false))
        assertFalse(reload.leagueChannels.getValue("NFL").allows(cbs, automatic = true))
        assertTrue(reload.leagueChannels.getValue("NHL").allows(cbs, automatic = false))
        assertFalse(reload.leagueChannels.getValue("NHL").allows(sports, automatic = true))
    }

    @Test fun emptyManualSelectionDoesNotSilentlyReturnToAutomatic() {
        val removed = LeagueChannelSelection().toggleCategory("USA Sports").toggleCategory("usa sports")
        assertFalse(removed.allows(sports, automatic = true))
        assertTrue(removed.copy(categories = null).allows(sports, automatic = true))
        assertTrue(AppJson.decodeFromString(SportsSettings.serializer(), "{}").leagueChannels.isEmpty())
    }
}
