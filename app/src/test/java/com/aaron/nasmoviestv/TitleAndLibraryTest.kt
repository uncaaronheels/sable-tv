package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.FolderRole
import com.aaron.nasmoviestv.core.Library
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.RecordingNames
import com.aaron.nasmoviestv.core.SmbSource
import com.aaron.nasmoviestv.core.TitleCleaner
import com.aaron.nasmoviestv.core.VideoFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Same cases as the iOS TitleCleanerTests / LibraryClassificationTests. */
class TitleAndLibraryTest {
    private fun check(file: String, title: String, year: Int?, episode: String? = null) {
        val r = TitleCleaner.clean(file)
        assertEquals("title for $file", title, r.title)
        assertEquals("year for $file", year, r.year)
        assertEquals("episode for $file", episode, r.episode)
    }

    @Test fun sceneNames() {
        check("The.Matrix.1999.1080p.BluRay.x264-YIFY.mkv", "The Matrix", 1999)
        check("Inception.2010.720p.WEB-DL.DD5.1.H264.mp4", "Inception", 2010)
        check("Parasite.2019.KOREAN.2160p.UHD.BluRay.REMUX.HDR.HEVC.Atmos.mkv", "Parasite", 2019)
        check("Movie.WEB.x264.mkv", "Movie", null)
    }

    @Test fun bracketsAndUnderscores() {
        check("Inception (2010) [1080p].mp4", "Inception", 2010)
        check("[Group] Akira (1988) BDRip.mkv", "Akira", 1988)
        check("Alien (1979) {imdb-tt0078748}.mkv", "Alien", 1979)
        check("blade_runner_2049_2017_2160p_hdr.mkv", "Blade Runner 2049", 2017)
        check("star wars episode iv a new hope.mkv", "Star Wars Episode IV A New Hope", null)
    }

    @Test fun numericTitles() {
        check("2001.A.Space.Odyssey.1968.mkv", "2001 A Space Odyssey", 1968)
        check("1917.2019.1080p.mkv", "1917", 2019)
        check("1917.mkv", "1917", null)
    }

    @Test fun plainAndEditions() {
        check("Movie Name.avi", "Movie Name", null)
        check("Up.mkv", "Up", null)
        check("Mr. & Mrs. Smith (2005).mkv", "Mr. & Mrs. Smith", 2005)
        check("Charlotte's Web.mp4", "Charlotte's Web", null)
        check("Spider-Man (2002).m4v", "Spider-Man", 2002)
        check("Alien.1979.Directors.Cut.mkv", "Alien", 1979)
        check("Aliens 1986 Extended 1080p.mkv", "Aliens", 1986)
    }

    @Test fun episodes() {
        check("Breaking.Bad.S01E02.720p.mkv", "Breaking Bad", null, "S01E02")
        check("the_office_2x05.avi", "The Office", null, "S02E05")
        assertEquals("Breaking Bad · S01E02", TitleCleaner.clean("Breaking.Bad.S01E02.720p.mkv").displayTitle)
        assertEquals("1080p", TitleCleaner.clean("1080p.mkv").title)
    }

    @Test fun genericFileNamesUseFolder() {
        val a = Library.bestTitle("/Movies/Alien (1979)/movie.mkv")
        assertEquals("Alien", a.title); assertEquals(1979, a.year)
        assertEquals("Heat", Library.bestTitle("/Movies/Heat (1995)/title_t00.mkv").title)
        val j = Library.bestTitle("/Movies/Jaws (1975)/Jaws.mkv")
        assertEquals("Jaws", j.title); assertEquals(1975, j.year)
    }

    @Test fun videoFilesAndIgnoredFolders() {
        assertTrue(VideoFiles.isVideo("a.MKV")); assertTrue(VideoFiles.isVideo("rec.ts"))
        assertFalse(VideoFiles.isVideo("._a.mkv")); assertFalse(VideoFiles.isVideo("a.srt"))
        assertTrue(VideoFiles.shouldSkipFolder("\$RECYCLE.BIN")); assertTrue(VideoFiles.shouldSkipFolder(".wdmc")); assertTrue(VideoFiles.shouldSkipFolder("In Progress"))
    }

