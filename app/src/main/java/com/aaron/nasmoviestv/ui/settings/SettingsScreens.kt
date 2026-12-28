package com.aaron.nasmoviestv.ui.settings

import android.widget.EditText
import android.content.Context
import android.content.ContextWrapper
import android.app.Activity

import com.aaron.nasmoviestv.ui.leaveToRail
import com.aaron.nasmoviestv.ui.tabEntry
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.res.painterResource
import com.aaron.nasmoviestv.R
import com.aaron.nasmoviestv.data.GuideLayout
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.BuildConfig
import com.aaron.nasmoviestv.core.FolderRole
import com.aaron.nasmoviestv.core.LibraryFolder
import com.aaron.nasmoviestv.core.NasPath
import com.aaron.nasmoviestv.core.SmbSource
import com.aaron.nasmoviestv.core.livetv.PlaylistSecrets
import com.aaron.nasmoviestv.core.livetv.ChannelCategories
import com.aaron.nasmoviestv.core.livetv.PlaylistSource
import com.aaron.nasmoviestv.core.recording.RecorderApi
import com.aaron.nasmoviestv.core.recording.RecordingPadding
import com.aaron.nasmoviestv.core.tmdb.TmdbClient
import com.aaron.nasmoviestv.data.SecureStore
import com.aaron.nasmoviestv.data.SmbPlayback
import com.aaron.nasmoviestv.data.ThemePreset
import com.aaron.nasmoviestv.service.RecorderService
import com.aaron.nasmoviestv.smb.SmbClient
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.Route
import com.aaron.nasmoviestv.ui.components.DestinationPickerDialog
import com.aaron.nasmoviestv.ui.components.DestinationPurpose
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.SectionTitle
import com.aaron.nasmoviestv.ui.components.SettingRow
import com.aaron.nasmoviestv.ui.components.ToggleRow
import com.aaron.nasmoviestv.ui.components.TvCard
import com.aaron.nasmoviestv.ui.components.TvTextField
import com.aaron.nasmoviestv.ui.components.rememberFocusMemory
import com.aaron.nasmoviestv.ui.player.AudioSyncDialog
import com.aaron.nasmoviestv.ui.player.PlayerOptions
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import com.aaron.nasmoviestv.ui.toast
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Common page layout for settings sub-screens. First focusable gets focus. */
@Composable
fun SettingsPage(title: String, subtitle: String? = null, content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(title, style = MaterialTheme.typography.headlineLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LocalAppColors.current.muted)
            Spacer(Modifier.height(8.dp))
        }
        content()
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Initial focus for a settings form. Runs once. Never steals focus back to the
 *  first control after the user has moved, including when adjustResize / IME
 *  recomposes the screen (User/Password sit under the keyboard). */
@Composable
private fun firstFocus(): FocusRequester {
    val f = remember { FocusRequester() }
    val ctx = LocalContext.current
    val delivered = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (delivered.value) return@LaunchedEffect
        delay(80)
        val current = ctx.findActivity()?.currentFocus
        // An editor already has focus (user moved, or IME is up) — do not yank to the pill.
        if (current is EditText) {
            delivered.value = true
            return@LaunchedEffect
        }
        if (delivered.value) return@LaunchedEffect
        runCatching { f.requestFocus() }
        delivered.value = true
    }
    return f
}

private fun minutesLabel(sec: Double) = "${(sec / 60).toInt()} min"

enum class SettingsSection(val label: String, val subtitle: String) {
    GENERAL("General", "Start screen and configured sources"),
    APPEARANCE("Appearance", "Colors and guide layout"),
    PLAYBACK("Playback", "Autoplay, buffering and audio sync"),
    LIVE("Live TV & Guide", "IPTV playlists, categories and guide data"),
    NAS("NAS & Library", "Network shares and rescan"),
    STREAMING("Online Streaming", "Sources, Real-Debrid and movie info"),
    SPORTS("Sports", "Sports categories"),
    RECORDINGS("Recordings & Downloads", "Storage, schedules and iPhone pairing"),
    ABOUT("About", "Version and credits")
}

@Composable
fun SettingsScreen() {
    val nav = LocalNav.current
    val fm = rememberFocusMemory("settings-menu")
    val sections = listOf(SettingsSection.SPORTS, SettingsSection.LIVE, SettingsSection.RECORDINGS, SettingsSection.PLAYBACK, SettingsSection.APPEARANCE, SettingsSection.NAS, SettingsSection.ABOUT)
    val last = sections.indexOfFirst { it.name == fm.saved }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = (last - 3).coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxSize(), state = listState,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Settings", style = MaterialTheme.typography.headlineLarge) }
        itemsIndexed(sections, key = { _, section -> section.name }) { i, section ->
            SettingRow(section.label + "  ›", section.subtitle,
                fm.item(section.name).then(if (i == 0) Modifier.tabEntry() else Modifier)) {
                nav.push(Route.SettingsSection(section))
            }
        }
    }
}

