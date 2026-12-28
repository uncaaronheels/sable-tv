package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.tmdb.TmdbClient
import com.aaron.nasmoviestv.core.tmdb.TmdbDiscoveryQuery
import com.aaron.nasmoviestv.core.tmdb.discover
import com.aaron.nasmoviestv.core.tmdb.discoveredMeta
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

class TmdbDiscoveryTest {
    @Test fun paginatedMovieFiltersQueryMetadataAndKeepMovieTitleRef() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"total_pages":12,"results":[{"id":77,"title":"Christmas movie","release_date":"1995-12-25","genre_ids":[35],"poster_path":"/poster.jpg"}]}"""))
            val tmdb = TmdbClient("test-key", base = server.url("/3").toString().removeSuffix("/"))
            val page = tmdb.discover("movie", 2, TmdbDiscoveryQuery(listOf("Comedy"), 1990, 1999, "title_az", listOf("Disney", "Pixar"), true))
            val url = server.takeRequest(1, TimeUnit.SECONDS)!!.requestUrl!!
            assertEquals("/3/discover/movie", url.encodedPath)
            assertEquals("2", url.queryParameter("page"))
            assertEquals("1990-01-01", url.queryParameter("primary_release_date.gte"))
            assertEquals("1999-12-31", url.queryParameter("primary_release_date.lte"))
            assertEquals("35", url.queryParameter("with_genres"))
            assertEquals("207317", url.queryParameter("with_keywords"))
            assertEquals("title.asc", url.queryParameter("sort_by"))
            assertEquals(setOf("2", "6125", "158526", "670", "3475", "241784", "3"), url.queryParameter("with_companies")!!.split("|").toSet())
            assertEquals(12, page.totalPages)
            assertEquals("tmdb:77", page.items.single().id)
            assertEquals("movie", page.items.single().type)
            assertEquals(listOf("Comedy"), page.items.single().genres)
        }
    }

    @Test fun seriesDetailsExposeImdbIdentityAndRealEpisodeKeys() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"id":9,"name":"Show","first_air_date":"2024-12-25","seasons":[{"season_number":1,"episode_count":1}],"external_ids":{"imdb_id":"tt12345"}}"""))
            server.enqueue(MockResponse().setBody("""{"episodes":[{"season_number":1,"episode_number":1,"name":"Pilot"}]}"""))
            val tmdb = TmdbClient("test-key", base = server.url("/3").toString().removeSuffix("/"))
            val info = tmdb.discoveredMeta("series", 9)
            val details = server.takeRequest(1, TimeUnit.SECONDS)!!.requestUrl!!
            assertEquals("/3/tv/9", details.encodedPath)
            assertEquals("external_ids,credits,videos", details.queryParameter("append_to_response"))
            assertEquals("/3/tv/9/season/1", server.takeRequest(1, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath)
            assertEquals("tt12345", info.imdb)
            assertEquals("tmdb:9", info.id)
            assertEquals("tt12345:1:1", info.videos.single().id)
        }
    }

    @Test fun tvFranchiseAndChristmasUseAndKeywords() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"total_pages":1,"results":[{"id":11,"name":"Star Wars Special","first_air_date":"2024-12-25","genre_ids":[10765]}]}"""))
            val tmdb = TmdbClient("test-key", base = server.url("/3").toString().removeSuffix("/"))
            val result = tmdb.discover("series", 1, TmdbDiscoveryQuery(genres = listOf("Sci-Fi"), sort = "year_old", studios = listOf("Star Wars"), christmas = true))
            val url = server.takeRequest(1, TimeUnit.SECONDS)!!.requestUrl!!
            assertEquals("/3/discover/tv", url.encodedPath)
            assertEquals("first_air_date.asc", url.queryParameter("sort_by"))
            assertEquals("10765", url.queryParameter("with_genres"))
            assertEquals("207317,379196", url.queryParameter("with_keywords"))
            assertEquals("series", result.items.single().type)
        }
    }
}