    @Test fun tiviMateRecordingNames() {
        val a = RecordingNames.parse("Evening News_2026_10_10_18_00_00.ts")
        assertEquals("Evening News", a.title); assertEquals(LocalDateTime.of(2026, 10, 10, 18, 0, 0), a.recordedAt)
        val b = RecordingNames.parse("Evening News - 2026-10-10 - 18-00.ts")
        assertEquals("Evening News", b.title); assertEquals(LocalDateTime.of(2026, 10, 10, 18, 0), b.recordedAt)
        val c = RecordingNames.parse("Evening News (Channel 4) 20261010_1800.ts")
        assertEquals("Evening News", c.title); assertEquals(LocalDateTime.of(2026, 10, 10, 18, 0), c.recordedAt)
        val d = RecordingNames.parse("Doctor Who - S03E12 - Storm Watch.ts")
        assertEquals("Doctor Who", d.title); assertEquals("S03E12", d.episode); assertEquals("Storm Watch", d.subtitle)
        val e = RecordingNames.parse("the_late_show_2026-10-09_2335.ts")
        assertEquals("The late show".lowercase(), e.title.lowercase())
        // Library uses the recording parser for the Recordings role
        val item = LibraryItem("nas", "/Recordings/Evening News_2026_10_10_18_00_00.ts", role = FolderRole.RECORDINGS)
        assertEquals("Evening News", item.title)
    }

    @Test fun safDocumentNamesAreReadable() {
        val item = LibraryItem("shield-doc", "content://com.android.externalstorage.documents/tree/primary%3ARecordings/document/primary%3ARecordings%2FShow%2FShow%20-%20S01E02.ts", role = FolderRole.RECORDINGS)
        assertEquals("Show - S01E02.ts", item.fileName)
        assertEquals("Show", item.cleaned.title)
    }

    @Test fun tvShowsGroupBySeason() {
        val items = listOf(
            LibraryItem("n", "/Shared Television Series/Breaking Bad/Season 1/Breaking.Bad.S01E02.mkv", role = FolderRole.TV, rootFolder = "/Shared Television Series"),
            LibraryItem("n", "/Shared Television Series/Breaking Bad/Season 1/Breaking.Bad.S01E01.Pilot.mkv", role = FolderRole.TV, rootFolder = "/Shared Television Series"),
            LibraryItem("n", "/Shared Television Series/Breaking Bad/Season 2/Episode 3.mkv", role = FolderRole.TV, rootFolder = "/Shared Television Series"),
        )
        val shows = Library.groupShows(items)
        assertEquals(1, shows.size)
        assertEquals("Breaking Bad", shows[0].name)
        assertEquals(listOf(1, 2), shows[0].seasons.keys.toList())
        assertEquals(listOf(1, 2), shows[0].seasons[1]!!.map { it.episode })
        assertEquals("Pilot", shows[0].seasons[1]!![0].title)
    }

    @Test fun smbAddresses() {
        assertEquals(Triple("192.168.1.20", "Public", "/Shared Movies"), SmbSource.parseAddress("smb://192.168.1.20/Public/Shared Movies"))
        assertEquals(Triple("mycloud", "Public", null), SmbSource.parseAddress("\\\\mycloud\\Public"))
        assertEquals(Triple("10.0.0.2", null, null), SmbSource.parseAddress("10.0.0.2/"))
        val s = SmbSource("id", "NAS", "192.168.1.20", "Public")
        assertEquals("smb://192.168.1.20/Public/Shared%20Movies/Am%C3%A9lie%20%282001%29.mkv", s.mediaUrl("/Shared Movies/Amélie (2001).mkv"))
        assertNull(SmbSource.parseAddress("").second)
    }
}
