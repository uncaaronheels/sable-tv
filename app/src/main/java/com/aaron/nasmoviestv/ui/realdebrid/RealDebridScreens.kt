package com.aaron.nasmoviestv.ui.realdebrid

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.core.TimeFormat
import com.aaron.nasmoviestv.core.VideoFiles
import com.aaron.nasmoviestv.core.realdebrid.RdAuth
import com.aaron.nasmoviestv.core.realdebrid.RdDeviceCode
import com.aaron.nasmoviestv.core.realdebrid.RdDownload
import com.aaron.nasmoviestv.core.realdebrid.RdTorrent
import com.aaron.nasmoviestv.core.realdebrid.RdTorrentInfo
import com.aaron.nasmoviestv.core.realdebrid.RdUser
import com.aaron.nasmoviestv.core.recording.SavedDestination
import com.aaron.nasmoviestv.repo.DownloadTask
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.PlayRequest
import com.aaron.nasmoviestv.ui.NasDownload
import com.aaron.nasmoviestv.ui.Route
import com.aaron.nasmoviestv.ui.components.DestinationPickerDialog
import com.aaron.nasmoviestv.ui.components.DestinationPurpose
import com.aaron.nasmoviestv.ui.components.EmptyState
import com.aaron.nasmoviestv.ui.components.MenuOption
import com.aaron.nasmoviestv.ui.components.OptionsDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.ProgressBar
import com.aaron.nasmoviestv.ui.components.SectionTitle
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.TvTextField
import com.aaron.nasmoviestv.ui.components.rememberFocusMemory
import com.aaron.nasmoviestv.ui.library.ScreenHeader
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.toast
import kotlinx.coroutines.launch

/**
 * Real-Debrid: ONLY files already in the user's account (Downloads + Torrents lists), unrestrict → play or save
 * to the NAS / Shield drive. Deliberately no search, scrapers, magnet adding or add-ons.
 */
class RdDownloadFlow {
    data class Request(val url: String, val name: String, val direct: Boolean, val nasOnly: Boolean = false)
    var picking by mutableStateOf<Request?>(null)
    fun request(url: String, name: String, direct: Boolean, nasOnly: Boolean = false) {
        picking = Request(url, name, direct, nasOnly)
    }
}

@Composable
fun RdDownloadHost(flow: RdDownloadFlow) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun go(url: String, name: String, direct: Boolean, d: SavedDestination) = scope.launch {
        try {
            val dl = if (direct) url else app.realDebrid.unrestrict(url).download
            app.downloads.enqueue(dl, name, d)
            toast(ctx, "Downloading $name to ${app.destinations.describe(d)}")
        } catch (e: Exception) { toast(ctx, e.message ?: "Couldn't start the download") }
    }
    flow.picking?.let { request ->
        val (url, name, direct, nasOnly) = request
        val enabledNasIds = app.settings.value.sources.filter { it.enabled }.map { it.id }.toSet()
        val saved = app.settings.value.downloadDestination?.takeIf {
            !nasOnly || it.kind == SavedDestination.Kind.NAS && it.sourceId in enabledNasIds
        }
        if (nasOnly && enabledNasIds.isEmpty()) LaunchedEffect(request) {
            flow.picking = null
            toast(ctx, "Add or enable a NAS source in Settings first.")
        } else if (saved != null) LaunchedEffect(request) {
            flow.picking = null
            go(url, name, direct, saved)
        } else DestinationPickerDialog(DestinationPurpose.DOWNLOAD, onPicked = { d, rem ->
            flow.picking = null
            if (rem) app.settings.update { it.copy(downloadDestination = d) }
            go(url, name, direct, d)
        }, onDismiss = { flow.picking = null }, nasOnly = nasOnly)
    }
}

