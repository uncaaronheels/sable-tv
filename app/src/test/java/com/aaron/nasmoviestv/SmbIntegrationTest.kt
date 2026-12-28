package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.FolderRole
import com.aaron.nasmoviestv.core.Library
import com.aaron.nasmoviestv.core.SmbSource
import com.aaron.nasmoviestv.smb.SmbClient
import com.aaron.nasmoviestv.smb.SmbHttpProxy
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs only when NASMOVIES_SMB_HOST is set (a throwaway Samba share laid out like the WD "Public" share):
 *   NASMOVIES_SMB_HOST=127.0.0.1 ./gradlew testDebugUnitTest --tests '*SmbIntegrationTest*'
 */
class SmbIntegrationTest {
    private val host = System.getenv("NASMOVIES_SMB_HOST")
    private fun client() = SmbClient(SmbSource("nas", "Test NAS", host!!, System.getenv("NASMOVIES_SMB_SHARE") ?: "Public", System.getenv("NASMOVIES_SMB_USER") ?: ""), System.getenv("NASMOVIES_SMB_PASS"))

    @Test fun scanPublicShareLikeTheApp() = runBlocking {
        assumeTrue(host != null)
        val c = client()
        assertTrue(c.testConnection().startsWith("Connected"))
        val items = SmbSource.defaultFolders().flatMap { c.scan(it.path, it.role) }
        val movies = items.filter { it.role == FolderRole.MOVIES }.map { it.title }.sorted()
        assertEquals(listOf("Alien", "The Matrix"), movies)
        assertTrue(items.none { it.path.contains(".wdmc") })
        val shows = Library.groupShows(items)
        assertEquals("Breaking Bad", shows.single().name)
        assertEquals(2, shows.single().seasons[1]!!.size)
        assertEquals("Evening News", items.single { it.role == FolderRole.RECORDINGS }.title)
    }

    @Test fun writeRecordingToNasAndStreamThroughProxyWithRanges() = runBlocking {
        assumeTrue(host != null)
        val c = client()
        val path = c.uniquePath("/Recordings/Test Show/Test Show - 2026-10-10 2000.ts")
        val data = ByteArray(300_000) { (it % 251).toByte() }
        c.openOutput(path).use { it.write(data) }
        try {
            assertEquals(data.size.toLong(), c.length(path))
            assertTrue(c.uniquePath(path).endsWith("(2).ts"))
            val proxy = SmbHttpProxy()
            val url = proxy.urlFor(c, path)
            val http = OkHttpClient()
            http.newCall(Request.Builder().url(url).header("Range", "bytes=1000-1999").build()).execute().use { r ->
                assertEquals(206, r.code)
                assertEquals("bytes 1000-1999/300000", r.header("Content-Range"))
                assertTrue(r.body!!.bytes().contentEquals(data.copyOfRange(1000, 2000)))
            }
            http.newCall(Request.Builder().url(url).build()).execute().use { r -> assertEquals(300_000, r.body!!.bytes().size) }
            http.newCall(Request.Builder().url(url.replaceAfterLast('/', "nope")).build()).execute().use { r -> assertEquals(404, r.code) }
            proxy.stop()
            assertTrue(c.freeSpace() > 0)
        } finally { c.delete(path) }
    }
}
