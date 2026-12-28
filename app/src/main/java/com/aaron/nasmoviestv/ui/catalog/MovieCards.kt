package com.aaron.nasmoviestv.ui.catalog

import com.aaron.nasmoviestv.core.TextNorm

/** Display-only identity. Provider IDs still select playback; don't discard individual encodes in source lookup. */
internal object MovieCards {
    private val editions = Regex(
        """\b(director s cut|directors cut|extended (?:cut|edition|version)|special edition|ultimate cut|final cut|theatrical (?:cut|edition|version)|unrated|redux|remastered|collector s edition|collectors edition)\b"""
    )

    fun key(title: String, year: Int?, image: String?, originalTitle: String = title): String? {
        if (year == null && image.isNullOrBlank()) return null
        val name = TextNorm.normalize(title).takeIf { it.isNotEmpty() } ?: return null
        val edition = editions.findAll(TextNorm.normalize(originalTitle)).map { it.value.replace("director s", "directors").replace("collector s", "collectors") }
            .toList().distinct().sorted().joinToString(",")
        return "$name|${year ?: image?.substringBefore('?')}|$edition"
    }

    fun key(e: BrowseEntry): String? = key(e.title, e.year, e.image, e.vodMovie?.name ?: e.nasMovie?.fileName ?: e.title)

    fun collapse(entries: List<BrowseEntry>): List<BrowseEntry> {
        val grouped = LinkedHashMap<String, BrowseEntry>()
        for (entry in entries) {
            val id = key(entry)?.let { "movie:$it" } ?: entry.key
            val prev = grouped[id]
            if (prev == null) grouped[id] = entry.copy(key = id)
            else {
                val best = listOf(prev, entry).maxBy { candidate ->
                    (if (candidate.meta?.imdb != null) 16 else if (candidate.meta != null) 8 else 0) +
                        (if (candidate.vodMovie != null) 4 else 0) + (if (candidate.image != null) 2 else 0)
                }
                grouped[id] = best.copy(key = id, image = best.image ?: prev.image ?: entry.image,
                    added = maxOf(prev.added, entry.added),
                    multipleCopies = true)
            }
        }
        return grouped.values.toList()
    }
}
