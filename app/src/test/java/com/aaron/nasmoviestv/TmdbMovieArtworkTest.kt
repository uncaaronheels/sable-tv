package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.TitleCleaner
import com.aaron.nasmoviestv.core.tmdb.TmdbClient
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.TimeUnit

class TmdbMovieArtworkTest {
    @Test fun retryApproximateReleaseYearAcceptsPunctuationAndLeadingArticle() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"results":[]}"""))
            server.enqueue(MockResponse().setBody("""{"results":[{"id":100,"title":"Fantastic Four","release_date":"2005-07-08","poster_path":"/old.jpg"},{"id":202,"title":"The Fantastic Four: First Steps","release_date":"2025-07-25","poster_path":"/right.jpg"}]}"""))
            val tmdb = TmdbClient("test-key", base = server.url("/3").toString().removeSuffix("/"))
            val artwork = tmdb.searchMovie("Fantastic Four First Steps", 2026)
            assertEquals("https://image.tmdb.org/t/p/w342/right.jpg", artwork?.posterUrl)
            assertEquals("2026", server.takeRequest(1, TimeUnit.SECONDS)?.requestUrl?.queryParameter("year"))
            assertNull(server.takeRequest(1, TimeUnit.SECONDS)?.requestUrl?.queryParameter("year"))
        }
    }

    @Test fun unrelatedPictureIsNotUsedForMovie() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"results":[{"id":100,"title":"Jurassic World","release_date":"2015-06-12","poster_path":"/wrong.jpg"}]}"""))
            assertNull(TmdbClient("test-key", base = server.url("/3").toString().removeSuffix("/")).searchMovie("Jurassic World Rebirth", null))
        }
    }

    @Test fun bracketedYearFromNasFilenameIsPreserved() {
        val item = TitleCleaner.clean("Jurassic.World.Rebirth.[2025].[1080p].mkv")
        assertEquals("Jurassic World Rebirth", item.title)
        assertEquals(2025, item.year)
    }
}