@Composable
fun SettingsSectionScreen(section: SettingsSection) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val s by app.settings.state.collectAsState()
    val entry = remember { FocusRequester() }
    val fm = rememberFocusMemory("settings-" + section.name, entry)
    val fmt = remember { DateTimeFormatter.ofPattern("EEE h:mm a").withZone(ZoneId.systemDefault()) }
    var audioSyncOpen by rememberSaveable { mutableStateOf(false) }
    var languagesOpen by rememberSaveable { mutableStateOf(false) }
    val audioSyncRow = remember { FocusRequester() }
    SettingsPage(section.label) {
        item { SettingRow("‹ Settings", "Return to all settings", Modifier.focusRequester(entry).then(fm.item("back"))) { nav.pop() } }
        if (section == SettingsSection.PLAYBACK) item(key = "quick-audio-sync") {
            SettingRow("Audio Sync", PlayerOptions.audioSyncLabel(s.audioSyncMs) + " · adjust when audio is early or late",
                Modifier.focusRequester(audioSyncRow)) { audioSyncOpen = true }
        }
                    when (section) {
                        SettingsSection.GENERAL -> {
                            item { Text("Sable Sports opens to Sports. Press Back to reach the side menu.", color = LocalAppColors.current.muted) }
                            item { ToggleRow("Autoplay next episode", s.autoplayNextEpisode) { v -> app.settings.update { it.copy(autoplayNextEpisode = v) } } }
                            item { SettingRow("Live TV guide layout", s.guideLayout.label + " · press OK to change") { app.settings.update { it.copy(guideLayout = GuideLayout.entries[(it.guideLayout.ordinal + 1) % GuideLayout.entries.size]) } } }
                            item { SectionTitle("Configured sources") }
                            item { Text("NAS: ${s.sources.count { it.enabled }} enabled · IPTV: ${s.playlists.count { it.enabled }} enabled · Real-Debrid: ${if (app.realDebrid.auth != null) "Signed in" else "Not signed in"}", color = LocalAppColors.current.muted) }
                        }
                        SettingsSection.APPEARANCE -> {
                            item { SettingRow("App Colors", s.themePreset.label + if (s.customAccent != null) " · custom accent" else "", fm.item("theme"), Icons.Filled.Palette) { nav.push(Route.ThemeSettings) } }
                            item { SectionTitle("Live TV guide layout") }
                            itemsIndexed(GuideLayout.entries) { _, layout -> SettingRow(layout.label, if (layout == s.guideLayout) "Selected" else "Select this layout") { app.settings.update { it.copy(guideLayout = layout) } } }
                        }
                        SettingsSection.PLAYBACK -> {
                            item {
                                val quality = when {
                                    s.streamBestQualityOnly -> "Best available only"
                                    s.streamHdOnly -> "Up to 1080p"
                                    else -> "Auto"
                                }
                                SettingRow("Movie and series quality", quality, fm.item("quality")) {
                                    app.settings.update { current -> when {
                                        current.streamBestQualityOnly -> current.copy(streamBestQualityOnly = false, streamHdOnly = true)
                                        current.streamHdOnly -> current.copy(streamBestQualityOnly = false, streamHdOnly = false)
                                        else -> current.copy(streamBestQualityOnly = true, streamHdOnly = false)
                                    } }
                                }
                            }
                            item { SettingRow("Audio & subtitles", "${s.preferredAudioLang ?: "Original audio"} · Captions ${s.preferredSubtitleLang ?: "Off"}", fm.item("languages")) { languagesOpen = true } }
                            item { SettingRow("Playback controls", "Buffer ${s.networkCachingMs / 1000.0}s · ${s.smbPlayback.label}", fm.item("play"), Icons.Filled.PlayCircle) { nav.push(Route.PlaybackSettings) } }
                        }
                        SettingsSection.NAS -> {
        items(s.sources, key = { "src" + it.id }) { src ->
            SettingRow(src.name, "\\\\${src.host}\\${src.share} · " + src.folders.joinToString(", ") { "${it.path} → ${it.role.label}" } + if (!src.enabled) " · off" else "", fm.item("src" + src.id), Icons.Filled.Dns) { nav.push(Route.EditSource(src.id)) }
        }
        item { SettingRow(if (s.sources.isEmpty()) "Add your NAS (Public share)" else "Add another SMB source", "Movies, TV shows and recordings come from SMB shares", fm.item("addsrc"), Icons.Filled.Add) { nav.push(Route.EditSource(null)) } }
        item { val scan by app.library.status.collectAsState(); SettingRow("Rescan library", scan.message ?: if (scan.scanning) "Scanning…" else "Finds new files on all sources", fm.item("rescan"), Icons.Filled.Refresh) { app.library.refresh() } }

                        }
                        SettingsSection.LIVE -> {
        items(s.playlists, key = { "pl" + it.id }) { p ->
            SettingRow(p.name, p.kind.label + (p.xtreamServer?.let { " · $it" } ?: "") + if (!p.enabled) " · off" else "", fm.item("pl" + p.id), Icons.Filled.LiveTv) { nav.push(Route.EditPlaylist(p.id)) }
        }
        item { SettingRow("Add Xtream login or M3U playlist", "Xtream Codes is recommended (channels + guide in one login)", fm.item("addpl"), Icons.Filled.Add) { nav.push(Route.EditPlaylist(null)) } }
        item { SettingRow("Guide categories", "${s.hiddenGuideCategoryIds.size} hidden · Choose categories to show", fm.item("guide-categories"), Icons.Filled.LiveTv) { nav.push(Route.GuideCategories) } }
        item { SettingRow("EPG Manager", "${s.guideSources.size} extra guide${if (s.guideSources.size == 1) "" else "s"} merged with your playlists' guides", fm.item("guides"), Icons.Filled.Schedule) { nav.push(Route.GuideSources) } }
        item {
            val guide by app.liveTv.status.collectAsState()
            SettingRow("Refresh channels & guide now", guide.message ?: guide.error?.let { "Last problem: $it" } ?: guide.lastRefresh?.let { "Last updated ${fmt.format(it)} · ${app.liveTv.channelCount()} channels" } ?: "Never updated", fm.item("refresh"), Icons.Filled.Refresh) { app.liveTv.refresh(force = true) }
        }
        item {
            val opts = listOf(6, 12, 24)
            SettingRow("Update the guide every", "${s.guideRefreshHours} hours", fm.item("every")) { app.settings.update { it.copy(guideRefreshHours = opts[(opts.indexOf(it.guideRefreshHours) + 1).mod(opts.size)]) } }
        }

                            item { ToggleRow("Live preview in the guide", s.guidePreviewVideo, "Uses a provider stream when no player is active.") { on -> app.settings.update { it.copy(guidePreviewVideo = on) } } }
                        }
                        SettingsSection.STREAMING -> {
        item { SettingRow("Sources", "Built-in Cinemeta info + Torrentio via Real-Debrid · optional links", fm.item("sources"), Icons.Filled.Movie) { nav.push(Route.SourceSettings) } }
        item { SettingRow("Real-Debrid", if (app.realDebrid.auth != null) "Signed in" else "Not signed in", fm.item("rd"), Icons.Filled.CloudDownload) { if (app.realDebrid.auth == null) nav.push(Route.RealDebridSignIn) else nav.push(Route.Downloads) } }
        item { SettingRow("Movie info (TMDB)", if (s.tmdbEnabled) "On" else "Off · add your free TMDB key for posters and summaries", fm.item("tmdb"), Icons.Filled.Movie) { nav.push(Route.TmdbSettings) } }
                        }
                        SettingsSection.SPORTS -> {
        item { SettingRow("Sports Categories", "${s.sports.categories.size} selected · choose which sports groups appear", fm.item("sports"), Icons.Filled.Schedule) { nav.push(Route.SportsSettings) } }
                        }
                        SettingsSection.RECORDINGS -> {
        item { SettingRow("Recording", "${s.recorder.padding.summary} · ${s.recorder.maxSimultaneousStreams} at once · saves to ${app.destinations.describe(s.recorder.defaultDestination)}", fm.item("rec"), Icons.Filled.FiberManualRecord) { nav.push(Route.RecordingSettings) } }
        item { SettingRow("iPhone recorder pairing", if (s.recorderApiEnabled) "On · port ${RecorderApi.PORT}" else "Off · let the Sable iPhone app schedule recordings on this Shield", fm.item("api"), Icons.Filled.PhoneIphone) { nav.push(Route.RecorderApiSettings) } }

                            item { SettingRow("Downloads", "View downloads") { nav.push(Route.Downloads) } }
                        }
                        SettingsSection.ABOUT -> {
        item { Image(painterResource(R.drawable.sable_logo), "Sable Sports", Modifier.width(230.dp).height(105.dp)) }
        item { Text("Sable Sports for Android TV ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge) }
        item { Text("This product uses the TMDB API but is not endorsed or certified by TMDB.", color = LocalAppColors.current.muted) }
                        }
        }
    }
    if (audioSyncOpen) AudioSyncDialog(
        s.audioSyncMs,
        onUpdate = { transform -> app.settings.update { it.copy(audioSyncMs = transform(it.audioSyncMs)) } },
        onDismiss = { audioSyncOpen = false; runCatching { audioSyncRow.requestFocus() } },
    )
    if (languagesOpen) com.aaron.nasmoviestv.ui.catalog.AudioSubsDialog { languagesOpen = false }
}

// ---- NAS / SMB source ------------------------------------------------------------------------------------------

@Composable
fun EditSourceScreen(id: String?) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val existing = app.settings.value.sources.firstOrNull { it.id == id }
    var name by remember { mutableStateOf(existing?.name ?: "My Cloud NAS") }
    var host by remember { mutableStateOf(existing?.host ?: "") }
    var share by remember { mutableStateOf(existing?.share ?: "Public") }
    var user by remember { mutableStateOf(existing?.username ?: "") }
    var pass by remember { mutableStateOf(existing?.let { app.secure.get(SecureStore.smbPassword(it.id)) } ?: "") }
    var domain by remember { mutableStateOf(existing?.domain ?: "") }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }
    val folders = remember { mutableStateListOf<LibraryFolder>().apply { addAll(existing?.folders ?: SmbSource.defaultFolders()) } }
    var newFolder by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf<String?>(null) }
    val f = firstFocus()

    fun build(): SmbSource {
        val (h, sh, folder) = SmbSource.parseAddress(host)
        val s = SmbSource(existing?.id ?: UUID.randomUUID().toString(), name.ifBlank { h }, h, (sh ?: share).trim().trim('/'), user.trim(), domain.trim(), folders.toList(), enabled)
        if (folder != null && folders.none { NasPath.normalize(it.path) == NasPath.normalize(folder) }) folders.add(LibraryFolder(folder, FolderRole.MOVIES))
        return s.copy(folders = folders.toList())
    }

    SettingsPage(if (existing == null) "Add NAS / SMB source" else "Edit ${existing.name}", "Your WD My Cloud's \"Public\" share works with no user name (guest). Use the NAS IP address, e.g. 192.168.1.20.") {
        item { TvTextField(name, { name = it }, "Name", Modifier.fillMaxWidth(0.6f), focusRequester = f) }
        item { TvTextField(host, { host = it }, "NAS address (IP, name, or smb://host/share)", Modifier.fillMaxWidth(0.6f), keyboard = KeyboardType.Uri, placeholder = "192.168.1.20") }
        item { TvTextField(share, { share = it }, "Share", Modifier.fillMaxWidth(0.6f)) }
        item { TvTextField(user, { user = it }, "User name (blank = guest)", Modifier.fillMaxWidth(0.6f)) }
        item { TvTextField(pass, { pass = it }, "Password", Modifier.fillMaxWidth(0.6f), password = true) }
        item { TvTextField(domain, { domain = it }, "Domain / workgroup (usually blank)", Modifier.fillMaxWidth(0.6f)) }
        item { ToggleRow("Use this source", enabled) { enabled = it } }
        item { SectionTitle("Folders (press OK to change what each holds)") }
        itemsIndexed(folders) { i, fo ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingRow(fo.path, fo.role.label, Modifier.weight(1f)) { folders[i] = fo.copy(role = FolderRole.entries[(fo.role.ordinal + 1) % FolderRole.entries.size]) }
                PillButton("Remove", { folders.removeAt(i) })
            }
        }
        item {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvTextField(newFolder, { newFolder = it }, "Add folder (path on the share)", Modifier.width(380.dp), placeholder = "/Kids Movies")
                PillButton("Add", { if (newFolder.isNotBlank()) { folders.add(LibraryFolder(NasPath.normalize(newFolder), FolderRole.MOVIES)); newFolder = "" } }, icon = Icons.Filled.Add)
                PillButton("Detect folders", {
                    testing = "Looking at the share…"
                    scope.launch {
                        testing = try {
                            val entries = SmbClient(build(), pass).list("/")
                            val suggested = com.aaron.nasmoviestv.core.LibraryFolders.suggest(entries.filter { it.isDirectory }.map { it.name })
                            var added = 0
                            for (sug in suggested) if (folders.none { NasPath.normalize(it.path) == sug.path }) { folders.add(sug); added++ }
                            "Found ${suggested.size} folders, added $added. Press OK on a folder to change its role (Mixed = decide per file, Ignore = skip)."
                        } catch (e: Exception) { "✗ " + (e.message ?: "Failed") }
                    }
                })
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 12.dp)) {
                PillButton("Test connection", {
                    testing = "Testing…"
                    scope.launch {
                        val src = build()
                        testing = try {
                            val client = SmbClient(src, pass)
                            val msg = client.testConnection()
                            val missing = src.folders.filter { fo -> runCatching { withContext(Dispatchers.IO) { client.exists(fo.path) } }.getOrDefault(false).not() }
                            msg + if (missing.isNotEmpty()) "\nNot found: " + missing.joinToString { it.path } else "\nAll folders found."
                        } catch (e: Exception) { "✗ " + (e.message ?: "Failed") }
                    }
                })
                PillButton("Save", {
                    if (host.isBlank()) { toast(ctx, "Enter the NAS address"); return@PillButton }
                    val src = build()
                    app.secure.set(SecureStore.smbPassword(src.id), pass.ifEmpty { null })
                    app.settings.update { s -> s.copy(sources = s.sources.filter { it.id != src.id } + src, onboardingComplete = true) }
                    app.library.refresh(); toast(ctx, "Saved. Scanning…"); nav.pop()
                }, primary = true)
                if (existing != null) PillButton("Delete", {
                    app.settings.update { s -> s.copy(sources = s.sources.filter { it.id != existing.id }) }
                    app.secure.set(SecureStore.smbPassword(existing.id), null); app.library.refresh(); nav.pop()
                }, tint = c.record)
            }
        }
        testing?.let { t -> item { Text(t, style = MaterialTheme.typography.bodyLarge, color = if (t.startsWith("✗")) c.record else c.success) } }
    }
}

