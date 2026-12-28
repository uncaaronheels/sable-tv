package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.XtreamAccount
import com.aaron.nasmoviestv.core.livetv.XtreamPortals
import com.aaron.nasmoviestv.data.CatalogBrowsePrefs
import com.aaron.nasmoviestv.data.CatalogSort
import com.aaron.nasmoviestv.data.CatalogSource
import com.aaron.nasmoviestv.data.WatchFilter
import com.aaron.nasmoviestv.data.db.ResumeEntity
import com.aaron.nasmoviestv.ui.catalog.BrowseEntry
import com.aaron.nasmoviestv.ui.catalog.CatalogBrowse
import com.aaron.nasmoviestv.core.TitleCleaner
import com.aaron.nasmoviestv.core.TextNorm
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

class PortalTlsTest {
    @Before fun setup() { XtreamPortals.reset() }
    @After fun tearDown() { XtreamPortals.reset() }

    @Test fun noSchemeUsesHttpsByDefault() {
        val c = XtreamAccount("portal.4kiptvzone.com", "demo", "demo").candidates()
        assertEquals(listOf("https://portal.4kiptvzone.com"), c.map { it.baseURL })
    }

    @Test fun typedHttpsDowngradesOnlyWithOptIn() {
        val strict = XtreamAccount("https://portal.4kiptvzone.com", "demo", "demo")
        assertEquals(listOf("https://portal.4kiptvzone.com"), strict.candidates().map { it.baseURL })
        val c = strict.copy(allowInsecureConnection = true).candidates()
        assertEquals("https://portal.4kiptvzone.com", c[0].baseURL)
        assertEquals("http://portal.4kiptvzone.com", c[1].baseURL)
    }

    @Test fun httpFallbackDropsImplicit443() {
        assertEquals("http://portal.4kiptvzone.com/player_api.php", XtreamPortals.httpFallback("https://portal.4kiptvzone.com/player_api.php"))
        assertEquals("http://portal.4kiptvzone.com/x", XtreamPortals.httpFallback("https://portal.4kiptvzone.com:443/x"))
        assertNull(XtreamPortals.httpFallback("http://portal.4kiptvzone.com/x"))
    }

    @Test fun playbackKeepsHttpsAndFallbackRequiresOptIn() {
        val https = "https://portal.4kiptvzone.com/live/u/p/1.ts"
        assertEquals(https, XtreamPortals.playbackUrl(https))
        assertNull(XtreamPortals.compatibilityFallback(https))
        XtreamPortals.addFromUrl(https)
        assertEquals(https, XtreamPortals.playbackUrl(https))
        assertEquals("http://portal.4kiptvzone.com/live/u/p/1.ts", XtreamPortals.compatibilityFallback(https))
        XtreamPortals.replaceFromUrls(emptyList())
        assertNull(XtreamPortals.compatibilityFallback(https))
        assertEquals("https://real-debrid.com/d/abc", XtreamPortals.playbackUrl("https://real-debrid.com/d/abc"))
    }

    @Test fun sslHostnameMismatchIsDetected() {
        val e = SSLPeerUnverifiedException("Hostname portal.4kiptvzone.com not verified: certificate CN=*.web-hosting.com")
        assertTrue(XtreamPortals.isSslError(e))
        assertTrue(XtreamPortals.isSslError(SSLException("certificate")))
        assertFalse(XtreamPortals.isSslError(IllegalStateException("not a tls problem")))
    }

    @Test fun addFromUrlRegistersHost() {
        XtreamPortals.addFromUrl("http://portal.4kiptvzone.com/player_api.php")
        assertTrue(XtreamPortals.contains("portal.4kiptvzone.com"))
        assertTrue(XtreamPortals.isPortal("https://portal.4kiptvzone.com/xmltv.php"))
        assertFalse(XtreamPortals.isPortal("https://api.real-debrid.com/rest/1.0/user"))
    }
}

class TitleFuzzyMatchTest {
    @Test fun exactAndFuzzyTitles() {
        assertTrue(TextNorm.fuzzyMatch("The Batman", "Batman"))
        assertTrue(TextNorm.fuzzyMatch("The Lord of the Rings", "Lord of the Rings"))
        assertTrue(TextNorm.fuzzyMatch("Amélie", "Amelie"))
        assertFalse(TextNorm.fuzzyMatch("It", "It Chapter Two"))
        assertFalse(TextNorm.fuzzyMatch("Star", "Star Wars"))
        assertTrue(TitleCleaner.clean("The.Batman.2022.1080p.mkv").title.let { TextNorm.fuzzyMatch(it, "The Batman") })
    }
}

class CatalogBrowseLogicTest {
    private fun entry(title: String, year: Int? = 2020, source: CatalogSource = CatalogSource.ONLINE, rating: Double? = 7.0, genres: List<String> = listOf("Drama"), added: Long = 0, resumeId: String? = title) =
        BrowseEntry(title, title, null, year, rating, genres, added, source, resumeId)

    @Test fun sortAndFilters() {
        val items = listOf(
            entry("Zodiac", 2007, rating = 7.7, added = 1),
            entry("Amelie", 2001, rating = 8.3, added = 3, genres = listOf("Comedy", "Romance")),
            entry("Arrival", 2016, rating = 8.0, added = 2, source = CatalogSource.NAS),
        )
        val az = CatalogBrowse.filterAndSort(items, CatalogBrowsePrefs(sort = CatalogSort.TITLE_AZ), emptyMap())
        assertEquals(listOf("Amelie", "Arrival", "Zodiac"), az.map { it.title })
        val newest = CatalogBrowse.filterAndSort(items, CatalogBrowsePrefs(sort = CatalogSort.YEAR_NEW), emptyMap())
        assertEquals(listOf("Arrival", "Zodiac", "Amelie"), newest.map { it.title })
        val comedy = CatalogBrowse.filterAndSort(items, CatalogBrowsePrefs(genres = listOf("Comedy")), emptyMap())
        assertEquals(listOf("Amelie"), comedy.map { it.title })
        val tens = CatalogBrowse.filterAndSort(items, CatalogBrowsePrefs(decades = listOf(2010)), emptyMap())
        assertEquals(listOf("Arrival"), tens.map { it.title })
        val nas = CatalogBrowse.filterAndSort(items, CatalogBrowsePrefs(sources = listOf(CatalogSource.NAS)), emptyMap())
        assertEquals(listOf("Arrival"), nas.map { it.title })
        val resume = mapOf("Zodiac" to ResumeEntity("Zodiac", "Zodiac", 40.0, 100.0, 1L))
        val mid = CatalogBrowse.filterAndSort(items, CatalogBrowsePrefs(watch = WatchFilter.IN_PROGRESS), resume)
        assertEquals(listOf("Zodiac"), mid.map { it.title })
    }
}
