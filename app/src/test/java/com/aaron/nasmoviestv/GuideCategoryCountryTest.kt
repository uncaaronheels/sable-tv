package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.GuideCategoryCountry
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideCategoryCountryTest {
    @Test fun providerTagsMapToOneCountryNameAcrossFormats() {
        listOf("US | Sports", "|USA| Local channels", "[US] News", "USA-News", "United States - Local")
            .forEach { assertEquals(it, "United States", GuideCategoryCountry.name(it)) }
        assertEquals("United Kingdom", GuideCategoryCountry.name("UK: Entertainment"))
        assertEquals("Canada", GuideCategoryCountry.name("News [CA]"))
    }

    @Test fun languagesAndBroadRegionsAreNotGuessed() {
        listOf("Spanish Movies", "English News", "LATAM | Sports", "24/7 Movies")
            .forEach { assertEquals(it, GuideCategoryCountry.OTHER, GuideCategoryCountry.name(it)) }
    }
}