// ---- Playlists (Xtream primary, M3U) ----------------------------------------------------------------------------

@Composable
fun EditPlaylistScreen(id: String?) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val existing = app.settings.value.playlists.firstOrNull { it.id == id }
    val sec = existing?.let { app.liveTv.secrets(it.id) } ?: PlaylistSecrets()
    var kind by remember { mutableStateOf(existing?.kind ?: PlaylistSource.Kind.XTREAM) }
    var name by remember { mutableStateOf(existing?.name ?: "My TV") }
    var server by remember { mutableStateOf(existing?.xtreamServer ?: "") }
    var user by remember { mutableStateOf(existing?.xtreamUsername ?: "") }
    var pass by remember { mutableStateOf(sec.xtreamPassword ?: "") }
    var m3u by remember { mutableStateOf(sec.m3uURL ?: "") }
    var epg by remember { mutableStateOf(sec.epgURLs.joinToString(" ")) }
    var ua by remember { mutableStateOf(existing?.userAgent ?: "") }
    var headerEpg by remember { mutableStateOf(existing?.useHeaderEPG ?: true) }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }
    var allowInsecure by remember { mutableStateOf(existing?.allowInsecureConnection ?: false) }
    var result by remember { mutableStateOf<String?>(null) }
    val f = firstFocus()

    SettingsPage(if (existing == null) "Add Live TV" else "Edit ${existing.name}", "Your IPTV provider gives you either an Xtream Codes login (server, user name, password) or an M3U link.") {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (k in listOf(PlaylistSource.Kind.XTREAM, PlaylistSource.Kind.M3U_URL)) PillButton(k.label, { kind = k }, if (k == PlaylistSource.Kind.XTREAM) Modifier.focusRequester(f) else Modifier, primary = kind == k)
            }
        }
        item { TvTextField(name, { name = it }, "Name", Modifier.fillMaxWidth(0.6f)) }
        if (kind == PlaylistSource.Kind.XTREAM) {
            item { TvTextField(server, { server = it }, "Server (e.g. https://line.example.com)", Modifier.fillMaxWidth(0.7f), keyboard = KeyboardType.Uri) }
            item { TvTextField(user, { user = it }, "User name", Modifier.fillMaxWidth(0.6f)) }
            item { TvTextField(pass, { pass = it }, "Password", Modifier.fillMaxWidth(0.6f), password = true) }
        } else {
            item { TvTextField(m3u, { m3u = it }, "M3U playlist link", Modifier.fillMaxWidth(0.8f), keyboard = KeyboardType.Uri) }
            item { ToggleRow("Use the guide link inside the playlist", headerEpg, "url-tvg / x-tvg-url in the #EXTM3U line") { headerEpg = it } }
        }
        item { TvTextField(epg, { epg = it }, "Extra XMLTV guide links (optional, separate with spaces)", Modifier.fillMaxWidth(0.8f), keyboard = KeyboardType.Uri) }
        item { TvTextField(ua, { ua = it }, "User agent (optional, only if your provider requires one)", Modifier.fillMaxWidth(0.6f)) }
        item { ToggleRow("Legacy connection compatibility", allowInsecure,
            "Allow unverified TLS or HTTP fallback on this provider's host. Enable only if you trust a provider that cannot connect securely.") { allowInsecure = it } }
        item { ToggleRow("Use this playlist", enabled) { enabled = it } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 12.dp)) {
                if (kind == PlaylistSource.Kind.XTREAM) PillButton("Test login", {
                    result = "Signing in…"
                    scope.launch { result = try { val (msg, base) = app.liveTv.testXtream(server, user, pass, ua, allowInsecure); server = base; "✓ $msg · $base" } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "✗ " + (e.message ?: "Failed") } }
                })
                PillButton("Save", {
                    if (kind == PlaylistSource.Kind.XTREAM && (server.isBlank() || user.isBlank() || pass.isBlank())) { toast(ctx, "Fill in server, user name and password"); return@PillButton }
                    if (kind == PlaylistSource.Kind.M3U_URL && m3u.isBlank()) { toast(ctx, "Enter the M3U link"); return@PillButton }
                    scope.launch {
                    if (kind == PlaylistSource.Kind.XTREAM) {
                        result = "Signing in…"
                        try { val (msg, base) = app.liveTv.testXtream(server, user, pass, ua, allowInsecure); server = base; result = "✓ $msg" }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { result = "✗ " + (e.message ?: "Failed"); toast(ctx, "Login failed. Check the server or enable compatibility for a trusted legacy provider."); return@launch }
                    }
                    val src = PlaylistSource(existing?.id ?: UUID.randomUUID().toString(), name.ifBlank { "Live TV" }, kind,
                        xtreamServer = server.trim().takeIf { kind == PlaylistSource.Kind.XTREAM }, xtreamUsername = user.trim().takeIf { kind == PlaylistSource.Kind.XTREAM },
                        useHeaderEPG = headerEpg, enabled = enabled, userAgent = ua.trim().ifEmpty { null }, allowInsecureConnection = allowInsecure)
                    val secrets = PlaylistSecrets(m3uURL = m3u.trim().takeIf { kind == PlaylistSource.Kind.M3U_URL }, xtreamPassword = pass.trim().takeIf { kind == PlaylistSource.Kind.XTREAM },
                        epgURLs = epg.split(Regex("\\s+")).map { it.trim() }.filter { it.startsWith("http") })
                    app.liveTv.savePlaylist(src, secrets)
                    if (result?.startsWith("✗") != true) { toast(ctx, "Saved. Loading channels and guide…"); nav.pop() }
                    }
                }, primary = true)
                if (existing != null) PillButton("Delete", { app.liveTv.removePlaylist(existing.id); nav.pop() }, tint = c.record)
            }
        }
        result?.let { r -> item { Text(r, style = MaterialTheme.typography.bodyLarge, color = if (r.startsWith("✗")) c.record else c.success) } }
    }
}

