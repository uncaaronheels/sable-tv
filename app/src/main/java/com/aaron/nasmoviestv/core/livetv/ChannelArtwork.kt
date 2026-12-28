package com.aaron.nasmoviestv.core.livetv

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object ChannelArtwork {
    fun resolve(raw: String?, base: String? = null): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        value.toHttpUrlOrNull()?.let { return it.toString() }
        if (!value.contains('/') || ':' in value.substringBefore('/')) return null
        return base?.toHttpUrlOrNull()?.resolve(value)?.toString()
    }

    /** Icon tuples are source/id/URL; mapping tuples are channel key/source/id. */
    fun byChannel(
        icons: List<Triple<String, String, String>>,
        mappings: List<Triple<String, String, String>>,
        priorities: Map<String, Int>,
    ): Map<String, List<String>> {
        val byId = icons.groupBy { (src, id, _) -> src to id.lowercase() }
        return mappings.groupBy { it.first }.mapNotNull { (key, matches) ->
            val urls = matches.sortedWith(compareBy({ priorities[it.second] ?: 0 }, { it.second }))
                .flatMap { (_, src, id) -> byId[src to id.lowercase()].orEmpty().map { it.third } }
                .distinct().take(3)
            if (urls.isEmpty()) null else key to urls
        }.toMap()
    }
}
