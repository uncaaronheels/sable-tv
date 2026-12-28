package com.aaron.nasmoviestv

import android.view.KeyEvent
import com.aaron.nasmoviestv.repo.TitleRef
import com.aaron.nasmoviestv.ui.components.MenuConfirmKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteMenuTest {
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER

    @Test fun openingLongPressCannotActOnItsRepeatOrRelease() {
        val menu = MenuConfirmKeys()
        assertTrue(menu.consume(ok, KeyEvent.ACTION_DOWN, 1, false))
        assertTrue(menu.consume(ok, KeyEvent.ACTION_UP, 0, false))
        assertFalse(menu.consume(ok, KeyEvent.ACTION_DOWN, 0, false))
        assertFalse(menu.consume(ok, KeyEvent.ACTION_UP, 0, false))
    }

    @Test fun canceledPressCannotActivateAnOption() {
        val menu = MenuConfirmKeys()
        assertFalse(menu.consume(ok, KeyEvent.ACTION_DOWN, 0, false))
        assertTrue(menu.consume(ok, KeyEvent.ACTION_UP, 0, true))
        assertTrue(menu.consume(ok, KeyEvent.ACTION_UP, 0, false))
    }

    @Test fun localAndOnlineFavoriteIdentifiersStayDistinct() {
        val local = TitleRef.local("series", "tt100", "Local show")
        val online = TitleRef("series", "tt100", "Online show")
        assertEquals("tt100", local.localLibraryId)
        assertNull(online.localLibraryId)
        assertTrue(local.isSeries)
        assertTrue(local.key != online.key)
    }
}
