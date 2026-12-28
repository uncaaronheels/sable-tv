package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.GuideTime
import com.aaron.nasmoviestv.ui.livetv.coveringGuideCellStart
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class GuideFocusTest {
    @Test fun aReplacedHalfHourGapKeepsItsLogicalTime() {
        val base = Instant.parse("2026-12-18T08:00:00Z")
        val half = base.plusSeconds(30 * 60L)
        val next = base.plusSeconds(60 * 60L)
        val realStart = base.plusSeconds(15 * 60L)
        val cells = listOf(GuideTime.Cell(null, base, realStart), GuideTime.Cell(null, realStart, next))
        assertEquals(realStart, coveringGuideCellStart(cells, half))
        assertEquals(base, coveringGuideCellStart(cells, base.minusSeconds(1800)))
        assertEquals(realStart, coveringGuideCellStart(cells, next))
        assertNull(coveringGuideCellStart(emptyList(), half))
    }
}
