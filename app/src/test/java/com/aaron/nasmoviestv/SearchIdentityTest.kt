package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.ui.search.SearchIdentity
import com.aaron.nasmoviestv.ui.search.SearchOrigin
import com.aaron.nasmoviestv.ui.search.mergeSearchResults
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchIdentityTest {
    private fun title(id: String, year: Int? = null, source: SearchOrigin = SearchOrigin.ONLINE,
                      type: String = "movie", name: String = "The Odyssey", imdb: String? = null) =
        SearchIdentity(type, name, year, source, id, imdb)

    @Test fun groupsAllSourcesOneCardWithoutLosingEntries() {
        val titles = listOf(title("online", 2026, imdb = "tt123"), title("nas", 2026, SearchOrigin.NAS),
            title("iptv", source = SearchOrigin.IPTV, name = "The Odyssey!"))
        assertEquals(titles, mergeSearchResults(titles) { it }.single().entries)
    }

    @Test fun keepsRemakesAndMovieVersusSeriesDistinct() {
        val titles = listOf(title("new", 2026, imdb = "tt1"), title("old", 1997, imdb = "tt2"),
            title("series", 1997, type = "series", imdb = "tt3"), title("unmarked", source = SearchOrigin.NAS))
        assertEquals(4, mergeSearchResults(titles) { it }.size)
    }

    @Test fun strongDistinctIdentitiesDoNotCollapseDespiteMatchingTitleAndYear() {
        val titles = listOf(title("a", 2026, imdb = "tt1"), title("b", 2026, imdb = "tt2"),
            title("c", 2026, imdb = "tt1"), title("d", 2026, SearchOrigin.IPTV),
            title("e", 2026, SearchOrigin.NAS))
        val groups = mergeSearchResults(titles) { it }
        assertEquals(listOf(listOf("a", "c"), listOf("b"), listOf("d", "e")), groups.map { g -> g.entries.map { it.id } })
        assertEquals(groups.size, groups.map { it.key }.distinct().size)
    }

    @Test fun trustedIdMergesDifferentTitleAliasesAndTheirLocalCopies() {
        val results = listOf(title("1", 2001, imdb = "tt1", name = "Spirited Away"),
            title("2", 2001, imdb = "tt1", name = "Sen to Chihiro"),
            title("3", 2001, SearchOrigin.NAS, name = "Sen to Chihiro"),
            title("4", 2001, imdb = "tt2", name = "Sen to Chihiro"))
        val groups = mergeSearchResults(results) { it }
        assertEquals(listOf(listOf("1", "2"), listOf("3", "4")), groups.map { g -> g.entries.map { it.id }.sorted() })
    }

    @Test fun cardKeyStaysTheSameWhenOnlineResultProvidesArtwork() {
        val onlyNas = title("local", 2026, SearchOrigin.NAS)
        val withOnline = listOf(title("online", 2026, imdb = "tt1"), onlyNas)
        assertEquals(mergeSearchResults(listOf(onlyNas)) { it }.single().key,
            mergeSearchResults(withOnline) { it }.single().key)
    }
}