@Composable
fun GuideCategoriesScreen() {
    val app = LocalApp.current
    val settings by app.settings.state.collectAsState()
    val channels by app.liveTv.channels.collectAsState()
    var search by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(setOf("United States")) }
    val groups = remember(channels) {
        channels.asSequence().map { it.group?.takeUnless(String::isBlank).orEmpty() }
            .filterNot { it == "★all" || it == "★fav" }
            .groupingBy { it }.eachCount().entries.sortedWith(ChannelCategories.order({ it.key }))
            .groupBy { ChannelCategories.region(it.key) }
            .entries.sortedWith(compareBy({ ChannelCategories.regionOrder(it.key) }, { it.key }))
    }
    val countries = remember(groups, search) {
        val query = search.trim()
        if (query.isBlank()) groups.map { it.key to it.value }
        else groups.mapNotNull { (region, rows) ->
            val matches = if (region.contains(query, ignoreCase = true) ||
                (region == "United States" && query.equals("USA", ignoreCase = true))) rows
            else rows.filter { it.key.contains(query, ignoreCase = true) }
            if (matches.isEmpty()) null else region to matches
        }
    }
    val first = firstFocus()
    fun setVisible(ids: Set<String>, show: Boolean) {
        app.settings.update {
            it.copy(hiddenGuideCategoryIds = if (show) it.hiddenGuideCategoryIds - ids else it.hiddenGuideCategoryIds + ids,
                shownEnglishCategoryIds = if (show && it.englishLiveCategoriesOnly) it.shownEnglishCategoryIds + ids
                    else if (show) it.shownEnglishCategoryIds else it.shownEnglishCategoryIds - ids)
        }
    }
    SettingsPage("Channel categories", "Applies to Live TV and Sports. Nothing is removed from your playlist.") {
        item {
            SettingRow(
                if (settings.englishLiveCategoriesOnly) "English only: On" else "English only: Off",
                "Uses provider labels; show any missing category below", Modifier.focusRequester(first),
            ) { app.settings.update { it.copy(englishLiveCategoriesOnly = !it.englishLiveCategoriesOnly) } }
        }
        item { TvTextField(search, { search = it }, "Find categories", placeholder = "e.g. USA, ESPN, or 24/7") }
        item {
            SettingRow("Reset category filters", "Turn off English only and show all categories") {
                app.settings.update { it.copy(hiddenGuideCategoryIds = emptySet(), shownEnglishCategoryIds = emptySet(), englishLiveCategoriesOnly = false) }
            }
        }
        if (countries.isEmpty()) item {
            Text(if (groups.isEmpty()) "No categories loaded yet." else "No categories match your search.", color = LocalAppColors.current.muted)
        }
        countries.forEach { (country, categories) ->
            val open = search.isNotBlank() || country in expanded
            val ids = categories.mapTo(mutableSetOf()) { it.key }
            fun visible(group: String) = ChannelCategories.visible(group, settings.englishLiveCategoriesOnly,
                settings.shownEnglishCategoryIds, settings.hiddenGuideCategoryIds)
            val shown = ids.count(::visible)
            val label = if (country == "United States") "United States (USA)" else country
            item(key = "country:$country") {
                SettingRow(label, "$shown of ${ids.size} shown · " + if (open) "Expanded" else "OK to expand") {
                    if (search.isBlank()) expanded = if (open) expanded - country else expanded + country
                }
            }
            if (open) {
                if (shown < ids.size) item(key = "show:$country") { SettingRow("Show all · $label", "${ids.size} listed categories") { setVisible(ids, true) } }
                if (shown > 0) item(key = "hide:$country") { SettingRow("Hide all · $label", "${ids.size} listed categories") { setVisible(ids, false) } }
                items(categories, key = { "group:" + it.key }) { (group, count) ->
                    val on = visible(group)
                    SettingRow(group.ifBlank { "Uncategorized channels" }, "$count channels · " + if (on) "Shown · OK to hide" else "Hidden · OK to show") {
                        setVisible(setOf(group), !on)
                    }
                }
            }
        }
    }
}

