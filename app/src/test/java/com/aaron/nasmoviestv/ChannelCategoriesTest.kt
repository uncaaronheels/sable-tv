package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.ChannelCategories as Categories
import org.junit.Assert.*
import org.junit.Test

class ChannelCategoriesTest {
    @Test fun findsUsaEvenWithoutPipeSeparators() {
        listOf("USA Sports", "US_Sports", "U.S.A. / Local", "USA - ESPN", "United States Sports", "[USA] Sports")
            .forEach { assertEquals(it, "United States", Categories.region(it)) }
    }

    @Test fun englishPresetUsesLanguageAndRegionAndLetsUserOverride() {
        listOf("USA Sports", "UK Sports", "English Sports", "[ENG] News", "Canada Sports").forEach {
            assertTrue(it, Categories.visible(it, true, emptySet(), emptySet()))
        }
        listOf("USA Latino", "Canada French News", "CA | FR | Sports", "FR | Sports", "24/7 Cartoons", "").forEach {
            assertFalse(it, Categories.visible(it, true, emptySet(), emptySet()))
            assertTrue(it, Categories.visible(it, true, setOf(it), emptySet()))
            assertFalse(it, Categories.visible(it, true, setOf(it), setOf(it)))
        }
    }

    @Test fun sportsAndLivePutAroundTheClockCategoriesAfterRegularOnes() {
        val groups = listOf("USA 24/7 NFL", "United States News", "UK Sport", "USA NFL", "USA 24-7 NBA")
        val sports = groups.sortedWith(Categories.order({ it }, sportsFirst = true))
        assertEquals(listOf("USA NFL", "UK Sport"), sports.take(2))
        assertTrue(sports.takeLast(2).all(Categories::is247))
        val live = groups.sortedWith(Categories.order({ it }))
        assertTrue(live.takeLast(2).all(Categories::is247))
        assertEquals("United States News", live.first())
    }
}
