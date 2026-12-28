package com.aaron.nasmoviestv.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.core.stremio.AddonUrl
import com.aaron.nasmoviestv.core.stremio.BuiltInAddons
import com.aaron.nasmoviestv.ui.LocalApp
import com.aaron.nasmoviestv.ui.LocalNav
import com.aaron.nasmoviestv.ui.Route
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.SectionTitle
import com.aaron.nasmoviestv.ui.components.SettingRow
import com.aaron.nasmoviestv.ui.components.ToggleRow
import com.aaron.nasmoviestv.ui.components.TvTextField
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import kotlinx.coroutines.launch

/**
 * Settings → Sources: everything works out of the box (Cinemeta metadata + Torrentio through Real-Debrid);
 * optional links can replace the metadata source (e.g. AIOMetadata) or add another stream source. Typed on the TV.
 */
@Composable
fun SourceSettingsScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val s by app.settings.state.collectAsState()
    var metaLink by remember { mutableStateOf(s.metadataAddonUrl.orEmpty()) }
    var srcLink by remember { mutableStateOf(s.torrentAddonUrl.orEmpty()) }
    var rdKey by remember { mutableStateOf(app.catalog.rdApiToken.orEmpty()) }
    var metaMsg by remember { mutableStateOf<String?>(null) }
    var srcMsg by remember { mutableStateOf<String?>(null) }

    suspend fun test(link: String): String = runCatching {
        val (base, q) = AddonUrl.parse(link)
        val (name, res) = app.catalog.stremio.manifestName(base, q)
        "✓ $name · ${res.joinToString(", ")}"
    }.getOrElse { "✗ ${it.message}" }

    SettingsPage("Sources", "Built in — nothing to paste. Optional links below can change or add sources.") {
        item { SectionTitle("Real-Debrid") }
        item {
            SettingRow("Real-Debrid account", if (app.catalog.rdSignedIn) "Signed in · torrent sources play through your account" else "Not signed in · sign in to play torrent sources", icon = Icons.Filled.CloudDownload) {
                nav.push(if (app.catalog.rdSignedIn) Route.Downloads else Route.RealDebridSignIn)
            }
        }
        item { SectionTitle("Movie & TV info") }
        item { Text("Now using: ${if (s.metadataAddonUrl.isNullOrBlank()) "Cinemeta (built in, ${BuiltInAddons.METADATA})" else s.metadataAddonUrl}", color = c.muted) }
        item {
            TvTextField(metaLink, { metaLink = it }, "Optional metadata link (e.g. your AIOMetadata manifest link)", Modifier.fillMaxWidth(), placeholder = "https://…/manifest.json")
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Test", { scope.launch { metaMsg = "Testing…"; metaMsg = test(metaLink) } })
                PillButton("Save", { app.settings.update { it.copy(metadataAddonUrl = metaLink.trim().ifEmpty { null }) }; metaMsg = "Saved" }, primary = true)
                PillButton("Use built-in", { metaLink = ""; app.settings.update { it.copy(metadataAddonUrl = null) }; metaMsg = "Using Cinemeta" })
            }
            metaMsg?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.muted) }
        }
        item { SectionTitle("Stream sources") }
        item { ToggleRow("Built-in torrent source (Torrentio)", s.builtInTorrentsEnabled, "Torrents are played through your Real-Debrid account; RD-cached ones are listed first") { v -> app.settings.update { it.copy(builtInTorrentsEnabled = v) } } }
        item { TvTextField(srcLink, { srcLink = it }, "Optional extra source link (Stremio add-on manifest)", Modifier.fillMaxWidth(), placeholder = "https://…/manifest.json") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Test", { scope.launch { srcMsg = "Testing…"; srcMsg = test(srcLink) } })
                PillButton("Save", { app.settings.update { it.copy(torrentAddonUrl = srcLink.trim().ifEmpty { null }) }; srcMsg = "Saved" }, primary = true)
                PillButton("Remove", { srcLink = ""; app.settings.update { it.copy(torrentAddonUrl = null) }; srcMsg = "Removed" })
            }
            srcMsg?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.muted) }
        }
        item { TvTextField(rdKey, { rdKey = it }, "Optional Real-Debrid API token (real-debrid.com/apitoken) for ⚡ instant marks", Modifier.fillMaxWidth(), password = true) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Save token", { app.catalog.rdApiToken = rdKey; srcMsg = if (rdKey.isBlank()) "Token removed" else "Token saved" }, primary = true)
            }
        }
    }
}
