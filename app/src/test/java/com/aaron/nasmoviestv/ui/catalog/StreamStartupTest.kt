package com.aaron.nasmoviestv.ui.catalog

import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.stremio.AddonStream
import com.aaron.nasmoviestv.core.stremio.SourceRow
import com.aaron.nasmoviestv.core.stremio.StreamInfo
import com.aaron.nasmoviestv.repo.OwnSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class StreamStartupTest {
    @Test fun autoModePrefersOwnCopiesAndEfficientHd() {
        val fourK = row("a", 2160, 25)
        val largeHd = row("b", 1080, 10)
        val smallHd = row("c", 1080, 3)
        val native = StreamPlay.Choice.Own(OwnSource.Nas(LibraryItem("nas", "/Movie.1080p.mp4")))
        assertEquals(listOf(native, smallHd, largeHd, fourK),
            StreamPlay.rankChoices(listOf(fourK, largeHd, smallHd, native), best = false, hdOnly = false, requiredRank = null) { 0 })
    }

    @Test fun bestQualityOnlyNeverPrefersLowerResolutionOrDowngradesDuringRecovery() {
        val fourK = row("a", 2160, 25)
        val otherFourK = row("d", 2160, 40)
        val hd = row("b", 1080, 10)
        val unknown = row("c", 0, 100)
        val native = StreamPlay.Choice.Own(OwnSource.Nas(LibraryItem("nas", "/Movie.1080p.mp4")))
        assertEquals(listOf(otherFourK, fourK), StreamPlay.rankChoices(listOf(hd, unknown, native, fourK, otherFourK),
            best = true, hdOnly = false, requiredRank = null) { if (it == hd.id) 1 else 0 })
        assertEquals(emptyList<StreamPlay.Choice>(), StreamPlay.rankChoices(listOf(hd, unknown),
            best = true, hdOnly = false, requiredRank = 2160) { 0 })
        assertEquals(listOf(unknown), StreamPlay.rankChoices(listOf(unknown), best = true, hdOnly = false, requiredRank = null) { 0 })
    }

    @Test fun timedOutOrFailedSourceDoesNotStopNextCandidate() = runTest {
        assertNull(attemptStream(400) { delay(500); "late" })
        assertNull(attemptStream<String>(400) { error("unavailable") })
        assertEquals("ready", attemptStream(400) { delay(100); "ready" })
    }

    @Test fun userCancellationIsNotAFailedCandidate() = runTest {
        val result = runCatching { attemptStream<String>(400) { throw CancellationException("back") } }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }

    private fun row(hash: String, rank: Int, size: Long) = StreamPlay.Choice.Torrent(SourceRow("Test",
        AddonStream(null, null, null, null, hash.repeat(40), 1, null, null, null),
        StreamInfo(resolutionRank = rank, sizeBytes = size)))
}
