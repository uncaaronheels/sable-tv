package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.livetv.ResolvedPlaylist
import com.aaron.nasmoviestv.core.recording.HlsPlaylist
import com.aaron.nasmoviestv.core.recording.JobStatus
import com.aaron.nasmoviestv.core.recording.PairingManager
import com.aaron.nasmoviestv.core.recording.RecordedItem
import com.aaron.nasmoviestv.core.recording.RecorderApi
import com.aaron.nasmoviestv.core.recording.RecorderApiRouter
import com.aaron.nasmoviestv.core.recording.RecorderBackend
import com.aaron.nasmoviestv.core.recording.RecorderSettings
import com.aaron.nasmoviestv.core.recording.RecordingFileNamer
import com.aaron.nasmoviestv.core.recording.RecordingJob
import com.aaron.nasmoviestv.core.recording.RecordingPadding
import com.aaron.nasmoviestv.core.recording.RecordingRule
import com.aaron.nasmoviestv.core.recording.RecordingScheduler
import com.aaron.nasmoviestv.core.recording.StreamRecorder
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneOffset

class RecorderTest {
    private val t0 = Instant.parse("2026-10-10T20:00:00Z")
    private val ch = LiveChannel("p|bbc1", "p", "BBC One", tvgID = "bbc1.uk", streamURL = "http://x/1.ts")
    private fun prog(title: String, startMin: Long, lenMin: Long, s: Int? = null, e: Int? = null, repeat: Boolean = false) =
        EpgProgramme("bbc1.uk", t0.plusSeconds(startMin * 60), t0.plusSeconds((startMin + lenMin) * 60), title, season = s, episode = e, previouslyShown = repeat)

    @Test fun interruptedGameKeepsSeparateFilesAndHonorsCancellation() {
        val p = prog("NFL Football", 0, 180)
        val rule = RecordingRule.once(p, ch, null).copy(id = "sport-game")
        val job = RecordingJob.create(rule, ch.streamURL, null, p, RecordingPadding())
            .copy(status = JobStatus.RECORDING, filePath = "first.ts", bytes = 8000)
        val next = RecordingScheduler.continuation(job, t0.plusSeconds(60), 2)!!
        assertEquals(JobStatus.SCHEDULED, next.status)
        assertEquals(job.recordEnd, next.recordEnd)
        assertNull(next.filePath)
        assertTrue(job.id != next.id)
        assertTrue(RecordingFileNamer.relativePath(job, "ts") != RecordingFileNamer.relativePath(next, "ts"))
        assertNull(RecordingScheduler.continuation(job.copy(cancelledByUser = true), t0, 2))
        assertNull(RecordingScheduler.continuation(job, job.recordEnd, 2))
    }

    @Test fun paddingAndOnceRule() {
        val p = prog("Film", 60, 120)
        val rule = RecordingRule.once(p, ch, "bbc1.uk")
        val jobs = RecordingScheduler.expand(listOf(rule), emptyList(), t0, RecordingPadding(120.0, 300.0), { emptyList() })
        assertEquals(1, jobs.size)
        assertEquals(p.start.minusSeconds(120), jobs[0].recordStart)
        assertEquals(p.end.plusSeconds(300), jobs[0].recordEnd)
        // expanding again creates nothing (rule already has a job)
        assertTrue(RecordingScheduler.expand(listOf(rule), jobs, t0, RecordingPadding(), { emptyList() }).isEmpty())
    }

    @Test fun seriesRuleNewOnlyAndDedupe() {
        val guide = listOf(prog("News", 0, 30, 1, 1), prog("News", 60, 30, 1, 2), prog("News", 120, 30, 1, 1), prog("News", 180, 30, repeat = true), prog("Other", 240, 30))
        val rule = RecordingRule.series(guide[0], ch, "bbc1.uk", newOnly = true)
        val jobs = RecordingScheduler.expand(listOf(rule), emptyList(), t0.minusSeconds(1), RecordingPadding(0.0, 0.0), { id -> if (id == "bbc1.uk") guide else emptyList() })
        assertEquals(listOf(0L, 60L), jobs.map { (it.programmeStart.epochSecond - t0.epochSecond) / 60 }) // S1E1 repeat and the rerun are skipped
    }

    @Test fun cancellingAnEpisodeSkipsOnlyThatAiringOnTheNextExpansion() {
        val first = prog("Show", 60, 30, 1, 1)
        val repeat = prog("Show", 180, 30, 1, 1)
        val other = prog("Show", 120, 30, 1, 2)
        val rule = RecordingRule.series(first, ch, "bbc1.uk", newOnly = false)
        val cancelled = RecordingJob.create(rule, ch.streamURL, null, first, RecordingPadding()).copy(status = JobStatus.CANCELLED)
        val jobs = RecordingScheduler.expand(listOf(rule), listOf(cancelled), t0, RecordingPadding(), programmes = { listOf(first, repeat, other) })
        assertEquals(setOf(other.start, repeat.start), jobs.map { it.programmeStart }.toSet())
    }

