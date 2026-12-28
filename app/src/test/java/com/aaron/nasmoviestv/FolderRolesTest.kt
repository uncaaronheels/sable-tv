package com.aaron.nasmoviestv

import com.aaron.nasmoviestv.core.FolderRole
import com.aaron.nasmoviestv.core.LibraryFolder
import com.aaron.nasmoviestv.core.LibraryFolders
import com.aaron.nasmoviestv.core.LibraryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FolderRolesTest {
    @Test fun suggestsRolesForWdPublicShare() {
        val s = LibraryFolders.suggest(listOf("Shared Movies", "Shared Television Series", "Recordings", "Shared Music", "Shared Pictures", "Camera Roll", "Stuff", ".wdmc", "TiviMate"))
            .associate { it.path to it.role }
        assertEquals(FolderRole.MOVIES, s["/Shared Movies"])
        assertEquals(FolderRole.TV, s["/Shared Television Series"])
        assertEquals(FolderRole.RECORDINGS, s["/Recordings"])
        assertEquals(FolderRole.RECORDINGS, s["/TiviMate"])
        assertEquals(FolderRole.IGNORE, s["/Shared Music"])
        assertEquals(FolderRole.IGNORE, s["/Shared Pictures"])
        assertEquals(FolderRole.IGNORE, s["/Camera Roll"])
        assertEquals(FolderRole.AUTO, s["/Stuff"])
        assertNull(s["/.wdmc"])
    }

    @Test fun longestPrefixWinsAndMixedDetectsEpisodes() {
        val folders = listOf(LibraryFolder("/Media", FolderRole.AUTO), LibraryFolder("/Media/Kids/Junk", FolderRole.IGNORE), LibraryFolder("/Media/Kids", FolderRole.MOVIES))
        assertEquals(listOf("/Media"), LibraryFolders.scanRoots(folders).map { it.path })
        fun r(p: String) = LibraryFolders.resolve(folders, LibraryItem("nas", p))
        assertEquals(FolderRole.TV, r("/Media/Lost/Lost.S01E01.mkv")!!.role)
        assertEquals(FolderRole.TV, r("/Media/Lost/Season 2/episode one.mkv")!!.role)
        assertEquals(FolderRole.MOVIES, r("/Media/Heat (1995)/Heat.1995.mkv")!!.role)
        assertEquals("/Media/Kids", r("/Media/Kids/Up.2009.mkv")!!.rootFolder)
        assertEquals(FolderRole.MOVIES, r("/Media/Kids/Bluey.S01E01.mkv")!!.role)
        assertNull(r("/Media/Kids/Junk/x.mkv"))
    }
}
