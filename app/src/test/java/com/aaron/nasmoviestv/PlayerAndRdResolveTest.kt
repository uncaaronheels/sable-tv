package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.realdebrid.RdAuth
import com.aaron.nasmoviestv.core.realdebrid.RdResolveException
import com.aaron.nasmoviestv.core.realdebrid.RdTorrentInfo
import com.aaron.nasmoviestv.core.realdebrid.RdTorrentResolver
import com.aaron.nasmoviestv.core.realdebrid.RealDebridClient
import com.aaron.nasmoviestv.ui.player.PlayerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit

class PlayerAndRdResolveTest {
    private val hash = "a".repeat(40)
    private lateinit var server: MockWebServer
    private var unrestrictDelayMs = 0L

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                return when {
                    p.startsWith("/rest/1.0/torrents/info/") -> MockResponse().setBody(
                        """{"id":"T1","filename":"Movie","bytes":10,"progress":100,"status":"downloaded",
                        "files":[{"id":1,"path":"/Movie.mkv","bytes":10,"selected":1}],"links":["https://rd/a"]}"""
                    )
                    p.startsWith("/rest/1.0/torrents") -> MockResponse().setBody(
                        """[{"id":"T1","filename":"Movie","hash":"$hash","bytes":10,"progress":100,"status":"downloaded","links":["https://rd/a"]}]"""
                    )
                    p.startsWith("/rest/1.0/unrestrict/link") -> {
                        val r = MockResponse().setBody(
                            """{"id":"U","filename":"Movie.mkv","filesize":10,"link":"https://rd/a","download":"https://dl/Movie.mkv","streamable":1}"""
                        )
                        if (unrestrictDelayMs > 0) r.setBodyDelay(unrestrictDelayMs, TimeUnit.MILLISECONDS) else r
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.shutdown()

    private fun client() = RealDebridClient(
        RdAuth("CID", "SEC", "AT", "RT", expiresAt = Long.MAX_VALUE),
        OkHttpClient(),
        server.url("/rest/1.0/").toString(),
        server.url("/oauth/v2/").toString(),
    )

    @Test fun fastLiveTuneShortensDefaultButHonorsRaisedBufferAndRetry() {
        assertEquals(800, PlayerOptions.liveTuneCacheMs(2000, fast = true))
        assertEquals(1000, PlayerOptions.liveTuneCacheMs(1000, fast = true))
        assertEquals(3000, PlayerOptions.liveTuneCacheMs(3000, fast = true))
        assertEquals(8000, PlayerOptions.liveTuneCacheMs(8000, fast = true))
        assertEquals(2000, PlayerOptions.liveTuneCacheMs(2000, fast = false))
    }

    @Test fun vodHttpOptionsFloorCacheAndKeepAutomaticClockCorrection() {
        val opts = PlayerOptions.vodHttpMediaOptions(2000)
        assertTrue(opts.contains(":network-caching=4000"))
        assertTrue(opts.contains(":clock-jitter=5000"))
        assertTrue(opts.contains(":clock-synchro=-1"))
        val raised = PlayerOptions.vodHttpMediaOptions(8000)
        assertTrue(raised.contains(":network-caching=8000"))
        assertFalse(raised.contains(":network-caching=4000"))
    }

    @Test fun unrestrictTimeoutThrowsClearError() = runBlocking {
        unrestrictDelayMs = 3_000
        val resolver = RdTorrentResolver(client(), unrestrictTimeoutMs = 200)
        val err = runCatching { resolver.resolve(hash, 0, null, null) }.exceptionOrNull()
        assertTrue(err is RdResolveException)
        assertTrue(err!!.message!!.contains("too long"))
    }

    @Test fun unrestrictCanBeCancelled() = runBlocking {
        unrestrictDelayMs = 5_000
        val resolver = RdTorrentResolver(client(), unrestrictTimeoutMs = 20_000)
        val job = async { resolver.resolve(hash, 0, null, null) }
        delay(150)
        job.cancel()
        val err = runCatching { job.await() }.exceptionOrNull()
        assertTrue(err is CancellationException)
    }

    @Test fun unrestrictSucceedsWhenFast() = runBlocking {
        unrestrictDelayMs = 0
        val resolved = RdTorrentResolver(client(), unrestrictTimeoutMs = 5_000).resolve(hash, 0, null, null)
        assertEquals("https://dl/Movie.mkv", resolved.unrestricted.download)
    }

    @Test fun cachedSeasonPackSelectsTheRequestedEpisode() = runBlocking {
        respondWith(
            """[{"id":"T1","filename":"Series","hash":"$hash","status":"downloaded"}]""",
            seasonPack("T1", "downloaded", selectedId = 1),
            """{"id":"T2"}""",
            seasonPack("T2", "waiting_files_selection"),
            "{}",
            seasonPack("T2", "downloaded", selectedId = 2),
            """{"id":"U2","filename":"Series.S01E02.mkv","link":"https://rd/2","download":"https://dl/2"}""",
        )

        val resolved = RdTorrentResolver(client()).resolve(hash, fileIdx = 1, season = 1, episode = 2)

        assertEquals("T2", resolved.torrentId)
        assertEquals("https://rd/2", resolved.link)
        assertFalse(resolved.reused)
        val requests = List(server.requestCount) { server.takeRequest(1, TimeUnit.SECONDS)!! }
        assertEquals("files=2", requests.single { it.path == "/rest/1.0/torrents/selectFiles/T2" }.body.readUtf8())
    }

    @Test fun wrongDownloadedEpisodeDoesNotReplaceTheRequestedSelection() = runBlocking {
        respondWith(
            "[]",
            """{"id":"T2"}""",
            seasonPack("T2", "waiting_files_selection"),
            "{}",
            seasonPack("T2", "downloaded", selectedId = 1),
        )

        val error = runCatching { RdTorrentResolver(client()).resolve(hash, fileIdx = null, season = 1, episode = 2) }
            .exceptionOrNull()

        assertTrue(error is RdResolveException)
        assertTrue(error?.message.orEmpty().contains("S01E02"))
        assertEquals(5, server.requestCount)
    }

    @Test fun singleVideoFallbackRejectsAnExplicitlyDifferentEpisode() {
        val tagged = RdTorrentInfo.File(1, "/S01E01.mkv")
        val untagged = RdTorrentInfo.File(1, "/Untitled.mkv")
        assertNull(RdTorrentResolver.chooseFile(listOf(tagged), null, 1, 2))
        assertEquals(untagged, RdTorrentResolver.chooseFile(listOf(untagged), null, 1, 2))
    }

    private fun seasonPack(id: String, status: String, selectedId: Int? = null): String {
        val links = selectedId?.let { "\"https://rd/$it\"" }.orEmpty()
        return """{"id":"$id","filename":"Series","status":"$status","files":[
            {"id":1,"path":"/Series.S01E01.mkv","selected":${if (selectedId == 1) 1 else 0}},
            {"id":2,"path":"/Series.S01E02.mkv","selected":${if (selectedId == 2) 1 else 0}}],"links":[$links]}"""
    }

    private fun respondWith(vararg bodies: String) {
        val responses = ConcurrentLinkedQueue(bodies.toList())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = responses.poll()?.let { MockResponse().setBody(it) }
                ?: MockResponse().setResponseCode(404)
        }
    }
}