@Composable
fun RealDebridScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val c = LocalAppColors.current
    val ctx = LocalContext.current
    var signedIn by remember { mutableStateOf(app.realDebrid.auth != null) }
    if (!signedIn) {
        EmptyState("Real-Debrid", "Sign in to play and save the files already in your Real-Debrid account (your Downloads and Torrents lists).", Modifier.padding(top = 80.dp)) {
            PillButton("Sign in", { nav.push(Route.RealDebridSignIn) }, primary = true)
        }
        return
    }
    var user by remember { mutableStateOf<RdUser?>(null) }
    var torrents by remember { mutableStateOf<List<RdTorrent>?>(null) }
    var downloads by remember { mutableStateOf<List<RdDownload>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showTorrents by rememberSaveable { mutableStateOf(true) }
    var reload by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf<RdDownload?>(null) }
    val flow = remember { RdDownloadFlow() }
    val fm = rememberFocusMemory("rd")
    val tasks by app.downloads.tasks.collectAsState()

    LaunchedEffect(reload) {
        error = null
        try {
            user = app.realDebrid.user()
            torrents = app.realDebrid.torrents()
            downloads = app.realDebrid.downloads()
        } catch (e: Exception) { error = e.message }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Real-Debrid", user?.let { u -> "${u.username} · " + (if (u.isPremium) "Premium" + (u.expiration?.take(10)?.let { " until $it" } ?: "") else "Free account") }) {
            PillButton(if (showTorrents) "Torrents" else "Downloads", { showTorrents = !showTorrents })
            PillButton("Refresh", { reload++ }, icon = Icons.Filled.Refresh)
            PillButton("Transfers" + (tasks.count { it.isActive }.takeIf { it > 0 }?.let { " ($it)" } ?: ""), { nav.push(Route.Downloads) }, icon = Icons.Filled.Download)
            PillButton("Sign out", { app.realDebrid.setAuth(null); signedIn = false }, icon = Icons.Filled.Logout)
        }
        error?.let { Text(it, Modifier.padding(horizontal = 48.dp), color = c.record) }
        LazyColumn(contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showTorrents) {
                val list = torrents
                if (list == null) item { Text("Loading…", color = c.muted) }
                else if (list.isEmpty()) item { Text("No torrents in your account.", color = c.muted) }
                else items(list, key = { "t" + it.id }) { t ->
                    RdRow(t.filename, "${t.statusText} · ${TimeFormat.fileSize(t.bytes)}" + (t.added?.take(10)?.let { " · added $it" } ?: ""), if (!t.isReady) t.progress.toFloat() / 100f else null, fm.item("t" + t.id)) {
                        if (t.isReady) nav.push(Route.TorrentFiles(t.id, t.filename)) else toast(ctx, "Not ready yet: ${t.statusText}")
                    }
                }
            } else {
                val list = downloads
                if (list == null) item { Text("Loading…", color = c.muted) }
                else if (list.isEmpty()) item { Text("Nothing in your Downloads list.", color = c.muted) }
                else items(list, key = { "d" + it.id }) { d ->
                    RdRow(d.filename, "${TimeFormat.fileSize(d.filesize)} · ${d.host ?: ""}" + (d.generated?.take(10)?.let { " · $it" } ?: ""), null, fm.item("d" + d.id)) { menu = d }
                }
            }
        }
    }
    menu?.let { d ->
        OptionsDialog(d.filename, TimeFormat.fileSize(d.filesize), listOf(
            MenuOption("Play", Icons.Filled.PlayArrow) { nav.play(PlayRequest.Url(d.download, d.filename, "rd:" + d.id, nasDownload = NasDownload(d.download, d.filename, direct = true))) },
            MenuOption("Download to NAS", Icons.Filled.Download) { flow.request(d.download, d.filename, true, nasOnly = true) },
            MenuOption("Download…", Icons.Filled.Download) { flow.request(d.download, d.filename, true) },
        ), onDismiss = { menu = null })
    }
    RdDownloadHost(flow)
}

@Composable
private fun RdRow(title: String, detail: String, progress: Float?, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalAppColors.current
    TvCard(onClick, modifier.fillMaxWidth(), focusedScale = 1.02f) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = c.muted, maxLines = 1)
            if (progress != null) { Spacer(Modifier.height(6.dp)); ProgressBar(progress, Modifier.fillMaxWidth(), c.accent) }
        }
    }
}

@Composable
fun TorrentFilesScreen(id: String, name: String) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<RdTorrentInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val flow = remember { RdDownloadFlow() }
    var menu by remember { mutableStateOf<Pair<RdTorrentInfo.File, String>?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(id) { try { info = app.realDebrid.torrentInfo(id) } catch (e: Exception) { error = e.message } }

    // Selected files map 1:1 (in order) onto the torrent's hoster links.
    val files = info?.let { i -> i.files.filter { it.selected == 1 }.zip(i.links) } ?: emptyList()
    val sorted = files.sortedWith(compareByDescending<Pair<RdTorrentInfo.File, String>> { VideoFiles.isVideo(it.first.name) }.thenBy { it.first.path })
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(name, info?.let { "${files.size} files · ${TimeFormat.fileSize(it.bytes)}" })
        error?.let { Text(it, Modifier.padding(horizontal = 48.dp), color = c.record) }
        if (info == null && error == null) Text("Loading…", Modifier.padding(horizontal = 48.dp), color = c.muted)
        LazyColumn(contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sorted, key = { it.first.id }) { pair ->
                val (f, _) = pair
                RdRow(f.name, "${TimeFormat.fileSize(f.bytes)} · ${f.path.trimStart('/').substringBeforeLast('/', "")}", null, if (pair == sorted.first()) Modifier.focusRequester(first) else Modifier) { menu = pair }
            }
        }
    }
    LaunchedEffect(sorted.size) { if (sorted.isNotEmpty()) runCatching { first.requestFocus() } }
    menu?.let { (f, link) ->
        OptionsDialog(f.name, TimeFormat.fileSize(f.bytes), listOf(
            MenuOption("Play", Icons.Filled.PlayArrow) {
                scope.launch {
                    try { val u = app.realDebrid.unrestrict(link); nav.play(PlayRequest.Url(u.download, f.name, "rd:" + link.hashCode(), nasDownload = NasDownload(link, f.name, direct = false))) }
                    catch (e: Exception) { toast(ctx, e.message ?: "Couldn't unrestrict") }
                }
            },
            MenuOption("Download to NAS", Icons.Filled.Download) { flow.request(link, f.name, false, nasOnly = true) },
            MenuOption("Download…", Icons.Filled.Download) { flow.request(link, f.name, false) },
        ), onDismiss = { menu = null })
    }
    RdDownloadHost(flow)
}

