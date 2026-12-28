package com.aaron.nasmoviestv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.Navigator

/** Remembers the focused item of a list/grid and gives focus back to it when the user returns from another screen. */
class FocusMemory(private val nav: Navigator, private val key: String) {
    private val reqs = HashMap<String, FocusRequester>()
    private fun req(id: String) = reqs.getOrPut(id) { FocusRequester() }
    val saved: String? get() = nav.focusMemory[key]
    val requester: FocusRequester get() = req(saved ?: "")
    val ownsLastFocus get() = nav.lastFocusKey == key
    fun item(id: String): Modifier =
        Modifier.onFocusChanged { if (it.isFocused) { nav.focusMemory[key] = id; nav.lastFocusKey = key } }.focusRequester(req(id))
}

/** [initial]: also take focus on first show (detail screens). Home tabs only restore after "back". */
@Composable
fun rememberFocusMemory(key: String, initial: FocusRequester? = null): FocusMemory {
    val nav = LocalNav.current
    val fm = remember(key) { FocusMemory(nav, key) }
    LaunchedEffect(key) {
        val restoring = nav.restoreFocus
        if (restoring) nav.restoreFocus = false
        if (restoring || initial != null) {
            // Retry on actual layout frames rather than always waiting a fixed wall-clock delay.
            val hasSaved = fm.saved != null
            repeat(3) { attempt ->
                withFrameNanos { }
                if (hasSaved && runCatching { fm.requester.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                if (!hasSaved || attempt == 2) {
                    if (initial != null && runCatching { initial.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                }
            }
        }
    }
    // Only respond to a player return that happened while this screen was mounted.
    val initialTick = remember(key) { nav.refocusTick }
    LaunchedEffect(nav.refocusTick) {
        if (nav.refocusTick == initialTick || !fm.ownsLastFocus) return@LaunchedEffect
        repeat(4) {
            withFrameNanos { }
            if (runCatching { fm.requester.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    return fm
}
