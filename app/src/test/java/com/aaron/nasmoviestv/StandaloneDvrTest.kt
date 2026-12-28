package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.recording.FeedPolicy
import com.aaron.nasmoviestv.core.recording.StreamRecorder
import java.io.ByteArrayOutputStream
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class StandaloneDvrTest {
    // PAT, PMT and synthetic filler packets with a distinguishable final byte.
    private fun sample(type: Int, tag: Int): ByteArray {
        val data = ByteArray(188 * 20)
        repeat(20) { data[it * 188] = 0x47 }
        fun put(at: Int, vararg values: Int) {
            values.forEachIndexed { i, v -> data[at + i] = v.toByte() }
        }
        put(0, 71,64,0,16,0, 0,176,13,0,1,193,0,0, 0,1,224,100)
        put(188, 71,64,100,16,0, 2,176,18,0,1,193,0,0,225,0,240,0, type,225,0,240,0)
        data[data.lastIndex] = tag.toByte()
        return data
    }

    @Test fun rejectsDifferentStationsAndConflictingListings() {
        assertTrue(FeedPolicy.station("FOX Roanoke FHD", "FOX Roanoke HD"))
        assertFalse(FeedPolicy.station("FOX Charlotte HD", "FOX Roanoke HD"))
        assertFalse(FeedPolicy.allowed("fox", "fox", true, false))
        assertFalse(FeedPolicy.allowed("fox", "fox2", true, true))
    }

    @Test fun badBackupIsSkippedAndGoodOneAppendsToOneFile() = runBlocking {
        val server = MockWebServer()
        val first = sample(27, 1)
        val wrong = sample(36, 2)
        val good = sample(27, 3)
        server.start()
        try {
            listOf(first, wrong, good).forEach { server.enqueue(MockResponse().setBody(Buffer().write(it))) }
            var opens = 0
            val output = ByteArrayOutputStream()
            lateinit var recorder: StreamRecorder
            val sink = object : java.io.OutputStream() {
                override fun write(b: Int) { output.write(b) }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    output.write(b, off, len)
                    if (output.size() >= first.size + good.size) recorder.cancel()
                }
            }
            recorder = StreamRecorder(server.url("/main.ts").toString(), null, Instant.now().plusSeconds(8)) { opens++; sink }
            recorder.configureFeeds("FOX HD", listOf("wrong", "good").map {
                LiveChannel(it, "p", "FOX SD", streamURL = server.url("/$it.ts").toString())
            }) { false }
            val result = recorder.run()
            assertEquals(1, opens)
            assertEquals(3, server.requestCount)
            assertArrayEquals(first + good, output.toByteArray())
            assertTrue(result.report.orEmpty().contains("1 incompatible"))
            assertTrue(result.report.orEmpty().contains("1 feed changes"))
        } finally { server.shutdown() }
    }
}
