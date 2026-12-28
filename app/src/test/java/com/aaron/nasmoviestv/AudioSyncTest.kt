package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.AppJson
import com.aaron.nasmoviestv.data.AppSettings
import com.aaron.nasmoviestv.ui.player.PlayerOptions
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioSyncTest {
    @Test fun controlsUseSignedMillisecondsAndVlcReceivesMicroseconds() {
        val earlier = PlayerOptions.audioSyncStep(0, -1)
        assertEquals(-50, earlier)
        assertEquals(-50_000L, PlayerOptions.audioDelayMicros(earlier))
        assertEquals("50 ms earlier", PlayerOptions.audioSyncLabel(earlier))
        val later = PlayerOptions.audioSyncStep(0, 1)
        assertEquals(50_000L, PlayerOptions.audioDelayMicros(later))
        assertEquals("50 ms later", PlayerOptions.audioSyncLabel(later))
        assertEquals(0L, PlayerOptions.audioDelayMicros(0))
        assertEquals(-2_000, PlayerOptions.audioSyncStep(-2_000, -1))
        assertEquals(2_000, PlayerOptions.audioSyncStep(2_000, 1))
    }

    @Test fun preferenceRoundTripsAndOldSettingsDefaultToUnchangedAudio() {
        val older = AppJson.decodeFromString(AppSettings.serializer(), """{"networkCachingMs":5000}""")
        assertEquals(0, older.audioSyncMs)
        assertEquals(5000, older.networkCachingMs)
        val json = AppJson.encodeToString(AppSettings.serializer(), older.copy(audioSyncMs = -150))
        assertEquals(-150, AppJson.decodeFromString(AppSettings.serializer(), json).audioSyncMs)
    }
    @Test fun configurableLanguagePreferencesAndCaptionsOffAreExplicit() {
        assertEquals(null, PlayerOptions.audioLanguageOption(null))
        assertEquals(":audio-language=es", PlayerOptions.audioLanguageOption("Spanish"))
        assertEquals(":sub-language=none", PlayerOptions.subtitleLanguageOption(null))
        assertEquals(":sub-language=ja,none", PlayerOptions.subtitleLanguageOption("Japanese"))
    }

}
