package com.aaron.nasmoviestv.core.livetv

import java.util.Locale

/** Group only explicit provider tags; never infer a country from a language or channel name. */
object GuideCategoryCountry {
    const val OTHER = "Other"
    private val iso = Locale.getISOCountries().toSet()
    private fun country(code: String) = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH)
    private val names = iso.associate { country(it).uppercase(Locale.ROOT) to country(it) } + mapOf(
        "USA" to "United States", "U.S." to "United States", "U.S.A." to "United States",
        "UK" to "United Kingdom", "U.K." to "United Kingdom", "GREAT BRITAIN" to "United Kingdom",
        "UNITED STATES OF AMERICA" to "United States", "U.S" to "United States", "U.S.A" to "United States",
        "U.K" to "United Kingdom", "GBR" to "United Kingdom", "CAN" to "Canada",
        "AUS" to "Australia", "NZL" to "New Zealand", "IRL" to "Ireland",
        "UAE" to "United Arab Emirates",
    )
    private val prefix = Regex("^([^|:»–—/]+?)(?:\\s*[|:»–—/]\\s*|\\s+-\\s+)")
    private val brackets = Regex("^\\[([^]]+)]|^\\(([^)]+)\\)")
    private val dashCode = Regex("^([A-Z]{2,3})-")
    private val leadingEnglishRegion = Regex(
        """^(UNITED STATES(?: OF AMERICA)?|UNITED KINGDOM|AUSTRALIA|NEW ZEALAND|IRELAND|CANADA|GREAT BRITAIN|U[.]?S[.]?A[.]?|U[.]?S[.]?|U[.]?K[.]?|CAN|GBR|AUS|NZL|IRL|CA|GB|AU|NZ|IE)(?=$|[\s:|»–—/_.\-])""",
        RegexOption.IGNORE_CASE,
    )
    private val trailing = Regex("\\[(\\p{L}{2,3})]\\s*$")

    fun name(group: String): String {
        val value = group.trim().trimStart('|', ' ').trim()
        val tag = leadingEnglishRegion.find(value)?.groupValues?.get(1)
            ?: brackets.find(value)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
            ?: prefix.find(value)?.groupValues?.get(1)
            ?: dashCode.find(value)?.groupValues?.get(1)
            ?: trailing.find(value)?.groupValues?.get(1)
            ?: value
        val normalized = tag.trim().uppercase(Locale.ROOT)
        return names[normalized] ?: if (normalized in iso) country(normalized) else OTHER
    }
}