@Composable
fun RealDebridSignInScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val c = LocalAppColors.current
    val ctx = LocalContext.current
    var code by remember { mutableStateOf<RdDeviceCode?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var token by remember { mutableStateOf("") }
    val btn = remember { FocusRequester() }
    LaunchedEffect(attempt) {
        error = null; code = null
        try {
            val dc = app.realDebrid.startDeviceSignIn()
            code = dc
            app.realDebrid.waitForApproval(dc)
            toast(ctx, "Signed in to Real-Debrid")
            nav.pop()
        } catch (e: Exception) { error = e.message }
    }
    Column(Modifier.fillMaxSize().padding(64.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Sign in to Real-Debrid", style = MaterialTheme.typography.headlineLarge)
        val dc = code
        if (dc != null) {
            Text("On your phone or computer, open", style = MaterialTheme.typography.titleMedium, color = c.muted)
            Text(dc.verificationURL, style = MaterialTheme.typography.headlineMedium, color = c.accent)
            Text("and enter this code:", style = MaterialTheme.typography.titleMedium, color = c.muted)
            Text(dc.userCode, fontSize = 56.sp, style = MaterialTheme.typography.displayMedium)
            Text("Waiting for you to approve…", style = MaterialTheme.typography.bodyMedium, color = c.dim)
        } else if (error == null) Text("Getting a code…", color = c.muted)
        error?.let { Text(it, color = c.record) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("New code", { attempt++ }, Modifier.focusRequester(btn), icon = Icons.Filled.Refresh)
            PillButton("Cancel", { nav.pop() })
        }
        Spacer(Modifier.height(10.dp))
        Text("Or paste your private API token (real-debrid.com/apitoken):", style = MaterialTheme.typography.bodyMedium, color = c.muted)
        Row(verticalAlignment = Alignment.Bottom) {
            TvTextField(token, { token = it.trim() }, "API token", Modifier.width(420.dp), password = true)
            Spacer(Modifier.width(12.dp))
            PillButton("Use token", {
                if (token.length >= 20) { app.realDebrid.setAuth(RdAuth(accessToken = token)); toast(ctx, "Saved"); nav.pop() } else toast(ctx, "That doesn't look like a token")
            })
        }
    }
    LaunchedEffect(Unit) { runCatching { btn.requestFocus() } }
}

@Composable
fun DownloadsScreen() {
    val app = LocalApp.current
    val tasks by app.downloads.tasks.collectAsState()
    val first = remember { FocusRequester() }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Transfers", "Real-Debrid files being saved to the NAS or the Shield drive") {
            PillButton("Clear finished", { app.downloads.clearFinished() }, Modifier.focusRequester(first))
        }
        if (tasks.isEmpty()) EmptyState("No transfers", "Choose \"Download\" on a Real-Debrid file.")
        LazyColumn(contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tasks, key = { it.id }) { t ->
                val detail = when (t.status) {
                    DownloadTask.Status.RUNNING -> "${TimeFormat.fileSize(t.bytes)} of ${if (t.total > 0) TimeFormat.fileSize(t.total) else "?"} → ${t.destinationLabel} · OK to cancel"
                    DownloadTask.Status.QUEUED -> "Waiting…"
                    DownloadTask.Status.DONE -> t.message ?: "Done"
                    DownloadTask.Status.FAILED -> "Failed: ${t.message}"
                    DownloadTask.Status.CANCELLED -> "Cancelled"
                }
                RdRow(t.title, detail, if (t.status == DownloadTask.Status.RUNNING) t.progress else null, Modifier) { if (t.isActive) app.downloads.cancel(t.id) }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}
