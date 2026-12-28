package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.realdebrid.RdAuth
import com.aaron.nasmoviestv.core.realdebrid.RdException
import com.aaron.nasmoviestv.core.realdebrid.RealDebridClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Account files only: device sign-in, downloads, torrents, torrent info, unrestrict, token refresh. */
class RealDebridTest {
    private lateinit var server: MockWebServer
    private var approved = false
    private var tokenCalls = 0
    private val seen = mutableListOf<String>()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                seen += request.method + " " + p.substringBefore('?')
                return when {
                    p.startsWith("/oauth/v2/device/code") -> {
                        assertTrue(p.contains("client_id=X245A4XAIBGVM")); assertTrue(p.contains("new_credentials=yes"))
                        MockResponse().setBody("""{"device_code":"DC","user_code":"ABCD1234","interval":1,"expires_in":30,"verification_url":"https://real-debrid.com/device"}""")
                    }
                    p.startsWith("/oauth/v2/device/credentials") -> if (approved) MockResponse().setBody("""{"client_id":"CID","client_secret":"SEC"}""") else { approved = true; MockResponse().setResponseCode(403).setBody("""{"error":"pending","error_code":0}""") }
                    p.startsWith("/oauth/v2/token") -> { tokenCalls++; MockResponse().setBody("""{"access_token":"AT$tokenCalls","expires_in":3600,"token_type":"Bearer","refresh_token":"RT"}""") }
                    p.startsWith("/rest/1.0/downloads") -> if (request.getHeader("Authorization") == "Bearer EXPIRED") MockResponse().setResponseCode(401).setBody("""{"error":"bad_token","error_code":8}""")
                        else MockResponse().setBody("""[{"id":"D1","filename":"Movie.2020.mkv","filesize":123,"link":"https://rd/l1","host":"real-debrid.com","download":"https://dl/Movie.2020.mkv","streamable":1}]""")
                    p.startsWith("/rest/1.0/torrents/info/T1") -> MockResponse().setBody("""{"id":"T1","filename":"Show S01","bytes":10,"progress":100,"status":"downloaded",
                        "files":[{"id":1,"path":"/Show/E01.mkv","bytes":5,"selected":1},{"id":2,"path":"/Show/info.nfo","bytes":1,"selected":0},{"id":3,"path":"/Show/E02.mkv","bytes":5,"selected":1}],"links":["https://rd/a","https://rd/b"]}""")
                    p.startsWith("/rest/1.0/torrents") -> MockResponse().setBody("""[{"id":"T1","filename":"Show S01","bytes":10,"progress":100,"status":"downloaded","links":["https://rd/a"]},{"id":"T2","filename":"X","progress":42.5,"status":"downloading"}]""")
                    p.startsWith("/rest/1.0/unrestrict/link") -> MockResponse().setBody("""{"id":"U","filename":"E01.mkv","filesize":5,"link":"https://rd/a","download":"https://dl/E01.mkv","streamable":1}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }
    @After fun tearDown() = server.shutdown()

    private fun client(auth: RdAuth?) = RealDebridClient(auth, OkHttpClient(), server.url("/rest/1.0/").toString(), server.url("/oauth/v2/").toString())

    @Test fun deviceSignInAndAccountLists() = runBlocking {
        val c = client(null)
        try { c.downloads(); fail() } catch (e: RdException.NotSignedIn) {}
        val code = c.startDeviceSignIn()
        assertEquals("ABCD1234", code.userCode)
        val auth = c.waitForApproval(code)
        assertEquals("AT1", auth.accessToken); assertTrue(auth.isOAuth)
        assertEquals("https://dl/Movie.2020.mkv", c.downloads().single().download)
        val ts = c.torrents()
        assertEquals(listOf("Ready", "Downloading 42%"), ts.map { it.statusText })
        val info = c.torrentInfo("T1")
        val selected = info.files.filter { it.selected == 1 }.zip(info.links)
        assertEquals(listOf("E01.mkv" to "https://rd/a", "E02.mkv" to "https://rd/b"), selected.map { it.first.name to it.second })
        assertEquals("https://dl/E01.mkv", c.unrestrict("https://rd/a").download)
        // Only account endpoints were used: no search / magnets / addMagnet
        assertTrue(seen.none { it.contains("addMagnet") || it.contains("search") || it.contains("instantAvailability") })
    }

    @Test fun expiredTokenIsRefreshed() = runBlocking {
        val c = client(RdAuth("CID", "SEC", "EXPIRED", "RT", expiresAt = Long.MAX_VALUE))
        assertEquals(1, c.downloads().size)
        assertEquals(1, tokenCalls)
        assertEquals("AT1", c.auth!!.accessToken)
    }
}