    @Test fun backToBackPaddingCanBeTrimmedAfterTheFirstShowStarts() {
        val a = prog("Show", 0, 30, 1, 1)
        val b = prog("Show", 30, 30, 1, 2)
        val rule = RecordingRule.series(a, ch, "bbc1.uk")
        val first = RecordingJob.create(rule, ch.streamURL, null, a, RecordingPadding(120.0, 300.0)).copy(status = JobStatus.RECORDING)
        val second = RecordingJob.create(rule, ch.streamURL, null, b, RecordingPadding(120.0, 300.0))
        val jobs = RecordingScheduler.trimBackToBack(listOf(first, second))
        assertEquals(b.start, jobs[0].recordEnd)
        assertEquals(b.start, jobs[1].recordStart)
        assertTrue(RecordingScheduler.conflicts(jobs, 1).isEmpty())
    }

    @Test fun alarmsRemainArmedForSeriesMaintenanceAndUploadsWithoutAnyUpcomingShows() {
        val guide = t0.plusSeconds(3600)
        val upload = t0.plusSeconds(120)
        assertEquals(upload, RecordingScheduler.nextServiceWakeup(emptyList(), t0, guide, upload))
        assertEquals(guide, RecordingScheduler.nextServiceWakeup(emptyList(), t0, guide, null))
        assertEquals(t0.plusSeconds(1), RecordingScheduler.nextServiceWakeup(emptyList(), t0, null, t0.minusSeconds(1)))
        val p = prog("Film", 20, 30)
        val future = RecordingJob.create(RecordingRule.once(p, ch, null), ch.streamURL, null, p, RecordingPadding(0.0, 0.0))
        assertEquals(p.start.minusSeconds(60), RecordingScheduler.nextServiceWakeup(listOf(future), t0, guide, null))
    }

    @Test fun conflictsAgainstMaxStreams() {
        fun job(id: String, a: Long, b: Long) = RecordingJob(id = id, ruleID = "r$id", channelKey = "c$id", channelName = "C", streamURL = "u", title = id,
            programmeStart = t0.plusSeconds(a * 60), programmeEnd = t0.plusSeconds(b * 60), recordStart = t0.plusSeconds(a * 60), recordEnd = t0.plusSeconds(b * 60), dedupeKey = id)
        val jobs = listOf(job("a", 0, 60), job("b", 30, 90), job("c", 45, 50))
        assertTrue(RecordingScheduler.conflicts(jobs, 3).isEmpty())
        val c = RecordingScheduler.conflicts(jobs, 2)
        assertEquals(1, c.size); assertEquals(setOf("a", "b", "c"), c[0].jobIDs.toSet())
        val flagged = RecordingScheduler.flagConflicts(jobs, 2)
        assertTrue(flagged.all { it.isConflict })
        assertEquals(listOf("a", "b"), RecordingScheduler.conflictsIfAdded(job("d", 40, 41), jobs.take(2), 2).map { it.id })
    }

    @Test fun backToBackOnSameChannelIsTrimmed() {
        val r = RecordingRule.series(prog("A", 0, 30), ch, "bbc1.uk", newOnly = false)
        val jobs = RecordingScheduler.expand(listOf(r), emptyList(), t0.minusSeconds(1), RecordingPadding(120.0, 300.0), { listOf(prog("A", 0, 30, 1, 1), prog("A", 30, 30, 1, 2)) })
        val trimmed = RecordingScheduler.trimBackToBack(jobs)
        assertFalse(trimmed[0].recordEnd.isAfter(trimmed[1].recordStart))
        assertTrue(RecordingScheduler.conflicts(trimmed, 1).isEmpty())
    }

    @Test fun actionsStartStopSkipAndWakeup() {
        val p = prog("Now", -5, 30)
        val job = RecordingJob.create(RecordingRule.once(p, ch, null), "u", null, p, RecordingPadding(0.0, 0.0))
        val a = RecordingScheduler.actions(listOf(job), emptyList(), t0, 2)
        assertEquals(listOf(job.id), a.start)
        val missed = job.copy(id = "m", recordEnd = t0.minusSeconds(1))
        assertEquals(listOf("m"), RecordingScheduler.actions(listOf(missed), emptyList(), t0, 2).skip)
        val later = job.copy(id = "l", recordStart = t0.plusSeconds(3600))
        assertEquals(t0.plusSeconds(3600), RecordingScheduler.nextWakeup(listOf(job, later), t0))
    }

