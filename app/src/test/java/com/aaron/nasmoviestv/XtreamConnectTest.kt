package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.AllRecordsDns
import com.aaron.nasmoviestv.core.livetv.HttpFetcher
import com.aaron.nasmoviestv.core.livetv.PortalConnect
import com.aaron.nasmoviestv.core.livetv.XtreamAccount
import com.aaron.nasmoviestv.core.livetv.XtreamClient
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy

class XtreamConnectTest {
    @Before fun setup() { AllRecordsDns.clear() }
    @After fun tearDown() { AllRecordsDns.clear() }

    @Test fun noPortTriesAltHttpPortsBeforeHttps() {
        val c = XtreamAccount("http://kytv.xyz", "u", "p").candidates().map { it.baseURL }
        assertEquals("http://kytv.xyz", c.first())
        assertTrue(c.contains("http://kytv.xyz:8080"))
        assertTrue(c.contains("http://kytv.xyz:8000"))
        assertTrue(c.contains("http://kytv.xyz:25461"))
        assertTrue(c.contains("http://kytv.xyz:2095"))
        assertTrue(c.contains("http://kytv.xyz:2082"))
        assertTrue(c.contains("https://kytv.xyz"))
        assertTrue(c.indexOf("http://kytv.xyz:25461") < c.indexOf("https://kytv.xyz"))
        assertTrue(c.indexOf("http://kytv.xyz:8080") < c.indexOf("https://kytv.xyz"))
    }

    @Test fun typedPortDoesNotSprayAltPorts() {
        val c = XtreamAccount("http://kytv.xyz:2095", "u", "p").candidates().map { it.baseURL }
        assertEquals("http://kytv.xyz:2095", c.first())
        assertFalse(c.any { it.contains(":8080") || it.contains(":25461") })
    }

    @Test fun typedHttpsStaysFirstThenHttpAndAltPorts() {
        val c = XtreamAccount("https://kytv.xyz", "u", "p", allowInsecureConnection = true).candidates().map { it.baseURL }
        assertEquals("https://kytv.xyz", c.first())
        assertTrue(c.contains("http://kytv.xyz"))
        assertTrue(c.contains("http://kytv.xyz:25461"))
    }

    @Test fun dnsOrderInterleavesIpv6AndIpv4() {
        val v4 = InetAddress.getByName("172.110.220.61") as Inet4Address
        val v6 = InetAddress.getByName("2001:db8::1") as Inet6Address
        val ordered = AllRecordsDns.order(listOf(v4, v6, InetAddress.getByName("1.2.3.4")))
        assertTrue(ordered[0] is Inet6Address)
        assertTrue(ordered[1] is Inet4Address)
        assertEquals(3, ordered.size)
    }

    @Test fun iptvClientHasNoProxyLongTimeoutAndRetries() {
        val c = PortalConnect.client(false)
        assertEquals(Proxy.NO_PROXY, c.proxy)
        assertEquals(60_000, c.connectTimeoutMillis)
        assertTrue(c.retryOnConnectionFailure)
        assertEquals(AllRecordsDns, c.dns)
        assertTrue(c.followRedirects.not())
    }

    @Test fun defaultAndFallbackUserAgents() {
        assertEquals("TiviMate/5.1.6 (Android 11)", HttpFetcher.DEFAULT_UA)
        assertEquals("okhttp/4.12.0", HttpFetcher.FALLBACK_UA)
        val agents = HttpFetcher().userAgentsToTry()
        assertEquals(listOf(HttpFetcher.DEFAULT_UA, HttpFetcher.IPHONE_UA, HttpFetcher.FALLBACK_UA), agents)
        val custom = HttpFetcher(userAgent = "MyApp/1.0").userAgentsToTry()
        assertEquals("MyApp/1.0", custom.first())
        assertTrue(custom.contains(HttpFetcher.DEFAULT_UA))
        assertTrue(custom.contains(HttpFetcher.FALLBACK_UA))
    }

