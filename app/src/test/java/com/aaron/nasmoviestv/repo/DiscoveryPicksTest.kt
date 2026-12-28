package com.aaron.nasmoviestv.repo

import com.aaron.nasmoviestv.data.CatalogBrowsePrefs
import org.junit.Assert.*
import org.junit.Test

class DiscoveryPicksTest {
    @Test fun themeFindsTitlesWithoutChristmasInTheirNames() {
        assertTrue(DiscoveryPicks.match("movie", emptyList(), true).any { it.id == "tt0099785" })
        assertTrue(DiscoveryPicks.match("series", listOf("Disney"), true).any { it.id == "tt17047510" })
        assertTrue(DiscoveryPicks.match("movie", listOf("Marvel"), true).isEmpty())
    }
    @Test fun clearingFiltersClearsBrandsAndThemes() {
        val p = CatalogBrowsePrefs(studios = listOf("Pixar"), christmas = true)
        assertTrue(p.hasFilters)
        assertFalse(p.cleared().hasFilters)
        assertTrue(DiscoveryPicks.match("movie", listOf("Pixar"), false).all { it.type == "movie" })
    }
}
