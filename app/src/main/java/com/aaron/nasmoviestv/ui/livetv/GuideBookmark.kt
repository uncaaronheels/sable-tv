package com.aaron.nasmoviestv.ui.livetv

import android.content.Context
import java.time.Instant

internal data class GuideBookmark(
    val channel: String, val category: String, val timeline: Long?, val programme: Long?, val rowOffset: Int, val timeOffset: Int,
) {
    fun validTimeline(live: Instant, end: Instant): Long? =
        timeline?.takeIf { it >= live.epochSecond && it < end.epochSecond }

    fun validProgramme(start: Instant, end: Instant): Instant? =
        programme?.takeIf { it >= start.epochSecond && it < end.epochSecond }?.let(Instant::ofEpochSecond)
}

internal class GuideBookmarkStore(context: Context) {
    private val prefs = context.getSharedPreferences("sable_guide_bookmark", Context.MODE_PRIVATE)
    fun read(): GuideBookmark? {
        val key = prefs.getString("channel", null)?.takeIf { it.isNotBlank() } ?: return null
        return GuideBookmark(key, prefs.getString("category", null).orEmpty(),
            prefs.readTime("timeline"), prefs.readTime("programme"),
            prefs.getInt("row", 0).coerceIn(0, 32), prefs.getInt("time", 0).coerceAtLeast(0))
    }
    fun write(bookmark: GuideBookmark) {
        prefs.edit().putString("channel", bookmark.channel).putString("category", bookmark.category)
            .putLong("timeline", bookmark.timeline ?: Long.MIN_VALUE)
            .putLong("programme", bookmark.programme ?: Long.MIN_VALUE)
            .putInt("row", bookmark.rowOffset).putInt("time", bookmark.timeOffset).apply()
    }

    private fun android.content.SharedPreferences.readTime(key: String) =
        getLong(key, Long.MIN_VALUE).takeUnless { it == Long.MIN_VALUE }
}
