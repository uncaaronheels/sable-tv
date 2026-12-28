package com.aaron.nasmoviestv.ui.search

import com.aaron.nasmoviestv.core.TextNorm

internal enum class SearchOrigin { ONLINE, NAS, IPTV }

internal data class SearchIdentity(
    val type: String, val name: String, val year: Int?, val source: SearchOrigin, val id: String,
    val imdb: String? = null,
) {
    val normalized = TextNorm.normalize(name)
}

internal data class SearchGroup<T>(val key: String, val entries: List<T>)

/**
 * Prefer exact identity over fuzzy title matching: a remake or sequel must not disappear.
 * A copy without a year can join a known title only if there is one unambiguous identity.
 */
internal fun <T> mergeSearchResults(items: List<T>, identity: (T) -> SearchIdentity): List<SearchGroup<T>> {
    val get = items.map(identity)
    // Alternate title spellings share a bucket only when their trusted IMDb IDs prove
    // the identity. Attach a local name-only copy through an alias only when that alias
    // points to a single canonical title.
    val canonicalNames = mutableMapOf<Pair<String, String>, String>()
    get.forEach { info ->
        if (info.imdb != null && info.normalized.isNotEmpty())
            canonicalNames.putIfAbsent(info.type to info.imdb, info.normalized)
    }
    val aliasTargets = mutableMapOf<Pair<String, String>, MutableSet<String>>()
    get.forEach { info ->
        if (info.imdb != null && info.normalized.isNotEmpty())
            canonicalNames[info.type to info.imdb]?.let {
                aliasTargets.getOrPut(info.type to info.normalized) { mutableSetOf() }.add(it)
            }
    }
    val byName = items.indices.groupBy { index ->
        val info = get[index]
        val canonical = info.imdb?.let { canonicalNames[info.type to it] }
            ?: aliasTargets[info.type to info.normalized]?.singleOrNull() ?: info.normalized
        info.type to canonical
    }
    val merged = mutableListOf<Pair<Int, SearchGroup<T>>>()
    for ((name, indices) in byName) {
        if (name.second.isEmpty()) {
            indices.distinctBy { get[it].source to get[it].id }.forEach {
                merged += it to SearchGroup("${name.first}:id:${get[it].source}:${get[it].id}", listOf(items[it]))
            }
            continue
        }
        val groups = mutableListOf<MutableList<Int>>()
        // Strong IDs establish separate candidates before attaching ambiguous local/provider copies.
        for (index in indices.sortedWith(compareBy({ get[it].imdb == null }, { get[it].year == null }))) {
            val info = get[index]
            val exact = groups.firstOrNull { group -> group.any {
                val other = get[it]
                (info.imdb != null && info.imdb == other.imdb) ||
                    (info.source == other.source && info.id == other.id && (info.imdb == null || other.imdb == null))
            } }
            if (exact != null) { exact.add(index); continue }
            val eligible = groups.filter { group ->
                val exemplar = get[group.first()]
                (info.year == exemplar.year || (info.year == null && info.imdb == null && exemplar.year != null)) &&
                    (info.imdb == null || exemplar.imdb == null)
            }
            when (eligible.size) {
                1 -> eligible.single().add(index)
                0 -> groups.add(mutableListOf(index))
                else -> groups.firstOrNull { group -> get[group.first()].year == info.year && get[group.first()].imdb == null }
                    ?.add(index) ?: groups.add(mutableListOf(index))
            }
        }
        val sameYearCounts = groups.groupingBy { get[it.first()].year }.eachCount()
        for (group in groups) {
            val exemplar = get[group.first()]
            val suffix = if (sameYearCounts[exemplar.year] == 1) "" else ":${exemplar.imdb ?: "${exemplar.source}:${exemplar.id}"}"
            val stableKey = "${name.first}:${name.second}:${exemplar.year ?: "unknown"}$suffix"
            merged += group.minOrNull()!! to SearchGroup(stableKey, group.sorted().map { items[it] })
        }
    }
    return merged.sortedBy { it.first }.map { it.second }
}