@Composable
fun GuideSourcesScreen() {
    val app = LocalApp.current
    val c = LocalAppColors.current
    val s by app.settings.state.collectAsState()
    val status by app.liveTv.status.collectAsState()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val f = firstFocus()
    fun addGuide(label: String, link: String, clearFields: Boolean = false) {
        if (saving) return
        val clean = link.trim()
        val uri = runCatching { java.net.URI(clean) }.getOrNull()
        if (uri?.scheme?.lowercase() !in setOf("http", "https") || uri?.host.isNullOrBlank()) {
            notice = "Enter a valid HTTP or HTTPS XMLTV link."
            return
        }
        saving = true
        notice = "Saving guide…"
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { app.liveTv.saveGuideSource(label.trim(), clean) }.isSuccess
            }
            saving = false
            notice = if (saved) "Guide saved. Check its status below." else "Couldn’t save this guide. Your existing guides are unchanged."
            if (saved && clearFields) {
                name = ""
                url = ""
            }
        }
    }
    SettingsPage("EPG Manager", "Provider listings take priority. Optional XMLTV guides fill gaps. Select a guide to enable or disable it.") {
        item { SettingRow("Extend US listings", "Add national and local US schedules. Keeps your provider and existing guides.") {
            if (!saving) {
                saving = true
                notice = "Adding US schedules…"
                scope.launch {
                    val saved = withContext(Dispatchers.IO) { runCatching { app.liveTv.addRecommendedUsGuides() }.isSuccess }
                    saving = false
                    notice = if (saved) "US guides added. Listings will fill in as matches are found." else "Could not add the US guides."
                }
            }
        } }
        item { SettingRow("Guide duration", "${s.guideDays} days · OK to change", Modifier.focusRequester(f)) {
            val days = com.aaron.nasmoviestv.core.livetv.GuideCatalog.durations
            app.settings.update { it.copy(guideDays = days[(days.indexOf(it.guideDays) + 1).mod(days.size)]) }
        } }
        item { SettingRow("Smart channel matching", if (s.smartGuideMatching) "On · IDs and channel names" else "Off · IDs only") {
            app.settings.update { it.copy(smartGuideMatching = !it.smartGuideMatching) }; app.liveTv.applySmartGuideMatching()
        } }
        item {
            notice?.let { Text(it, color = c.muted) }
            if (status.busy) Text(status.message ?: "Refreshing guide…", color = c.muted)
            else if (status.error != null) Text("Some listings could not be refreshed. Cached listings are kept.", color = c.record)
        }
        items(com.aaron.nasmoviestv.core.livetv.GuideCatalog.feeds, key = { it.second }) { (label, link) ->
            SettingRow("Add $label", "OK to add as a supplemental guide") { addGuide(label, link) }
        }
        item { Text("EPGTalk (epgtalk.com), with TVmaze (CC BY-SA). Personal, authorized use only; no affiliation. Public feeds refresh at most twice daily. Schedules Direct requires an authorized XMLTV export from a paid account.", color = c.dim) }
        items(s.guideSources, key = { it.id }) { g ->
            Column {
                SettingRow(g.name, if (g.enabled) "Enabled · OK to disable" else "Disabled · OK to enable") { app.liveTv.toggleGuideSource(g.id) }
                PillButton("Remove ${g.name}", { app.liveTv.removeGuideSource(g.id) })
            }
        }
        item { TvTextField(name, { name = it }, "Name", Modifier.fillMaxWidth(0.5f)) }
        item { TvTextField(url, { url = it }, "XMLTV link", Modifier.fillMaxWidth(0.8f), keyboard = KeyboardType.Uri, placeholder = "https://example.com/guide.xml.gz") }
        item {
            PillButton("Add guide", {
                addGuide(name, url, clearFields = true)
            }, icon = Icons.Filled.Add, primary = true)
        }
        item { Text("The guide refreshes in the background; the Live TV screen shows progress.", color = c.dim) }
    }
}

