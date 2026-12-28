package com.aaron.nasmoviestv.ui.player

import com.aaron.nasmoviestv.core.stremio.AddonStream
import com.aaron.nasmoviestv.core.stremio.SourceRow
import com.aaron.nasmoviestv.core.stremio.StreamInfo
import com.aaron.nasmoviestv.ui.catalog.StreamPlay
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamSwitchTest {
    @Test fun choicesShowOnlyAvailableQualitiesWithAllFirst() {
        assertEquals(listOf(null, 4320, 2160, 1080), streamQualityChoices(listOf(
            row("a", 1080), row("b", 0), row("c", 2160), row("d", 4320)
        )))
        assertEquals(listOf(null), streamQualityChoices(emptyList()))
    }

    @Test fun automaticQualityCapDoesNotLimitManualAlternatives() {
        val rows = listOf(row("a", 2160), row("b", 1080), row("c", 720))
        assertEquals(listOf(1080, 720), StreamPlay.rankChoices(rows, best = false, hdOnly = true, requiredRank = null) { 0 }
            .map { it.info.resolutionRank })
        assertEquals(listOf(null, 2160, 1080, 720), streamQualityChoices(rows))
    }

    @Test fun switchingUsesCurrentPositionIncludingZeroOrSavedFallbackWhenUnknown() {
        assertEquals(65.375, bestSwitchPosition(65_375, 31.0), .001)
        assertEquals(0.0, bestSwitchPosition(0, 31.0), .001)
        assertEquals(31.0, bestSwitchPosition(-1, 31.0), .001)
    }

    private fun row(hashChar: String, rank: Int) = StreamPlay.Choice.Torrent(SourceRow("Test",
        AddonStream(null, null, null, null, hashChar.repeat(40), 1, null, null, null),
        StreamInfo(resolutionRank = rank)))
}
