package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.livetv.M3UParser
import com.aaron.nasmoviestv.core.recording.PairingManager
import com.aaron.nasmoviestv.core.recording.trustedNetworkAddress
import com.aaron.nasmoviestv.core.stremio.StreamInfoParser
import com.aaron.nasmoviestv.data.applyEnglishAudioDefault
import com.aaron.nasmoviestv.data.db.ResumeEntity
import com.aaron.nasmoviestv.repo.restoreContinueRef
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class SableStabilityTest {
    @Test fun audioDefaultsToEnglishWithoutOverwritingExplicitChoices() {
        val old = com.aaron.nasmoviestv.core.AppJson.decodeFromString(com.aaron.nasmoviestv.data.AppSettings.serializer(), "{}")
        assertEquals("English", old.applyEnglishAudioDefault().preferredAudioLang)
        assertEquals("French", old.copy(preferredAudioLang = "French").applyEnglishAudioDefault().preferredAudioLang)
        val explicitOriginal = old.applyEnglishAudioDefault().copy(preferredAudioLang = null)
        val saved = com.aaron.nasmoviestv.core.AppJson.encodeToString(com.aaron.nasmoviestv.data.AppSettings.serializer(), explicitOriginal)
        val reloaded = com.aaron.nasmoviestv.core.AppJson.decodeFromString(com.aaron.nasmoviestv.data.AppSettings.serializer(), saved)
        assertNull(reloaded.applyEnglishAudioDefault().preferredAudioLang)
    }

    @Test fun invalidPlaylistCannotBeMistakenForAChannel() {
        assertTrue(M3UParser.parse("#EXTM3U\n#EXTINF:-1,News\n<html>Access denied</html>", "p").channels.isEmpty())
        assertTrue(M3UParser.parse("#EXTM3U", "p").channels.isEmpty())
    }

    @Test fun oldStreamBookmarkCanBeRediscovered() {
        val resume = ResumeEntity("title:tt1234567:2:4", "Example · S2E4", 50.0, 200.0, 100)
        val recovered = restoreContinueRef(resume)!!
        assertEquals("tt1234567", recovered.ref.id)
        assertEquals("Example", recovered.ref.name)
        assertEquals(2, recovered.season)
        assertEquals(4, recovered.episode)
    }

    @Test fun fileResolutionOverridesPackLabelAndRecognizesDimensions() {
        assertEquals(1080, StreamInfoParser.parse("4K pack", "4K", "Episode.1920x1080.mkv").resolutionRank)
        assertEquals(4320, StreamInfoParser.parse("8K", null).resolutionRank)
        assertEquals(2160, StreamInfoParser.parse(null, "3840x1600").resolutionRank)
    }

    @Test fun legacyPairedTokenStillWorksAfterHashedMigration() {
        val dir = Files.createTempDirectory("sable-pairing-test").toFile()
        try {
            val file = dir.resolve("devices.json")
            val token = "a".repeat(64)
            file.writeText("""[{"name":"Phone","token":"$token","pairedAt":"2026-10-10T19:00:00Z"}]""")
            assertNotNull(PairingManager(file).authorize("Bearer $token"))
            assertFalse(file.readText().contains(token))
            assertNotNull(PairingManager(file).authorize("Bearer $token"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun recorderAcceptsLocalAndVpnAddresses() {
        assertTrue(trustedNetworkAddress("192.168.1.2"))
        assertTrue(trustedNetworkAddress("100.64.10.2"))
        assertTrue(trustedNetworkAddress("fd00::1"))
        assertFalse(trustedNetworkAddress("8.8.8.8"))
    }
}
