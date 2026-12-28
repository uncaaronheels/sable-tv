package com.aaron.nasmoviestv.repo

import com.aaron.nasmoviestv.core.livetv.VodMovie
import org.junit.Assert.assertEquals
import org.junit.Test

class VodTitleMatchTest {
    private fun movie(id: String, name: String, playlist: String = "p") =
        VodMovie(playlist, id, name, null, null, null, "mp4", null, null)

    @Test fun knownTitleIgnoresProviderTagsAndKeepsSeparateStreams() {
        val a = movie("one", "|EN| The Odyssey (2026) 4K")
        val b = movie("two", "Odyssey, The (2026)")
        val c = movie("three", "US: The Odyssey (1997)")
        val d = movie("four", "The Odyssey 2 (2026)")
        assertEquals(listOf(a, b), VodTitleMatch.movies(listOf(a, a, b, c, d), "The Odyssey", 2026, null))
    }

    @Test fun selectedProviderItemSurvivesMetadataMismatch() {
        val a = movie("one", "Alternate Provider Label")
        val b = movie("one", "The Odyssey (2026)", "other")
        assertEquals(listOf(a, b), VodTitleMatch.movies(listOf(b, a), "The Odyssey", 2026, "p" to "one"))
    }
}
