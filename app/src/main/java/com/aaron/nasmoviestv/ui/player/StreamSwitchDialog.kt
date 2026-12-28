package com.aaron.nasmoviestv.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.NASMoviesApp
import com.aaron.nasmoviestv.ui.PlayRequest
import com.aaron.nasmoviestv.ui.catalog.StreamPlay
import com.aaron.nasmoviestv.ui.catalog.catalogContext
import com.aaron.nasmoviestv.ui.components.AppDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun bestSwitchPosition(positionMs: Long, startAt: Double): Double =
    if (positionMs >= 0L) positionMs / 1000.0 else startAt.coerceAtLeast(0.0)

internal fun streamQualityChoices(rows: List<StreamPlay.Choice>): List<Int?> =
    listOf(null) + rows.map { it.info.resolutionRank }.filter { it > 0 }.distinct().sortedDescending()

internal fun qualityLabel(rank: Int?): String = when (rank) {
    null -> "All"
    2160 -> "4K"
    4320 -> "8K"
    else -> "${rank}p"
}

/** Resolves only the chosen replacement. The active player remains untouched until resolution succeeds. */
@Composable
internal fun StreamSwitchDialog(
    app: NASMoviesApp,
    request: PlayRequest,
    onDismiss: () -> Unit,
    onSwitch: (PlayRequest) -> Unit,
    inPlayer: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val latestSwitch by rememberUpdatedState(onSwitch)
    val first = remember { FocusRequester() }
    val firstSource = remember { FocusRequester() }
    var rows by remember { mutableStateOf<List<StreamPlay.Choice>>(emptyList()) }
    var quality by remember { mutableStateOf<Int?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(request, refresh) {
        loading = true
        loadFailed = false
        try {
            val result = withTimeoutOrNull(15_000L) { StreamPlay.alternateStreams(app, request, force = refresh > 0) }
            rows = result.orEmpty()
            loadFailed = result == null
            if (quality != null && rows.none { it.info.resolutionRank == quality }) quality = null
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { loadFailed = true }
        finally { loading = false }
    }
    val choices = remember(rows) { streamQualityChoices(rows) }
    val filtered = remember(rows, quality) { rows.filter { quality == null || it.info.resolutionRank == quality } }
    AppDialog(onDismiss, "Change Stream / Quality", dismissOnClickOutside = false, inPlayer = inPlayer) {
        request.catalogContext?.resolutionRank?.let { Text("Current quality: ${qualityLabel(it)}") }
        if (loading) Text("Finding alternate streams…")
        if (loadFailed) Text("Couldn’t load alternate streams. Back leaves the current stream alone.")
        if (!loading && !loadFailed && rows.isEmpty()) Text("No other streams are available for this title.")
        if (rows.isNotEmpty()) {
            PillButton("Quality: ${qualityLabel(quality)}", {
                if (!pending) { quality = choices[(choices.indexOf(quality) + 1) % choices.size]; failed = false }
            }, Modifier.focusRequester(first))
            if (pending) Text("Preparing the selected stream…")
            if (failed) Text("That stream couldn’t open. Choose another, or press Back to keep watching.")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = if (inPlayer) 220.dp else 290.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                itemsIndexed(filtered, key = { _, row -> row.id }) { index, row ->
                    val badges = (listOfNotNull(row.info.resolution, row.info.source) + row.info.hdr +
                        listOfNotNull(row.info.sizeText, row.info.codec)).joinToString(" · ")
                    val label = if (badges.isBlank()) row.label else "${row.label} · $badges"
                    PillButton(label, {
                        if (!pending) {
                            pending = true
                            failed = false
                            scope.launch {
                                try {
                                    val replacement = withTimeoutOrNull(15_000L) { StreamPlay.switchStream(app, request, row) }
                                    if (replacement != null) latestSwitch(replacement) else failed = true
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { failed = true }
                                finally { pending = false }
                            }
                        }
                    }, Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(firstSource) else Modifier))
                }
            }
        }
        if (!loading) PillButton("Refresh streams", { if (!pending) { refresh++; failed = false } },
            if (rows.isEmpty()) Modifier.focusRequester(first) else Modifier)
        PillButton("Back to playback", onDismiss, if (rows.isEmpty() && loading) Modifier.focusRequester(first) else Modifier)
        LaunchedEffect(rows.isNotEmpty(), loading) {
            withFrameNanos { }
            if (rows.isNotEmpty()) runCatching { firstSource.requestFocus() } else runCatching { first.requestFocus() }
        }
    }
}
