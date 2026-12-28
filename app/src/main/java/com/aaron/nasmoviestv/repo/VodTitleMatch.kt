package com.aaron.nasmoviestv.repo

import com.aaron.nasmoviestv.core.TextNorm
import com.aaron.nasmoviestv.core.TitleCleaner
import com.aaron.nasmoviestv.core.livetv.VodMovie

/** Match provider labels, not arbitrary title substrings that can pick a sequel or remake. */
object VodTitleMatch {
    private val prefix = Regex("""^(?:(?:\|\s*[A-Z]{2,5}\s*\||(?:US|UK|EN|ENG|USA|CA|MULTI|4K|UHD|FHD|HD)\s*[:|–-])\s*)+""", RegexOption.IGNORE_CASE)
    private val suffix = Regex("""\s*(?:[|–-]\s*|\()(?:(?:EN|ENG|US|UK|FHD|UHD|4K|HD|MULTI)\s*\)?\s*)$""", RegexOption.IGNORE_CASE)
    private val trailingArticle = Regex(""",\s*(the|a|an)$""", RegexOption.IGNORE_CASE)
    private fun key(name: String): String {
        val cleaned = TitleCleaner.clean(name.trim().replace(prefix, "").replace(suffix, ""))
        val tail = trailingArticle.find(cleaned.title)
        val title = if (tail == null) cleaned.title else tail.groupValues[1] + " " + cleaned.title.substring(0, tail.range.first)
        return TextNorm.normalize(title).removePrefix("the ").removePrefix("a ").removePrefix("an ")
    }

    class Index(list: List<VodMovie>) {
        private val byName = list.groupBy { key(it.name) }
        private val byId = list.associateBy { it.playlistId to it.streamId }

        fun matches(title: String, year: Int?, pinned: Pair<String, String>?): List<VodMovie> {
            val target = key(title)
            val matches = if (target.isBlank()) emptyList() else byName[target].orEmpty().filter { CatalogRepository.yearOk(it.cleaned.year, year) }
            return (listOfNotNull(byId[pinned]) + matches.sortedBy { if (year != null && it.cleaned.year == year) 0 else 1 })
                .distinctBy { it.playlistId to it.streamId }.take(30)
        }
    }
    fun movies(list: List<VodMovie>, title: String, year: Int?, pinned: Pair<String, String>?): List<VodMovie> =
        if (list.isEmpty()) emptyList() else Index(list).matches(title, year, pinned)
}