// ---- Recording ------------------------------------------------------------------------------------------------------

@Composable
fun RecordingSettingsScreen() {
    val app = LocalApp.current
    val s by app.settings.state.collectAsState()
    val rs = s.recorder
    var picking by remember { mutableStateOf<String?>(null) }
    val f = firstFocus()
    val pads = listOf(0.0, 60.0, 120.0, 300.0, 600.0, 900.0, 1800.0)
    fun nextPad(v: Double) = pads[(pads.indexOfFirst { it >= v } + 1).mod(pads.size)]
    val pairScope = rememberCoroutineScope()
    val pairContext = LocalContext.current
    var editingServer by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val serverSaved = s.playlists.any { it.id == "sable-home-v1" }
    SettingsPage("Recording & downloads", "Use a paired server for one-time guide recordings or record directly on the Shield.") {
        item { SettingRow("Pair home server", if (serverSaved) "Paired · Edit" else "Get a code from the server dashboard") { editingServer = !editingServer } }
        if (editingServer) {
            item { TvTextField(address, { address = it }, "Server IP and port", placeholder = "192.168.1.20:8791") }
            item { TvTextField(pin, { pin = it.filter { ch -> ch.isDigit() }.take(6) }, "Six-digit code", password = true) }
            item { PillButton(if (busy) "Connecting…" else "Pair and load channels", {
                if (!busy) {
                    busy = true
                    val host = address.trim()
                    val code = pin
                    pairScope.launch {
                        try {
                            val link = withContext(Dispatchers.IO) {
                                require(code.length == 6 && host.matches(Regex("[0-9.]+(:[0-9]{1,5})?")))
                                val base = "http://" + (if (':' in host) host else "$host:8791")
                                val client = okhttp3.OkHttpClient.Builder().followRedirects(false).build()
                                val payload = org.json.JSONObject().put("code", code).toString()
                                val request = okhttp3.Request.Builder().url("$base/pair")
                                    .post(payload.toRequestBody("application/json".toMediaType())).build()
                                client.newCall(request).execute().use { response ->
                                    check(response.isSuccessful)
                                    val key = org.json.JSONObject(response.body!!.string()).getString("token")
                                    require(key.matches(Regex("[a-zA-Z0-9_-]{32,}")))
                                    "$base/sable-v1/$key/channels.m3u"
                                }
                            }
                            app.liveTv.savePlaylist(PlaylistSource("sable-home-v1", "Sable Home", PlaylistSource.Kind.M3U_URL), PlaylistSecrets(m3uURL = link))
                            editingServer = false
                            pin = ""
                            toast(pairContext, "Paired · Loading Sable Home channels")
                        } catch (e: Exception) {
                            toast(pairContext, "Check the server address and get a fresh pairing code.")
                        } finally { busy = false }
                    }
                }
            }) }
        }
        item { SectionTitle("Recording Location") }
        run {
            val drives = app.destinations.drives()
            val internal = drives.firstOrNull { !it.removable }
            val usb = drives.firstOrNull { it.removable }
            val nas = s.sources.firstOrNull()
            val cur = rs.defaultDestination
            fun mark(on: Boolean) = if (on) "●  " else "○  "
            item { SettingRow(mark(cur?.filePath != null && cur.filePath == internal?.path) + "Shield internal storage (default)", internal?.let { "${it.path} · ${it.freeBytes / 1_073_741_824} GB free" } ?: "Unavailable", f.let { Modifier.focusRequester(it) }) {
                internal?.let { d -> app.settings.update { it.copy(recorder = it.recorder.copy(defaultDestination = com.aaron.nasmoviestv.core.recording.SavedDestination(com.aaron.nasmoviestv.core.recording.SavedDestination.Kind.SHIELD_DRIVE, filePath = d.path, label = "Shield internal storage"))) } }
            } }
            item { SettingRow(mark(usb != null && cur?.filePath == usb.path) + "USB drive", usb?.let { "${it.label} · ${it.freeBytes / 1_073_741_824} GB free" } ?: "No USB drive plugged in") {
                usb?.let { d -> app.settings.update { it.copy(recorder = it.recorder.copy(defaultDestination = com.aaron.nasmoviestv.core.recording.SavedDestination(com.aaron.nasmoviestv.core.recording.SavedDestination.Kind.SHIELD_DRIVE, filePath = d.path, label = "USB drive · ${d.label}"))) } }
            } }
            item { SettingRow(mark(cur?.kind == com.aaron.nasmoviestv.core.recording.SavedDestination.Kind.NAS) + "NAS ${nas?.share ?: "Public"}${rs.nasFolder}", if (nas == null) "Add the NAS in Settings first" else "${nas.host} · ${nas.share}${rs.nasFolder}") {
                nas?.let { n -> app.settings.update { it.copy(recorder = it.recorder.copy(defaultDestination = com.aaron.nasmoviestv.core.recording.SavedDestination(com.aaron.nasmoviestv.core.recording.SavedDestination.Kind.NAS, sourceId = n.id, folder = rs.nasFolder, label = "NAS ${n.share}${rs.nasFolder}"))) } }
            } }
            item { Text("If a recording is interrupted (power cut, app stopped), the part already recorded is kept.", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.muted) }
        }
        item { SectionTitle("Options") }
        item { SettingRow("Start early", minutesLabel(rs.padding.before)) { app.recorder.updateSettings(rs.copy(padding = RecordingPadding(nextPad(rs.padding.before), rs.padding.after))) } }
        item { SettingRow("End late", minutesLabel(rs.padding.after)) { app.recorder.updateSettings(rs.copy(padding = RecordingPadding(rs.padding.before, nextPad(rs.padding.after)))) } }
        item { ToggleRow("Switch recording feeds", s.recordingBackupFeeds,
            "Shield DVR · Try matching feeds from the same playlist if a feed stops. Applies to new captures.") { enabled ->
            app.settings.update { it.copy(recordingBackupFeeds = enabled) }
        } }
        if (s.recordingBackupFeeds) item {
            ToggleRow("Preload a backup feed", s.recordingWarmStandby,
                "Uses one extra IPTV connection for direct TS. Allow for other viewers. Requires at least two streams.") { enabled ->
                app.settings.update { it.copy(recordingWarmStandby = enabled) }
            }
        }
        item { SettingRow("Streams at once", "${rs.maxSimultaneousStreams} (your IPTV plan's connection limit; used for conflict warnings)") { app.recorder.updateSettings(rs.copy(maxSimultaneousStreams = rs.maxSimultaneousStreams % 6 + 1)) } }
        item { SettingRow("Save recordings to", app.destinations.describe(rs.defaultDestination) + " · OK to change") { picking = "rec" } }
        if (rs.defaultDestination != null) item { SettingRow("Ask every time instead", "Show the destination picker for each recording") { app.settings.update { it.copy(recorder = it.recorder.copy(defaultDestination = null)) } } }
        item { SettingRow("Recordings from the iPhone go to", app.destinations.describe(rs.apiDestination ?: rs.defaultDestination).let { if (rs.apiDestination == null && rs.defaultDestination == null) "NAS ${rs.nasFolder} (default)" else it }) { picking = "api" } }
        item {
            val folders = listOf("/Recordings", "/Shared Television Series/Recordings", "/TV Recordings")
            SettingRow("NAS recordings folder", rs.nasFolder) { app.recorder.updateSettings(rs.copy(nasFolder = folders[(folders.indexOf(rs.nasFolder) + 1).mod(folders.size)])) }
        }
        item { SettingRow("Real-Debrid downloads go to", s.downloadDestination?.let { app.destinations.describe(it) } ?: "Ask every time") { picking = "dl" } }
        if (s.downloadDestination != null) item { SettingRow("Ask every time for downloads", null) { app.settings.update { it.copy(downloadDestination = null) } } }
    }
    picking?.let { which ->
        DestinationPickerDialog(if (which == "dl") DestinationPurpose.DOWNLOAD else DestinationPurpose.RECORDING, onPicked = { d, _ ->
            picking = null
            when (which) {
                "rec" -> app.settings.update { it.copy(recorder = it.recorder.copy(defaultDestination = d)) }
                "api" -> app.settings.update { it.copy(recorder = it.recorder.copy(apiDestination = d)) }
                else -> app.settings.update { it.copy(downloadDestination = d) }
            }
            app.library.rescanShield()
        }, onDismiss = { picking = null })
    }
}

