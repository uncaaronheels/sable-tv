package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.ui.livetv.GuideBookmark
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuideBookmarkTest {
    @Test fun bookmarkRestoresOnlyInRangeTimeAndProgramme() {
        val live = Instant.ofEpochSecond(7200)
        val horizon = Instant.ofEpochSecond(18000)
        val mark = GuideBookmark("a", "All", 10800, 12600, 2, 90)
        assertEquals(10800L, mark.validTimeline(live, horizon))
        assertEquals(Instant.ofEpochSecond(12600), mark.validProgramme(Instant.ofEpochSecond(10800), horizon))
        assertNull(mark.validTimeline(Instant.ofEpochSecond(14400), horizon))
        assertNull(mark.validProgramme(Instant.ofEpochSecond(14400), horizon))
        assertNull(mark.copy(timeline = 18000).validTimeline(live, horizon))
    }
}
