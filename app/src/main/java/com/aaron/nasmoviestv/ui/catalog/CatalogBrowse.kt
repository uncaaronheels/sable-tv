package com.aaron.nasmoviestv.ui.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.aaron.nasmoviestv.core.LibraryItem
import com.aaron.nasmoviestv.core.TvShow
import com.aaron.nasmoviestv.core.livetv.VodMovie
import com.aaron.nasmoviestv.core.livetv.VodSeries
import com.aaron.nasmoviestv.core.stremio.StremioMeta
import com.aaron.nasmoviestv.data.CatalogBrowsePrefs
import com.aaron.nasmoviestv.data.CatalogSort
import com.aaron.nasmoviestv.data.CatalogSource
import com.aaron.nasmoviestv.data.WatchFilter
import com.aaron.nasmoviestv.data.db.ResumeEntity
import com.aaron.nasmoviestv.repo.LibraryRepository
import com.aaron.nasmoviestv.ui.components.AppDialog
import com.aaron.nasmoviestv.ui.components.PillButton
import com.aaron.nasmoviestv.ui.components.TvTextField
import com.aaron.nasmoviestv.ui.theme.LocalAppColors
import androidx.compose.ui.text.input.KeyboardType

data class BrowseEntry(
    val key: String,
    val title: String,
    val image: String?,
    val year: Int?,
    val rating: Double?,
    val genres: List<String>,
    val added: Long,
    val source: CatalogSource,
    val resumeId: String?,
    val meta: StremioMeta? = null,
    val nasMovie: LibraryItem? = null,
    val nasShow: TvShow? = null,
    val vodMovie: VodMovie? = null,
    val vodSeries: VodSeries? = null,
    val studioTags: List<String> = emptyList(),
    val christmas: Boolean = false,
    val multipleCopies: Boolean = false,
)

object CatalogBrowse {
    val genres = listOf(
        "Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama",
        "Family", "Fantasy", "History", "Horror", "Music", "Mystery", "Romance", "Sci-Fi",
        "Thriller", "War", "Western",
    )
    val studios = listOf("Disney", "Pixar", "Marvel", "Star Wars", "DC")
    val decades = listOf(2020, 2010, 2000, 1990, 1980, 1970, 1960, 1950)

    fun watchOf(id: String?, resume: Map<String, ResumeEntity>): WatchFilter {
        if (id == null) return WatchFilter.UNWATCHED
        val r = resume[id] ?: return WatchFilter.UNWATCHED
        return when {
            LibraryRepository.shouldOffer(r) -> WatchFilter.IN_PROGRESS
            r.duration > 0 && r.position / r.duration >= 0.9 -> WatchFilter.WATCHED
            r.position > 0 -> WatchFilter.IN_PROGRESS
            else -> WatchFilter.UNWATCHED
        }
    }

    fun filterAndSort(entries: List<BrowseEntry>, prefs: CatalogBrowsePrefs, resume: Map<String, ResumeEntity>, movies: Boolean = false, checkActive: () -> Unit = {}): List<BrowseEntry> {
        val requestedGenres = prefs.genres.map { it.lowercase() }
        // Do not continue building large result sets after another filter/sort supersedes this one.
        var visited = 0
        val eligible = entries.filter { e ->
            if (++visited % 256 == 0) checkActive()
            if (prefs.christmas && !e.christmas) return@filter false
            if (prefs.studios.isNotEmpty() && prefs.studios.none { it in e.studioTags }) return@filter false
            if (prefs.sources.isNotEmpty() && e.source !in prefs.sources) return@filter false
            if (prefs.genres.isNotEmpty()) {
                val have = e.genres.map { it.lowercase() }
                if (requestedGenres.none { genre -> genre in have || have.any { it.contains(genre) } }) return@filter false
            }
            if (prefs.decades.isNotEmpty()) {
                val y = e.year ?: return@filter false
                if (prefs.decades.none { y in it until it + 10 }) return@filter false
            }
            if (prefs.yearFrom != null && (e.year == null || e.year < prefs.yearFrom!!)) return@filter false
            if (prefs.yearTo != null && (e.year == null || e.year > prefs.yearTo!!)) return@filter false
            if (prefs.watch != WatchFilter.ALL && watchOf(e.resumeId, resume) != prefs.watch) return@filter false
            true
        }
        val filtered = if (movies) MovieCards.collapse(eligible) else eligible
        var compared = 0
        val titleKeys = if (prefs.sort in setOf(CatalogSort.FEATURED, CatalogSort.TITLE_AZ, CatalogSort.TITLE_ZA))
            filtered.associate { it.key to it.title.lowercase() } else emptyMap()
        val comparator = when (prefs.sort) {
            CatalogSort.FEATURED, CatalogSort.TITLE_AZ -> compareBy<BrowseEntry> { titleKeys[it.key] }
            CatalogSort.TITLE_ZA -> compareByDescending<BrowseEntry> { titleKeys[it.key] }
            CatalogSort.RECENT -> compareByDescending<BrowseEntry> { it.added }
            CatalogSort.YEAR_NEW -> compareByDescending<BrowseEntry> { it.year ?: Int.MIN_VALUE }
            CatalogSort.YEAR_OLD -> compareBy<BrowseEntry> { it.year ?: Int.MAX_VALUE }
            CatalogSort.RATING -> compareByDescending<BrowseEntry> { it.rating ?: 0.0 }
        }
        return filtered.sortedWith { a, b ->
            if (++compared % 2048 == 0) checkActive()
            comparator.compare(a, b)
        }
    }
}