    @Test fun failureMessageListsAttempts() = runBlocking {
        val server = MockWebServer() // not started as the login host; we point at a closed local port
        try {
            val client = XtreamClient(XtreamAccount("http://127.0.0.1:1", "u", "p"))
            val err = runCatching { client.authenticate() }.exceptionOrNull()
            assertNotNull(err)
            val msg = err!!.message ?: ""
            assertTrue(msg.contains("Tried:"))
            assertTrue(msg.contains("127.0.0.1"))
            assertFalse(msg.contains("no connect"))
            assertTrue(msg.contains("refused") || msg.contains("timed out") || msg.contains("failed to connect") || msg.contains("Failed to connect"))
        } finally {
            runCatching { server.shutdown() }
        }
    }

    @Test fun authenticateFindsServerOnClassicXtreamPort() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val ua = request.getHeader("User-Agent") ?: ""
                val path = request.path ?: ""
                return if (path.contains("player_api.php") && !path.contains("action=")) {
                    MockResponse().setBody("""{"user_info":{"auth":1,"status":"Active","max_connections":1,"allowed_output_formats":["ts"]}}""")
                        .setHeader("X-UA", ua)
                } else MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val port = server.port
            val client = XtreamClient(XtreamAccount("http://127.0.0.1:$port", "user", "pass"))
            val info = client.authenticate()
            assertEquals(1, info.auth)
            assertEquals("http://127.0.0.1:$port", client.account.baseURL)
            val req = server.takeRequest()
            assertEquals("GET", req.method)
            assertEquals(HttpFetcher.DEFAULT_UA, req.getHeader("User-Agent"))
            assertTrue(req.path!!.contains("player_api.php"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun authenticateFallsBackToGetPhpWhenPlayerApiIsMissing() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path ?: ""
                return if (path.contains("get.php")) MockResponse().setBody("#EXTM3U\n#EXTINF:-1,Test\nhttp://127.0.0.1/1.ts\n")
                else MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val client = XtreamClient(XtreamAccount("http://127.0.0.1:${server.port}", "user", "pass"))
            val info = client.authenticate()
            assertEquals(1, info.auth)
        } finally {
            server.shutdown()
        }
    }

    @Test fun shortErrorCompressesTimeoutText() {
        assertEquals("timed out", PortalConnect.shortError(java.net.SocketTimeoutException("failed to connect to kytv.xyz/172.110.220.61 (port 80) after 15000ms")))
        assertEquals("refused", PortalConnect.shortError(java.net.ConnectException("failed to connect, connection refused")))
        assertEquals("tls", PortalConnect.shortError(javax.net.ssl.SSLException("Hostname not verified")))
    }

    @Test fun altPortsListMatchesSpec() {
        assertEquals(listOf(8080, 8000, 25461, 2095, 2082), PortalConnect.altHttpPorts)
        assertEquals(60_000, PortalConnect.CONNECT_TIMEOUT_MS)
        assertEquals(8_000, PortalConnect.ALT_CONNECT_TIMEOUT_MS)
    }

    @Test fun authenticateUsesHttpWithoutSocketPreflight() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"user_info":{"auth":1,"status":"Active"}}"""))
        server.start()
        try {
            val info = XtreamClient(XtreamAccount("http://127.0.0.1:${server.port}", "user", "pass")).authenticate()
            assertEquals(1, info.auth)
            val req = server.takeRequest()
            assertTrue(req.path!!.contains("player_api.php"))
        } finally { server.shutdown() }
    }

    @Test fun m3uFetchUsesSameIptvHttpClient() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("#EXTM3U\n#EXTINF:-1,News\nhttp://127.0.0.1/1.ts\n"))
        server.start()
        try {
            val body = HttpFetcher().text(server.url("/playlist.m3u").toString())
            assertTrue(body.startsWith("#EXTM3U"))
            assertEquals(60_000, PortalConnect.client(false).connectTimeoutMillis)
        } finally { server.shutdown() }
    }
}
