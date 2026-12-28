package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.repo.Category
import com.aaron.nasmoviestv.ui.livetv.GuideLineup
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideLineupTest {
    private fun channel(key: String, group: String?) =
        LiveChannel(key, "provider", key, group = group, streamURL = "https://example.test/live")

    @Test fun indexesVisibleGroupsWithoutChangingFavoriteOrProviderOrder() {
        val first = channel("one", "US")
        val hidden = channel("two", "UK")
        val ungrouped = channel("three", null)
        val last = channel("four", "US")
        val snapshot = GuideLineup.of(listOf(first, hidden, ungrouped, last), listOf("four", "two", "missing"), setOf("UK"))
        assertEquals(listOf(first, ungrouped, last), snapshot.view(Category.ALL).channels)
        assertEquals(mapOf("one" to 0, "three" to 1, "four" to 2), snapshot.view(Category.ALL).positions)
        assertEquals(listOf(first, last), snapshot.view("US").channels)
        assertEquals(emptyList<LiveChannel>(), snapshot.view("UK").channels)
        assertEquals(listOf(last, hidden), snapshot.view(Category.FAVORITES).channels)
        assertEquals(hidden, snapshot.byKey["two"])
    }
    @Test fun englishPresetKeepsRegularChannelsFirstAndPreservesSavedFavoriteKeys() {
        val loop = channel("loop", "USA | 24/7")
        val regular = channel("live", "USA Sports")
        val spanish = channel("spanish", "USA Latino")
        val unknown = channel("unknown", null)
        val input = listOf(loop, regular, spanish, unknown)
        val favorites = listOf("spanish", "live", "unknown")
        val filtered = GuideLineup.of(input, favorites, emptySet(), englishOnly = true)
        assertEquals(listOf(regular, loop), filtered.view(Category.ALL).channels)
        assertEquals(listOf(regular), filtered.view(Category.FAVORITES).channels)
        assertEquals(favorites.toSet(), filtered.favoriteKeys)
        val override = GuideLineup.of(input, favorites, emptySet(), englishOnly = true, shown = setOf(""))
        assertEquals(listOf(regular, unknown, loop), override.view(Category.ALL).channels)
    }
    @Test fun fullscreenBackTargetsPlayingChannelInSameCategoryOrAll() {
        val watch = channel("sports", "USA Sports")
        val other = channel("news", "USA News")
        val hidden = channel("hidden", "FR | Sports")
        val guide = GuideLineup.of(listOf(other, watch, hidden), emptyList(), emptySet(), englishOnly = true)
        assertEquals("USA Sports", guide.playbackReturnCategory("USA Sports", "sports"))
        assertEquals(Category.ALL, guide.playbackReturnCategory("USA News", "sports"))
        assertEquals(null, guide.playbackReturnCategory("USA News", "hidden"))
    }
}
