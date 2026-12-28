package com.aaron.nasmoviestv.ui.components

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Usb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.core.NasPath
import com.aaron.nasmoviestv.core.TimeFormat
import com.aaron.nasmoviestv.core.livetv.EpgProgramme
import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.recording.RecordingRule
import com.aaron.nasmoviestv.core.recording.SavedDestination
import com.aaron.nasmoviestv.core.recording.ScheduleException
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class DestinationPurpose { RECORDING, DOWNLOAD }

private data class DestOption(val dest: SavedDestination, val title: String, val detail: String, val icon: ImageVector)

/**
 * "Where should this go?" — shown on every record/download unless the user ticked "Remember my choice".
 * Shield USB drive (the app's folder on the drive: no permission needed), any folder via the system folder picker
 * (Storage Access Framework tree URI), or the NAS share over SMB.
 */
@Composable
fun DestinationPickerDialog(purpose: DestinationPurpose, onPicked: (SavedDestination, Boolean) -> Unit, onDismiss: () -> Unit, nasOnly: Boolean = false) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    var remember by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val options by produceState(emptyList<DestOption>()) {
        value = withContext(Dispatchers.IO) {
            val out = mutableListOf<DestOption>()
            for (d in if (nasOnly) emptyList() else app.destinations.drives()) {
                val path = if (purpose == DestinationPurpose.RECORDING) d.path else File(File(d.path).parentFile, "Downloads").path
                out += DestOption(SavedDestination(SavedDestination.Kind.SHIELD_DRIVE, filePath = path, label = d.label), d.label,
                    "${TimeFormat.fileSize(d.freeBytes)} free · ${path.substringAfter("/Android/")}", if (d.removable) Icons.Filled.Usb else Icons.Filled.Storage)
            }
            val rs = app.settings.value.recorder
            for (s in app.settings.value.sources.filter { it.enabled }) {
                val folder = if (purpose == DestinationPurpose.RECORDING) rs.nasFolder else s.folders.firstOrNull { it.role == com.aaron.nasmoviestv.core.FolderRole.MOVIES }?.path ?: "/"
                out += DestOption(SavedDestination(SavedDestination.Kind.NAS, sourceId = s.id, folder = folder, label = "${s.name} · ${s.share}${NasPath.normalize(folder)}"),
                    "NAS · ${s.name}", "\\\\${s.host}\\${s.share}${NasPath.normalize(folder).replace('/', '\\')}", Icons.Filled.Dns)
            }
            out
        }
    }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            val name = DocumentFile.fromTreeUri(ctx, uri)?.name ?: "folder"
            onPicked(SavedDestination(SavedDestination.Kind.SHIELD_DRIVE, treeUri = uri.toString(), label = "Shield drive · $name"), remember)
        }
    }
    AppDialog(onDismiss, if (purpose == DestinationPurpose.RECORDING) "Record to…" else if (nasOnly) "Download to NAS" else "Download to…", width = 720.dp) {
        LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(options) { o ->
                TvCard({ onPicked(o.dest, remember) }, Modifier.fillMaxWidth().let { if (o == options.first()) it.focusRequester(first) else it }, focusedScale = 1.02f) {
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(o.icon, null, Modifier.size(28.dp)); Spacer(Modifier.width(16.dp))
                        Column { Text(o.title, style = MaterialTheme.typography.titleMedium); Text(o.detail, style = MaterialTheme.typography.bodySmall, color = c.muted) }
                    }
                }
            }
            if (!nasOnly) item {
                TvCard({ runCatching { treePicker.launch(null) }.onFailure { toast(ctx, "This Shield has no folder picker. Use the drive option above.") } }, Modifier.fillMaxWidth(), focusedScale = 1.02f) {
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CreateNewFolder, null, Modifier.size(28.dp)); Spacer(Modifier.width(16.dp))
                        Column { Text("Choose another folder on the drive…", style = MaterialTheme.typography.titleMedium); Text("Opens Android's folder picker", style = MaterialTheme.typography.bodySmall, color = c.muted) }
                    }
                }
            }
        }
        ToggleRow("Remember my choice", remember, "Change it later in Settings → Recording & downloads") { remember = it }
    }
    LaunchedEffect(options.size) { if (options.isNotEmpty()) runCatching { first.requestFocus() } }
}

/** Drives Record / Record Series: destination → conflict check → schedule. Put one [RecordFlowHost] on a screen. */
class RecordFlow {
    data class Request(val programme: EpgProgramme, val channel: LiveChannel, val series: Boolean)
    var request by mutableStateOf<Request?>(null)
    var conflict by mutableStateOf<Pair<RecordingRule, String>?>(null)
    var serverChoice by mutableStateOf<Request?>(null)
    var pickingFor by mutableStateOf<Request?>(null)
    fun record(p: EpgProgramme, ch: LiveChannel, series: Boolean) { request = Request(p, ch, series) }
}

