package com.aaron.nasmoviestv.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester

/** The preferred focus target when OK enters a section from the main menu. */
val LocalTabEntry = staticCompositionLocalOf<FocusRequester?> { null }

fun Modifier.tabEntry(): Modifier = composed {
    val entry = LocalTabEntry.current
    if (entry == null) this else focusRequester(entry)
}

/** Former rail shortcut: the parent section now owns its boundary and only Back opens the menu. */
fun Modifier.leaveToRail(): Modifier = this