    @Test fun fileNames() {
        val p = prog("Doctor Who: Special?", 0, 60, 3, 12).copy(subtitle = "Storm/Watch")
        val j = RecordingJob.create(RecordingRule.once(p, ch, null), "u", null, p, RecordingPadding())
        assertEquals("Doctor Who Special/Doctor Who Special - S03E12 - Storm Watch.ts", RecordingFileNamer.relativePath(j, "ts"))
        val q = prog("News", 0, 30)
        val k = RecordingJob.create(RecordingRule.once(q, ch, null), "u", null, q, RecordingPadding())
        assertEquals("News/News - 2026-10-10 2000.ts", RecordingFileNamer.relativePath(k, "ts", ZoneOffset.UTC))
    }

    // ---- iPhone pairing API (wire compatible with RecorderAPI.swift) -------------------------------------------------

    private class FakeBackend : RecorderBackend {
        val rules = mutableListOf<RecordingRule>()
        override fun status() = RecorderApi.Status("Shield", RecorderApi.VERSION, 0, rules.size, 10, null, RecorderSettings(), null, RecorderApi.Destination.LOCAL_FOLDER)
        override fun overview() = RecorderApi.Overview(emptyList(), listOf(RecordedItem("1", "T", channelName = "C", recordedAt = Instant.parse("2026-10-10T20:00:00Z"), duration = 60.0, bytes = 5, status = JobStatus.COMPLETED)),
            rules, emptyList(), RecorderSettings())
        override fun addRule(rule: RecordingRule, dryRun: Boolean): RecorderApi.ScheduleResponse { if (!dryRun) rules += rule; return RecorderApi.ScheduleResponse(rule, emptyList(), emptyList()) }
        override fun removeRule(id: String) = rules.removeIf { it.id == id }
        override fun cancelJob(id: String) = false
        override fun deleteRecorded(id: String, deleteFile: Boolean) = id == "1"
        override fun updateSettings(settings: RecorderSettings) {}
        override fun syncPlaylists(playlists: List<ResolvedPlaylist>) {}
    }

    @Test fun pairingScheduleAndAuth() {
        val pm = PairingManager(null)
        val backend = FakeBackend()
        val api = RecorderApiRouter(pm, backend) { "Shield" }
        assertEquals(401, api.handle("GET", "/api/v1/status", emptyMap(), null, "").status)
        assertEquals(403, api.handle("POST", "/api/v1/pair", emptyMap(), null, """{"code":"000000x","deviceName":"iPhone"}""").status)
        val ok = api.handle("POST", "/api/v1/pair", emptyMap(), null, """{"code":"${pm.currentCode}","deviceName":"Aaron's iPhone"}""")
        assertEquals(200, ok.status)
        val token = AppJson.parseToJsonElement(ok.body!!).jsonObject["token"]!!.jsonPrimitive.content
        val auth = "Bearer $token"
        val status = api.handle("GET", "/api/v1/status", emptyMap(), auth, "")
        assertEquals(200, status.status)
        val sj = AppJson.parseToJsonElement(status.body!!).jsonObject
        assertEquals("macFolder", sj["destination"]!!.jsonPrimitive.content) // a value the iPhone app can decode
        assertEquals(1, sj["apiVersion"]!!.jsonPrimitive.content.toInt())
        // An iOS-encoded rule (Swift JSONEncoder .iso8601 dates, raw enum values)
        val iosRule = """{"id":"R1","kind":"series","channelKey":"p|bbc1","channelName":"BBC One","epgID":"bbc1.uk","streamURL":"http://x/1.ts",
            "title":"News","newOnly":true,"createdAt":"2026-10-10T19:00:00Z","programme":{"channelID":"bbc1.uk","start":"2026-10-10T20:00:00Z","stop":"2026-10-10T20:30:00Z","title":"News","categories":[],"isNew":false,"previouslyShown":false}}"""
        val sched = api.handle("POST", "/api/v1/rules", mapOf("dryRun" to "0"), auth, iosRule)
        assertEquals(201, sched.status)
        assertEquals(RecordingRule.Kind.SERIES, backend.rules.single().kind)
        assertEquals(Instant.parse("2026-10-10T20:00:00Z"), backend.rules.single().programme!!.start)
        assertTrue(sched.body!!.contains("\"createdAt\":\"2026-10-10T19:00:00Z\"")) // no fractional seconds for Swift
        assertEquals(204, api.handle("DELETE", "/api/v1/rules/R1", emptyMap(), auth, "").status)
        assertEquals(204, api.handle("DELETE", "/api/v1/recorded/1", mapOf("deleteFile" to "1"), auth, "").status)
        val ov = api.handle("GET", "/api/v1/overview", emptyMap(), auth, "")
        assertTrue(ov.body!!.contains("\"status\":\"completed\""))
        assertEquals(404, api.handle("GET", "/api/v1/nope", emptyMap(), auth, "").status)
    }

