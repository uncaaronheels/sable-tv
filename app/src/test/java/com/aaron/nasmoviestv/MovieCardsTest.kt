package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.VodMovie
import com.aaron.nasmoviestv.core.stremio.StremioMeta
import com.aaron.nasmoviestv.data.CatalogBrowsePrefs
import com.aaron.nasmoviestv.data.CatalogSource
import com.aaron.nasmoviestv.ui.catalog.BrowseEntry
import com.aaron.nasmoviestv.ui.catalog.CatalogBrowse
import com.aaron.nasmoviestv.ui.catalog.MovieCards
import org.junit.Assert.*
import org.junit.Test

class MovieCardsTest {
    private val title = "The Avengers"
    private val metadata = StremioMeta("tt0848228", "movie", title, year = 2012)
    private val catalog = BrowseEntry("catalog", title, null, 2012, null, emptyList(), 0L,
        CatalogSource.ONLINE, null, meta = metadata, studioTags = listOf("Marvel"))

    private fun provider(id: Int, year: Int = 2012, suffix: String = "4K"): BrowseEntry {
        val vod = VodMovie("p", id.toString(), "$title ($year) $suffix", "poster", null, null, "mp4", null, 1L)
        return BrowseEntry("vod:$id", title, vod.icon, year, null, emptyList(), 1L,
            CatalogSource.XTREAM, null, vodMovie = vod, studioTags = listOf("Marvel"))
    }

    @Test fun filteredGridCollapsesDifferentProviderIdsIntoOneCard() {
        val entries = listOf(catalog) + (1..6).map { provider(it) }
        val prefs = CatalogBrowsePrefs(studios = listOf("Marvel"))
        val merged = CatalogBrowse.filterAndSort(entries, prefs, emptyMap(), movies = true).single()
        assertEquals(metadata, merged.meta)
        assertEquals("poster", merged.image)
        assertTrue(merged.multipleCopies)
        assertEquals("1", CatalogBrowse.filterAndSort(entries, prefs.copy(sources = listOf(CatalogSource.XTREAM)),
            emptyMap(), movies = true).single().vodMovie?.streamId)
    }

    @Test fun remakesAndKnownEditionsRemainSeparate() {
        val list = MovieCards.collapse(listOf(catalog, provider(1, 1998), provider(2, suffix = "Extended Cut")))
        assertEquals(3, list.size)
        assertNull(MovieCards.key(title, null, null))
        assertEquals(MovieCards.key(title, null, "poster?one"), MovieCards.key(title, null, "poster?two"))
    }
}