@Composable
fun CatalogSortDialog(current: CatalogSort, onPick: (CatalogSort) -> Unit, onDismiss: () -> Unit) {
    AppDialog(onDismiss, "Sort", width = 560.dp) {
        CatalogSort.entries.forEach { opt ->
            PillButton(
                if (opt == current) "✓  ${opt.label}" else opt.label,
                { onPick(opt); onDismiss() },
                Modifier.fillMaxWidth(),
                icon = if (opt == current) Icons.Filled.Check else null,
                primary = opt == current,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CatalogFilterDialog(prefs: CatalogBrowsePrefs, onChange: (CatalogBrowsePrefs) -> Unit, onDismiss: () -> Unit) {
    val c = LocalAppColors.current
    var yearFrom by remember { mutableStateOf(prefs.yearFrom?.toString().orEmpty()) }
    var yearTo by remember { mutableStateOf(prefs.yearTo?.toString().orEmpty()) }
    fun years(p: CatalogBrowsePrefs) = p.copy(yearFrom = yearFrom.takeIf { it.length == 4 }?.toIntOrNull(), yearTo = yearTo.takeIf { it.length == 4 }?.toIntOrNull())
    AppDialog(onDismiss, "Filter", width = 820.dp) {
        LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text("Genre", style = MaterialTheme.typography.titleSmall, color = c.muted) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CatalogBrowse.genres.forEach { g ->
                        val on = g in prefs.genres
                        PillButton(g, { onChange(prefs.copy(genres = if (on) prefs.genres - g else prefs.genres + g)) }, primary = on)
                    }
                }
            }
            item { Text("Themes", style = MaterialTheme.typography.titleSmall, color = c.muted) }
            item { PillButton("Christmas", { onChange(prefs.copy(christmas = !prefs.christmas)) }, primary = prefs.christmas) }
            item { Text("Studios & Franchises", style = MaterialTheme.typography.titleSmall, color = c.muted) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CatalogBrowse.studios.forEach { studio ->
                        val on = studio in prefs.studios
                        PillButton(studio, { onChange(prefs.copy(studios = if (on) prefs.studios - studio else prefs.studios + studio)) }, primary = on)
                    }
                }
            }
            item { Text("Decade", style = MaterialTheme.typography.titleSmall, color = c.muted) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CatalogBrowse.decades.forEach { d ->
                        val on = d in prefs.decades
                        PillButton("${d}s", { onChange(prefs.copy(decades = if (on) prefs.decades - d else prefs.decades + d)) }, primary = on)
                    }
                }
            }
            item { Text("Year range", style = MaterialTheme.typography.titleSmall, color = c.muted) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvTextField(yearFrom, { yearFrom = it.filter { ch -> ch.isDigit() }.take(4); onChange(years(prefs)) }, "From", Modifier.weight(1f), keyboard = KeyboardType.Number, placeholder = "e.g. 1990")
                    TvTextField(yearTo, { yearTo = it.filter { ch -> ch.isDigit() }.take(4); onChange(years(prefs)) }, "To", Modifier.weight(1f), keyboard = KeyboardType.Number, placeholder = "e.g. 2024")
                }
            }
            item { Text("Watch status", style = MaterialTheme.typography.titleSmall, color = c.muted) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WatchFilter.entries.forEach { w ->
                        PillButton(w.label, { onChange(prefs.copy(watch = w)) }, primary = prefs.watch == w)
                    }
                }
            }
            item { Text("Source", style = MaterialTheme.typography.titleSmall, color = c.muted) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CatalogSource.entries.forEach { src ->
                        val on = src in prefs.sources
                        PillButton(src.label, { onChange(prefs.copy(sources = if (on) prefs.sources - src else prefs.sources + src)) }, primary = on)
                    }
                }
            }
            item {
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillButton("Clear", { yearFrom = ""; yearTo = ""; onChange(prefs.cleared()) })
                    PillButton("Done", onDismiss, primary = true)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActiveFilterChips(prefs: CatalogBrowsePrefs, onClear: () -> Unit) {
    if (!prefs.hasFilters) return
    val c = LocalAppColors.current
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        prefs.chips().forEach { chip ->
            Text(chip, style = MaterialTheme.typography.labelLarge, color = c.accent)
        }
        PillButton("Clear", onClear)
    }
}