@Composable
fun rememberRecordFlow() = remember { RecordFlow() }

@Composable
fun RecordFlowHost(flow: RecordFlow) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val fmt = remember { DateTimeFormatter.ofPattern("EEE h:mm a").withZone(ZoneId.systemDefault()) }

    fun schedule(req: RecordFlow.Request, dest: SavedDestination?, force: Boolean = false, prepared: RecordingRule? = null) = scope.launch {
        try {
            val rule = prepared ?: run {
                val epg = app.liveTv.epgIdFor(req.channel.key)
                if (req.series) RecordingRule.series(req.programme, req.channel, epg, dest = dest) else RecordingRule.once(req.programme, req.channel, epg, dest = dest)
            }
            val max = app.settings.value.recorder.maxSimultaneousStreams
            if (!force) {
                val preview = withContext(Dispatchers.IO) { app.recorder.preview(rule) }
                if (preview.conflictsWith.isNotEmpty()) {
                    val names = preview.conflictsWith.take(3).joinToString("\n") { "• ${it.title} (${it.channelName}, ${fmt.format(it.programmeStart)})" }
                    flow.conflict = rule to "Your provider allows $max stream${if (max == 1) "" else "s"} at once. This overlaps:\n$names\n\nOne of them won't record."
                    return@launch
                }
            }
            val res = withContext(Dispatchers.IO) { app.recorder.addRule(rule, false) }
            toast(ctx, if (req.series) "Recording series \"${rule.title}\" (${res.jobs.size} upcoming)" else "Recording \"${rule.title}\" · ${fmt.format(req.programme.start)}")
        } catch (e: ScheduleException) { toast(ctx, e.message ?: "Couldn't schedule") }
        catch (e: Exception) { toast(ctx, "Couldn't schedule: ${e.message}") }
    }

    val req = flow.request
    if (req != null) {
        LaunchedEffect(req) {
            flow.request = null
            if (!req.series && ServerDvr.endpoint(req.channel.streamURL) != null) {
                flow.serverChoice = req
            } else {
                val def = app.settings.value.recorder.defaultDestination
                if (def != null) schedule(req, def) else flow.pickingFor = req
            }
        }
    }
    flow.serverChoice?.let { req ->
        val target = requireNotNull(ServerDvr.endpoint(req.channel.streamURL))
        val focus = remember { FocusRequester() }
        var sending by remember(req) { mutableStateOf(false) }
        var failed by remember(req) { mutableStateOf(false) }
        AppDialog({ if (!sending) flow.serverChoice = null }, "Record ${req.programme.title}") {
            Text(when {
                sending -> "Sending to server…"
                failed -> "No confirmation. Check the server dashboard before scheduling another copy."
                else -> "Server DVR sends the title and times to ${target.host}. Manage it on the server dashboard."
            }, style = MaterialTheme.typography.bodyLarge, color = LocalAppColors.current.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Server DVR", {
                    if (!sending) {
                        sending = true
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    ServerDvr.submit(target, req, app.settings.value.recorder.padding)
                                }
                                flow.serverChoice = null
                                toast(ctx, result)
                            } catch (e: Exception) {
                                failed = true
                            } finally { sending = false }
                        }
                    }
                }, Modifier.focusRequester(focus), primary = true)
                PillButton("Shield", {
                    if (!sending) {
                        flow.serverChoice = null
                        val dest = app.settings.value.recorder.defaultDestination
                        if (dest != null) schedule(req, dest) else flow.pickingFor = req
                    }
                })
            }
        }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
    flow.pickingFor?.let { r ->
        DestinationPickerDialog(DestinationPurpose.RECORDING, onPicked = { d, rem ->
            flow.pickingFor = null
            if (rem) app.settings.update { it.copy(recorder = it.recorder.copy(defaultDestination = d)) }
            schedule(r, d)
        }, onDismiss = { flow.pickingFor = null })
    }
    flow.conflict?.let { (rule, msg) ->
        val f = remember { FocusRequester() }
        AppDialog({ flow.conflict = null }, "Recording conflict") {
            Text(msg, style = MaterialTheme.typography.bodyLarge, color = LocalAppColors.current.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Record anyway", {
                    flow.conflict = null
                    scope.launch {
                        try { withContext(Dispatchers.IO) { app.recorder.addRule(rule, false) }; toast(ctx, "Scheduled \"${rule.title}\" (conflict flagged)") }
                        catch (e: Exception) { toast(ctx, e.message ?: "Couldn't schedule") }
                    }
                }, Modifier.focusRequester(f), primary = true)
                PillButton("Cancel", { flow.conflict = null })
            }
        }
        LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
    }
}
