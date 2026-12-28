package com.aaron.nasmoviestv.ui.player

/** libVLC options for playback. Leave the input clock and audio drift correction enabled. */
object PlayerOptions {
    const val VOD_HTTP_MIN_CACHE_MS = 4_000

    private const val FAST_LIVE_CACHE_MS = 800

    /**
     * Only the first attempt at a live feed uses the shorter buffer. Respect explicitly chosen non-default
     * buffers and retain the configured value for the compatibility retry. This doesn't pre-open
     * another feed or affect the VOD and NAS paths.
     */
    fun liveTuneCacheMs(networkCachingMs: Int, fast: Boolean): Int =
        if (fast && networkCachingMs == 2_000) FAST_LIVE_CACHE_MS
        else networkCachingMs

    const val AUDIO_SYNC_STEP_MS = 50
    const val AUDIO_SYNC_LIMIT_MS = 2_000

    fun audioSyncStep(currentMs: Int, steps: Int): Int =
        (currentMs.toLong() + steps.toLong() * AUDIO_SYNC_STEP_MS)
            .coerceIn(-AUDIO_SYNC_LIMIT_MS.toLong(), AUDIO_SYNC_LIMIT_MS.toLong()).toInt()

    // VLC 3's decoder adds this delay to the audio timestamps, in microseconds.
    fun audioDelayMicros(offsetMs: Int): Long = audioSyncStep(offsetMs, 0) * 1_000L

    fun audioSyncLabel(offsetMs: Int): String = when {
        offsetMs < 0 -> "${-offsetMs.toLong()} ms earlier"
        offsetMs > 0 -> "$offsetMs ms later"
        else -> "Automatic (0 ms extra delay)"
    }

    private val languages = listOf(
        setOf("english", "en", "eng"), setOf("spanish", "es", "spa"),
        setOf("french", "fr", "fra", "fre"), setOf("german", "de", "deu", "ger"),
        setOf("italian", "it", "ita"), setOf("portuguese", "pt", "por"), setOf("japanese", "ja", "jpn"),
    )

    fun languageAliases(language: String): Set<String> {
        val code = language.trim().lowercase().substringBefore('-')
        return languages.firstOrNull { code in it } ?: setOf(code)
    }

    private fun languageCode(preferredLanguage: String?): String? = preferredLanguage?.takeIf { it.isNotBlank() }
        ?.let(::languageAliases)?.firstOrNull { it.length == 2 }

    fun audioLanguageOption(preferredLanguage: String?): String? = languageCode(preferredLanguage)?.let { ":audio-language=$it" }

    /** VLC's language list terminator prevents demuxer defaults from selecting a subtitle automatically. */
    fun subtitleLanguageOption(preferredLanguage: String?): String =
        ":sub-language=" + (languageCode(preferredLanguage)?.let { "$it,none" } ?: "none")

    fun vodHttpMediaOptions(networkCachingMs: Int): List<String> {
        val cache = maxOf(networkCachingMs, VOD_HTTP_MIN_CACHE_MS)
        return listOf(
            ":network-caching=$cache",
            ":clock-jitter=5000",
            ":clock-synchro=-1",
        )
    }
}