// ---- iPhone pairing API ---------------------------------------------------------------------------------------------

private fun ipAddresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().map { it.hostAddress ?: "" }.filter { it.isNotEmpty() }
}.getOrDefault(emptyList())

@Composable
fun RecorderApiScreen() {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    val s by app.settings.state.collectAsState()
    val pairing = remember { RecorderService.pairing(ctx) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (isActive) { delay(5000); tick++ } }
    val code = remember(tick) { pairing.currentCode }
    val devices = remember(tick) { pairing.pairedDevices }
    val f = firstFocus()
    SettingsPage("iPhone recorder pairing", "Sable Remote • Connect both devices to Tailscale. Leave this enabled for remote access.") {
        item { Box(Modifier.focusRequester(f)) { ToggleRow("Allow the iPhone to schedule recordings here", s.recorderApiEnabled, "Uses the companion's HTTP protocol. Enable only on your trusted home network or encrypted VPN.") { on -> app.settings.update { it.copy(recorderApiEnabled = on) }; RecorderService.sync(app) } } }
        if (s.recorderApiEnabled) {
            item {
                Column(Modifier.padding(vertical = 12.dp)) {
                    Text("Open in Safari on your iPhone, then enter the code below", style = MaterialTheme.typography.bodyLarge, color = c.muted)
                    Text(ipAddresses().filter { it.startsWith("100.") && (it.split(".")[1].toIntOrNull() ?: 0) in 64..127 }.joinToString("  or  ") { "http://$it:${RecorderApi.PORT}/" }.ifEmpty { "Use the Shield’s Tailscale IP on port 8765" }, style = MaterialTheme.typography.headlineSmall, color = c.accent)
                    Text("Use the 100.x address from Tailscale. Remote access keeps the recorder active during standby.", style = MaterialTheme.typography.bodySmall, color = c.dim)
                    Spacer(Modifier.height(10.dp))
                    Text("Pairing code", style = MaterialTheme.typography.titleMedium, color = c.muted)
                    Text(code.chunked(3).joinToString(" "), style = MaterialTheme.typography.displayMedium)
                }
            }
            item { SettingRow("New pairing code", null) { pairing.regenerateCode(); tick++ } }
            item { SectionTitle("Paired devices") }
            if (devices.isEmpty()) item { Text("None yet", color = c.dim) }
            items(devices, key = { it.name + it.token.take(6) }) { d -> SettingRow(d.name, "Paired ${d.pairedAt.toString().take(10)} · OK to unpair") { pairing.unpair(d.name); tick++ } }
        }
    }
}

// ---- TMDB ---------------------------------------------------------------------------------------------------------