    @Test fun pairingLocksOutAfterWrongCodes() {
        val pm = PairingManager(null)
        val api = RecorderApiRouter(pm, FakeBackend()) { "Shield" }
        val codes = (1..12).map { api.handle("POST", "/api/v1/pair", emptyMap(), null, """{"code":"99999$it","deviceName":"x"}""").status }
        assertTrue(429 in codes)
    }

    // ---- Stream capture ---------------------------------------------------------------------------------------------

    @Test fun hlsMasterAndMediaParsing() {
        val master = HlsPlaylist.parse("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=3000000\nhigh/index.m3u8\n", "http://h/live/master.m3u8")
        assertTrue(master.isMaster); assertEquals("http://h/live/high/index.m3u8", master.bestVariant!!.url)
        val media = HlsPlaylist.parse("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:40\n#EXTINF:6.0,\nseg40.ts\n#EXTINF:6.0,\nseg41.ts\n#EXT-X-ENDLIST\n", "http://h/live/high/index.m3u8")
        assertEquals(listOf(40, 41), media.segments.map { it.sequence }); assertTrue(media.endList)
        assertEquals("http://h/live/high/seg41.ts", media.segments[1].url)
    }

    @Test fun recordsFinishedHlsAndRawTs() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/master.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000\nmedia.m3u8\n")
                "/media.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:1\n#EXTINF:1,\na.ts\n#EXTINF:1,\nb.ts\n#EXT-X-ENDLIST\n")
                "/a.ts" -> MockResponse().setBody(Buffer().write(ByteArray(188) { 0x47 }))
                "/b.ts" -> MockResponse().setBody(Buffer().write(ByteArray(376) { 0x47 }))
                "/raw.ts" -> MockResponse().setBody(Buffer().write(ByteArray(188 * 10) { 0x47 }))
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val out = ByteArrayOutputStream()
            val o = StreamRecorder(server.url("/master.m3u8").toString(), null, Instant.now().plusSeconds(20)) { out }.run()
            assertNull(o.error); assertEquals(StreamRecorder.Format.TS, o.format); assertEquals(564L, o.bytes); assertEquals(564, out.size())
            val out2 = ByteArrayOutputStream()
            val o2 = StreamRecorder(server.url("/raw.ts").toString(), null, Instant.now().plusSeconds(3)) { out2 }.run()
            assertTrue(o2.bytes >= 1880); assertNotNull(o2.format)
            val bad = StreamRecorder(server.url("/missing.ts").toString(), null, Instant.now().plusSeconds(2)) { ByteArrayOutputStream() }.run()
            assertEquals(0L, bad.bytes); assertNotNull(bad.error)
        } finally { server.shutdown() }
    }

    @Test fun successfulBytesDoNotHideAWriteOrFlushFailure() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/media.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXTINF:1,\na.ts\n#EXTINF:1,\nb.ts\n#EXT-X-ENDLIST\n")
                "/a.ts", "/b.ts" -> MockResponse().setBody(Buffer().write(ByteArray(188) { 0x47 }))
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val destination = object : OutputStream() {
                var writes = 0
                override fun write(b: Int) = Unit
                override fun write(b: ByteArray, off: Int, len: Int) { if (++writes > 1) throw IOException("Disk full") }
            }
            val writeFailure = StreamRecorder(server.url("/media.m3u8").toString(), null, Instant.now().plusSeconds(15)) { destination }.run()
            assertEquals(188L, writeFailure.bytes)
            assertTrue(writeFailure.error.orEmpty().contains("Disk full"))

            val flushFailure = StreamRecorder(server.url("/media.m3u8").toString(), null, Instant.now().plusSeconds(15)) {
                object : ByteArrayOutputStream() { override fun flush() { throw IOException("Can't commit") } }
            }.run()
            assertEquals(376L, flushFailure.bytes)
            assertTrue(flushFailure.error.orEmpty().contains("Can't commit"))
        } finally { server.shutdown() }
    }

    @Test fun permanentlyMissingHlsSegmentReportsARecordingGap() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/media.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXTINF:1,\na.ts\n#EXTINF:1,\nb.ts\n#EXTINF:1,\nc.ts\n#EXT-X-ENDLIST\n")
                "/a.ts", "/c.ts" -> MockResponse().setBody(Buffer().write(ByteArray(188) { 0x47 }))
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val result = StreamRecorder(server.url("/media.m3u8").toString(), null, Instant.now().plusSeconds(15)) { ByteArrayOutputStream() }.run()
            assertEquals(376L, result.bytes)
            assertTrue(result.error.orEmpty().contains("Missing 1 HLS segment"))
        } finally { server.shutdown() }
    }
}
