package com.aaron.nasmoviestv.ui.recordings

import com.aaron.nasmoviestv.ui.tabEntry
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.FolderRole
import com.aaron.nasmoviestv.core.RecordingNames
import com.aaron.nasmoviestv.core.TimeFormat
import com.aaron.nasmoviestv.core.recording.JobStatus
import com.aaron.nasmoviestv.core.recording.RecordedItem
import com.aaron.nasmoviestv.core.recording.RecordingJob
import com.aaron.nasmoviestv.core.recording.RecordingRule
import com.aaron.nasmoviestv.storage.Destinations
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.components.EmptyState
import com.aaron.nasmoviestv.ui.components.MenuOption
import com.aaron.nasmoviestv.ui.components.OptionsDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.SectionTitle
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.rememberFocusMemory
import com.aaron.nasmoviestv.ui.library.PlayLauncherHost
import com.aaron.nasmoviestv.ui.library.ScreenHeader
import com.aaron.nasmoviestv.ui.library.rememberPlayLauncher
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val whenFmt = DateTimeFormatter.ofPattern("EEE d MMM · h:mm a").withZone(ZoneId.systemDefault())
private val localFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy · h:mm a")

private sealed interface RecMenu {
    data class Job(val job: RecordingJob) : RecMenu
    data class Rule(val rule: RecordingRule) : RecMenu
    data class File(val item: LibraryItem) : RecMenu
    data class Saved(val item: RecordedItem) : RecMenu
}

private fun RecordedItem.libraryItem(): LibraryItem? {
    val (source, path) = when {
        localPath != null -> Destinations.SHIELD_FILE to localPath
        contentUri != null -> Destinations.SHIELD_DOC to contentUri
        nasPath != null && sourceId != null -> sourceId to nasPath
        else -> return null
    }
    return LibraryItem(source, path, bytes, recordedAt.toEpochMilli(), FolderRole.RECORDINGS)
}