@Composable
fun TmdbSettingsScreen() {
    val app = LocalApp.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val s by app.settings.state.collectAsState()
    var key by remember { mutableStateOf(app.secure.get(SecureStore.TMDB_KEY) ?: "") }
    var result by remember { mutableStateOf<String?>(null) }
    val f = firstFocus()
    SettingsPage("Movie info (TMDB)", "Free key: themoviedb.org → Settings → API. Paste the API Key or the Read Access Token.") {
        item { TvTextField(key, { key = it.trim() }, "TMDB key", Modifier.fillMaxWidth(0.8f), focusRequester = f) }
        item { ToggleRow("Fetch posters and summaries", s.tmdbEnabled) { on -> app.settings.update { it.copy(tmdbEnabled = on) } } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Save & test", {
                    app.secure.set(SecureStore.TMDB_KEY, key.ifBlank { null })
                    if (key.isNotBlank()) app.settings.update { it.copy(tmdbEnabled = true) }
                    result = "Testing…"
                    scope.launch {
                        result = try { TmdbClient(key, app.http).searchMovie("The Matrix", 1999)?.let { "✓ Works (found ${it.title} ${it.year ?: ""})" } ?: "✗ No result" } catch (e: Exception) { "✗ ${e.message}" }
                        app.library.clearMeta()
                    }
                }, primary = true)
                PillButton("Reload all info", { scope.launch { app.library.clearMeta(); result = "Cleared. Info reloads as you browse." } })
            }
        }
        result?.let { r -> item { Text(r, color = if (r.startsWith("✗")) c.record else c.success) } }
        item { Text("This product uses the TMDB API but is not endorsed or certified by TMDB.", style = MaterialTheme.typography.bodySmall, color = c.dim) }
    }
}

// ---- Theme ------------------------------------------------------------------------------------------------------------

private val customColours = listOf(0xFF5B9BFF, 0xFF3FD0C9, 0xFF4CD38A, 0xFFB8C2CC, 0xFFFF9F43, 0xFFFF6B6B, 0xFFE93D82, 0xFFB58CFF, 0xFF8AB4FF, 0xFFFFFFFF)

@Composable
fun ThemeSettingsScreen() {
    val app = LocalApp.current
    val s by app.settings.state.collectAsState()
    val c = LocalAppColors.current
    val f = firstFocus()
    val presets = remember { listOf(ThemePreset.DEEP_BLUE) + ThemePreset.entries.filter { it != ThemePreset.DEEP_BLUE } }
    Box(Modifier.fillMaxSize().focusProperties { onExit = { cancelFocusChange() } }.focusGroup()) {
    SettingsPage("App Colors", "Choose a color palette for the whole app, including the Live TV guide. Changes apply immediately.") {
        itemsIndexed(presets, key = { _, p -> p.name }) { i, p ->
            TvCard({ app.settings.update { it.copy(themePreset = p, customAccent = null) } }, Modifier.fillMaxWidth().let { if (i == 0) it.focusRequester(f) else it }, focusedScale = 1.02f) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (col in listOf(p.bgTop, p.bgBottom, p.accent)) { Box(Modifier.size(26.dp).clip(CircleShape).background(Color(col)).border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape)); Spacer(Modifier.width(6.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Text(p.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (p == s.themePreset) Text("✓ Selected", color = c.focus, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        item { SectionTitle("Optional accent color") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(8.dp)) {
                items(customColours) { col ->
                    TvCard({ app.settings.update { it.copy(customAccent = col) } }, Modifier.size(56.dp), radius = 28.dp, focusedScale = 1.2f) {
                        Box(Modifier.fillMaxSize().padding(6.dp).clip(CircleShape).background(Color(col)), contentAlignment = Alignment.Center) {
                            if (s.customAccent == col) Text("✓", color = Color.Black, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
        if (s.customAccent != null) item { SettingRow("Use the preset's accent", null) { app.settings.update { it.copy(customAccent = null) } } }
    }
    }
}

// ---- Playback ------------------------------------------------------------------------------------------------------

@Composable
fun PlaybackSettingsScreen() {
    val app = LocalApp.current
    val s by app.settings.state.collectAsState()
    val f = firstFocus()
    var audioSyncOpen by remember { mutableStateOf(false) }
    val caching = listOf(1000, 2000, 3000, 5000, 8000)
    Box(Modifier.fillMaxSize().focusProperties { onExit = { cancelFocusChange() } }.focusGroup()) {
    SettingsPage("Playback", "Powered by VLC: MKV, MP4, AVI, TS recordings and live streams.") {
        item {
            SettingRow("Audio Sync", PlayerOptions.audioSyncLabel(s.audioSyncMs) + " · adjust when audio is early or late",
                Modifier.focusRequester(f)) { audioSyncOpen = true }
        }
        item { SettingRow("Network buffer", "${s.networkCachingMs / 1000.0} seconds · default tunes live TV faster; raise for stability") { app.settings.update { it.copy(networkCachingMs = caching[(caching.indexOf(it.networkCachingMs) + 1).mod(caching.size)]) } } }
        item { SettingRow("NAS playback", s.smbPlayback.label + " · VLC falls back automatically if direct fails") { app.settings.update { it.copy(smbPlayback = SmbPlayback.entries[(it.smbPlayback.ordinal + 1) % SmbPlayback.entries.size]) } } }
        item { SettingRow("Skip step", "${s.skipSeconds} seconds back · ${s.skipSeconds * 3} forward") { val o = listOf(5, 10, 15, 30); app.settings.update { it.copy(skipSeconds = o[(o.indexOf(it.skipSeconds) + 1).mod(o.size)]) } } }
        item { SettingRow("Guide channel column", "${s.guideChannelWidth} dp wide · press OK to change") { val o = listOf(200, 260, 320, 380); app.settings.update { it.copy(guideChannelWidth = o[(o.indexOf(it.guideChannelWidth) + 1).mod(o.size)]) } } }
        item { ToggleRow("Live preview in the guide", s.guidePreviewVideo, "Plays the highlighted channel (muted) in the guide's preview box. Uses one of your provider's streams.") { on -> app.settings.update { it.copy(guidePreviewVideo = on) } } }
    }
    }
    if (audioSyncOpen) AudioSyncDialog(
        s.audioSyncMs,
        onUpdate = { transform -> app.settings.update { it.copy(audioSyncMs = transform(it.audioSyncMs)) } },
        onDismiss = { audioSyncOpen = false; runCatching { f.requestFocus() } },
    )

}
