package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.ui.components.ServerDvr
import com.aaron.nasmoviestv.ui.player.Commercial
import com.aaron.nasmoviestv.ui.player.commercialRanges
import org.junit.Assert.*
import org.junit.Test

class ServerHomeTest {
    @Test fun supportedMarkersOnly() {
        val rows = sequenceOf("2.5 7 0","8 9 1","9 11 3","7 6 0","NaN 77 0","bad","0 7200 0")
        assertEquals(listOf(Commercial(2500L,7000L),Commercial(9000L,11000L)), commercialRanges(rows))
    }
    @Test fun onlyServerPathsHaveDvr() {
        val root = "http://192.168.1.3:8791/sable-v1/" + "a".repeat(43)
        assertEquals("$root/record/fox", ServerDvr.endpoint("$root/live/fox.ts")?.toString())
        assertNull(ServerDvr.endpoint("https://example.org/live/fox.ts"))
    }
}
