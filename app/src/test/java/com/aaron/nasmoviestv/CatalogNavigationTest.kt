package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.livetv.XtreamVodParsing
import com.aaron.nasmoviestv.data.CatalogBrowsePrefs
import com.aaron.nasmoviestv.data.CatalogSort
import com.aaron.nasmoviestv.data.CatalogSource
import com.aaron.nasmoviestv.ui.Navigator
import com.aaron.nasmoviestv.ui.PlayRequest
import com.aaron.nasmoviestv.ui.Tab
import com.aaron.nasmoviestv.ui.catalog.BrowseEntry
import com.aaron.nasmoviestv.ui.catalog.CatalogBrowse
import com.aaron.nasmoviestv.ui.player.PlaybackController
import com.aaron.nasmoviestv.ui.player.PlayerMode
import org.junit.Assert.*
import org.junit.Test

class CatalogNavigationTest {
    @Test fun sortKeepsTitlesAndFiltersOnlyMatchingEntries() {
        for (type in listOf("movie", "series")) {
            val z = BrowseEntry("$type/1", "Zulu", null, 2025, 7.1, listOf("Drama"), 200, CatalogSource.ONLINE, null)
            val a = BrowseEntry("$type/2", "Alpha", null, 2024, 6.1, listOf("Comedy"), 100, CatalogSource.XTREAM, null)
            val titles = listOf(z, a)
            assertEquals(listOf(a, z), CatalogBrowse.filterAndSort(titles, CatalogBrowsePrefs(sort = CatalogSort.TITLE_AZ), emptyMap()))
            assertTrue(CatalogSort.entries.all { CatalogBrowse.filterAndSort(titles, CatalogBrowsePrefs(sort = it), emptyMap()).size == 2 })
            assertEquals(listOf(a), CatalogBrowse.filterAndSort(titles, CatalogBrowsePrefs(genres = listOf("Comedy")), emptyMap()))
        }
    }

    @Test fun searchBackStopsWithoutOpeningGuideButGuideBackKeepsPreview() {
        val controller = PlaybackController()
        val channel = LiveChannel("p|1", "p", "Test", streamURL = "https://example.invalid/live")
        var guideOpens = 0
        controller.showGuide = { guideOpens++ }
        controller.play(PlayRequest.Live(listOf(channel), 0, returnToOriginOnBack = true))
        assertTrue(controller.backFromLive())
        assertNull(controller.session)
        assertEquals(0, guideOpens)
        controller.play(PlayRequest.Live(listOf(channel), 0))
        assertTrue(controller.backFromLive())
        assertEquals(PlayerMode.PREVIEW, controller.mode)
        assertEquals(1, guideOpens)
    }

    @Test fun sportsBackReturnsToSportsWithoutOpeningGuide() {
        val controller = PlaybackController()
        val nav = Navigator().apply { playback = controller; goTab(Tab.SPORTS) }
        controller.showGuide = { nav.goTab(Tab.GUIDE) }
        val channel = LiveChannel("p|sports", "p", "Sports", streamURL = "https://example.invalid/live")
        nav.playLiveFromOrigin(listOf(channel), 0)
        assertTrue(controller.backFromLive())
        assertEquals(Tab.SPORTS, nav.tab)
        assertNull(controller.session)
    }

    @Test fun vodArrayStreamsEntriesAndAcceptsUtf8Bom() {
        val body = "\uFEFF[" + (1..512).joinToString(",") { """{"stream_id":$it,"name":"Movie $it"}""" } + "]"
        var checks = 0
        val movies = XtreamVodParsing.movies(body.byteInputStream(), "lineup") { checks++ }
        assertEquals(512, movies.size)
        assertEquals("Movie 512", movies.last().name)
        assertTrue(checks >= 4)
    }
}
