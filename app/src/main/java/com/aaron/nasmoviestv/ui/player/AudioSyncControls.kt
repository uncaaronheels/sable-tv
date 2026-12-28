package com.aaron.nasmoviestv.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.ui.components.AppDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.theme.LocalAppColors

/** A saved offset can address TV/soundbar latency affecting every source. */
@Composable
internal fun AudioSyncDialog(offsetMs: Int, onUpdate: ((Int) -> Int) -> Unit, onDismiss: () -> Unit, inPlayer: Boolean = false) {
    val c = LocalAppColors.current
    val step = PlayerOptions.AUDIO_SYNC_STEP_MS
    val focus = remember { List(4) { FocusRequester() } }
    val labels = listOf("Move audio earlier (−$step ms)", "Move audio later (+$step ms)", "Use automatic sync", "Done")
    AppDialog(onDismiss, "Audio Sync", width = 500.dp, inPlayer = inPlayer) {
        Text("Current offset: ${PlayerOptions.audioSyncLabel(offsetMs)}", style = MaterialTheme.typography.titleMedium)
        Text("Playback automatically corrects timing. If your TV needs extra delay, move audio later when sound is ahead of the picture. Changes are saved.",
            style = MaterialTheme.typography.bodySmall, color = c.muted)
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            labels.forEachIndexed { i, label ->
                val mod = Modifier.fillMaxWidth().focusRequester(focus[i]).focusProperties {
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                    up = focus.getOrNull(i - 1) ?: FocusRequester.Cancel
                    down = focus.getOrNull(i + 1) ?: FocusRequester.Cancel
                }
                PillButton(label, {
                    when (i) {
                        0 -> onUpdate { PlayerOptions.audioSyncStep(it, -1) }
                        1 -> onUpdate { PlayerOptions.audioSyncStep(it, +1) }
                        2 -> onUpdate { 0 }
                        else -> onDismiss()
                    }
                }, mod, primary = false)
            }
        }
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { focus.first().requestFocus() }
    }
}
