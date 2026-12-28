package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.ui.player.DownloadMenuKeys
import com.aaron.nasmoviestv.ui.player.DownloadMenuKeys.Outcome.*
import com.aaron.nasmoviestv.ui.NasDownload
import com.aaron.nasmoviestv.ui.PlayRequest
import org.junit.Assert.*
import org.junit.Test

class DownloadMenuKeysTest {
    @Test fun longPressOpensDownloadFirstOnceWithoutAnotherActionOnRelease() {
        val keys = DownloadMenuKeys()
        assertEquals(WAIT, keys.down(0, false, 0))
        assertEquals(WAIT, keys.down(1, false, 250))
        assertEquals(DOWNLOAD_FIRST, keys.down(2, true, 500))
        assertEquals(WAIT, keys.down(3, true, 700))
        assertEquals(WAIT, keys.up(false, 800))
    }

    @Test fun normalPressAndRemoteWithoutRepeatBothWork() {
        val keys = DownloadMenuKeys()
        assertEquals(WAIT, keys.up(false, 150))
        keys.down(0, false, 0)
        assertEquals(PLAYER_MENU, keys.up(false, 120))
        keys.down(0, false, 0)
        assertEquals(DOWNLOAD_FIRST, keys.up(false, 650))
        keys.down(0, false, 0)
        assertEquals(WAIT, keys.up(true, 650))
    }

    @Test fun ordinaryStreamsDoNotBecomeDownloadableByDefault() {
        val iptv = PlayRequest.Url("https://example.test/play", "IPTV")
        assertNull(iptv.nasDownload)
        val file = NasDownload("https://example.test/resolved-torrent-file", "Movie.mp4", direct = false)
        assertEquals(file, iptv.copy(nasDownload = file).nasDownload)
    }
}