/** Recording now · Upcoming (with conflicts) · Series rules · Recorded files (NAS Recordings + Shield drive, TiviMate names cleaned). */
@Composable
fun RecordingsScreen() {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val st by app.recorder.state.collectAsState()
    val persistenceError by app.recorder.persistenceError.collectAsState()
    val files by app.library.recordings.collectAsState()
    val (launcher, play) = rememberPlayLauncher()
    val fm = rememberFocusMemory("recordings")
    var menu by remember { mutableStateOf<RecMenu?>(null) }

    val recording = st.jobs.filter { it.status == JobStatus.RECORDING }
    val uploading = st.jobs.filter { it.status == JobStatus.UPLOADING }
    val upcoming = st.jobs.filter { it.status == JobStatus.SCHEDULED }.sortedBy { it.recordStart }
    val series = st.rules.filter { it.kind == RecordingRule.Kind.SERIES }
    val failed = st.recorded.filter { it.status == JobStatus.FAILED }.sortedByDescending { it.recordedAt }.take(10)
    val savedFiles = st.recorded.filter { r -> r.bytes > 0 && r.libraryItem()?.let { item -> files.none { it.id == item.id } } == true }
        .filter { it.status != JobStatus.UPLOADING }.sortedByDescending { it.recordedAt }
    val missingProblems = st.jobs.filter { j -> j.status == JobStatus.FAILED && !j.problemDismissed && st.recorded.none { it.id == j.id } }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Recordings", "Recorded on this Shield · ${app.destinations.describe(app.settings.value.recorder.defaultDestination)}") {
            PillButton("Rescan", { app.library.refresh() }, Modifier.tabEntry(), icon = Icons.Filled.Refresh)
        }
        if (persistenceError != null) Text(persistenceError.orEmpty(), color = c.record, modifier = Modifier.padding(horizontal = 48.dp))
        if (recording.isEmpty() && uploading.isEmpty() && upcoming.isEmpty() && files.isEmpty() && savedFiles.isEmpty() && series.isEmpty() && failed.isEmpty() && missingProblems.isEmpty()) {
            EmptyState("No recordings yet", "In Live TV, hold OK (or press ☰) on a programme and choose Record or Record series.")
            return@Column
        }
        LazyColumn(contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (recording.isNotEmpty() || uploading.isNotEmpty()) {
                item { SectionTitle("Recording now") }
                items(recording + uploading, key = { "r" + it.id }) { j ->
                    Row2(j.title, listOfNotNull(j.channelName, "until " + whenFmt.format(j.recordEnd), if (j.status == JobStatus.UPLOADING) "copying to destination…" else TimeFormat.fileSize(app.recorder.progressBytes(j.id)), j.message).joinToString(" · "),
                        c.record, fm.item("r" + j.id)) { menu = RecMenu.Job(j) }
                }
            }
            if (upcoming.isNotEmpty()) {
                item { SectionTitle("Upcoming (${upcoming.size})") }
                items(upcoming, key = { "u" + it.id }) { j ->
                    Row2(j.title + (j.episodeLabel?.let { " · $it" } ?: ""),
                        listOfNotNull(whenFmt.format(j.programmeStart), j.channelName, if (j.isConflict) "⚠ conflict: more than ${app.settings.value.recorder.maxSimultaneousStreams} at once" else null,
                            j.destination?.let { app.destinations.describe(it) }).joinToString(" · "),
                        if (j.isConflict) c.favorite else null, fm.item("u" + j.id)) { menu = RecMenu.Job(j) }
                }
            }
            if (series.isNotEmpty()) {
                item { SectionTitle("Series recordings") }
                items(series, key = { "s" + it.id }) { r ->
                    Row2("↻ " + r.title, "${r.channelName} · ${if (r.newOnly) "new episodes only" else "all episodes"}", null, fm.item("s" + r.id)) { menu = RecMenu.Rule(r) }
                }
            }
            if (failed.isNotEmpty() || missingProblems.isNotEmpty()) {
                item { SectionTitle("Problems") }
                items(failed, key = { "f" + it.id }) { r -> Row2(r.title, "${r.channelName} · ${whenFmt.format(r.recordedAt)} · ${r.message ?: "failed"}", c.record, fm.item("f" + r.id)) { menu = RecMenu.Saved(r) } }
                items(missingProblems, key = { "p" + it.id }) { j -> Row2(j.title, "${j.channelName} · ${whenFmt.format(j.programmeStart)} · ${j.message ?: "failed"}", c.record, fm.item("p" + j.id)) { toast(ctx, j.message ?: "Recording failed") } }
            }
            item { SectionTitle("Recorded (${files.size + savedFiles.size})") }
            if (files.isEmpty() && savedFiles.isEmpty()) item { Text("Recordings saved to the NAS Recordings folder or the Shield drive show up here.", color = c.muted) }
            items(savedFiles, key = { "saved" + it.id }) { r ->
                Row2(r.title, listOfNotNull(r.channelName, whenFmt.format(r.recordedAt), TimeFormat.fileSize(r.bytes), r.message).joinToString(" · "),
                    null, fm.item("saved" + r.id), onLongClick = { menu = RecMenu.Saved(r) }) {
                    r.libraryItem()?.let { item -> scope.launch { play(item, r.title, emptyList()) } }
                }
            }
            items(files, key = { "l" + it.id }) { item ->
                val parsed = remember(item.id) { RecordingNames.parse(item.fileName) }
                val where = when (item.sourceId) { Destinations.SHIELD_FILE, Destinations.SHIELD_DOC -> "Shield drive"; else -> "NAS" }
                Row2(item.title + (parsed.subtitle?.let { " · $it" } ?: ""),
                    listOfNotNull(parsed.recordedAt?.let { localFmt.format(it) } ?: whenFmt.format(Instant.ofEpochMilli(item.modified)), TimeFormat.fileSize(item.size), where).joinToString(" · "),
                    null, fm.item("l" + item.id), onLongClick = { menu = RecMenu.File(item) }) { scope.launch { play(item, item.title, emptyList()) } }
            }
        }
    }

    when (val m = menu) {
        is RecMenu.Job -> {
            val j = m.job
            val rule = st.rules.firstOrNull { it.id == j.ruleID }
            OptionsDialog(j.title, "${j.channelName} · ${whenFmt.format(j.programmeStart)}", listOfNotNull(
                if (j.status == JobStatus.UPLOADING) st.recorded.firstOrNull { it.id == j.id }?.libraryItem()?.let { local ->
                    MenuOption("Play saved copy", Icons.Filled.PlayArrow) { scope.launch { play(local, j.title, emptyList()) } }
                } else null,
                MenuOption(when (j.status) { JobStatus.RECORDING -> "Stop recording"; JobStatus.UPLOADING -> "Cancel delivery (keep file)"; else -> "Cancel this recording" }, Icons.Filled.Cancel, c.record) {
                    val ok = runCatching { app.recorder.cancelJob(j.id) }.getOrDefault(false)
                    toast(ctx, if (ok) "Cancelled" else "Couldn't save the cancellation")
                },
                if (rule?.kind == RecordingRule.Kind.SERIES) MenuOption("Cancel the whole series", Icons.Filled.Repeat, c.record) {
                    val ok = runCatching { app.recorder.removeRule(rule.id) }.getOrDefault(false)
                    toast(ctx, if (ok) "Series removed" else "Couldn't save the cancellation")
                } else null,
            ), onDismiss = { menu = null })
        }
        is RecMenu.Rule -> OptionsDialog(m.rule.title, "Series on ${m.rule.channelName}", listOf(
            MenuOption("Stop recording this series", Icons.Filled.Cancel, c.record) {
                val ok = runCatching { app.recorder.removeRule(m.rule.id) }.getOrDefault(false)
                toast(ctx, if (ok) "Series removed" else "Couldn't save the cancellation")
            },
        ), onDismiss = { menu = null })
        is RecMenu.Saved -> OptionsDialog(m.item.title, m.item.message, listOfNotNull(
            m.item.libraryItem()?.takeIf { m.item.bytes > 0 }?.let { file ->
                MenuOption("Play saved copy", Icons.Filled.PlayArrow) { scope.launch { play(file, m.item.title, emptyList()) } }
            },
            MenuOption(if (m.item.bytes > 0) "Delete recording" else "Dismiss problem", Icons.Filled.Delete, c.record) {
                val ok = runCatching { app.recorder.deleteRecorded(m.item.id, deleteFile = m.item.bytes > 0) }.getOrDefault(false)
                toast(ctx, if (ok) "Removed" else "Couldn't remove the recording")
            },
        ), onDismiss = { menu = null })
        is RecMenu.File -> OptionsDialog(m.item.title, m.item.fileName, listOf(
            MenuOption("Play", Icons.Filled.PlayArrow) { scope.launch { play(m.item, m.item.title, emptyList()) } },
            MenuOption("Delete recording", Icons.Filled.Delete, c.record) {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            when (m.item.sourceId) {
                                Destinations.SHIELD_FILE -> app.destinations.deleteLocal(null, m.item.path)
                                Destinations.SHIELD_DOC -> app.destinations.deleteLocal(m.item.path, null)
                                else -> app.library.client(m.item.sourceId)?.delete(m.item.path)
                            }
                        }.isSuccess
                    }
                    if (ok) st.recorded.firstOrNull { it.libraryItem()?.id == m.item.id }?.let { saved -> runCatching { app.recorder.deleteRecorded(saved.id, false) } }
                    toast(ctx, if (ok) "Deleted" else "Couldn't delete it (check NAS permissions)")
                    app.library.refresh()
                }
            },
        ), onDismiss = { menu = null })
        null -> {}
    }
    PlayLauncherHost(launcher)
}

@Composable
private fun Row2(title: String, detail: String, dot: Color?, modifier: Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = LocalAppColors.current
    TvCard(onClick, modifier.fillMaxWidth(), onLongClick = onLongClick, focusedScale = 1.02f) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (dot != null) { Box(Modifier.size(10.dp).clip(CircleShape).background(dot)); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
