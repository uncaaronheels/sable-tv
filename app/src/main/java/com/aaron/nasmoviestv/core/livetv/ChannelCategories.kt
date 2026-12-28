package com.aaron.nasmoviestv.core.livetv

import java.util.Locale

/** Provider labels are hints, not proof of a stream's spoken language. */
object ChannelCategories {
    const val UNKNOWN = "Unlabeled / Other"
    private val englishCountries = listOf("United States", "United Kingdom", "Canada", "Ireland", "Australia", "New Zealand")
    private val english = Regex("""\b(?:EN|ENG|ENGLISH)\b""", RegexOption.IGNORE_CASE)
    private val otherLanguage = Regex(
        """\b(?:SPANISH|ESPANOL|ESPAÑOL|LATINO|LATINA|LATAM|FRENCH|FRANÇAIS|QUEBEC|QUÉBEC|PORTUGUESE|PORTUGUÊS|HINDI|PUNJABI|ARABIC|GERMAN|ITALIAN|RUSSIAN|TURKISH|MANDARIN|CANTONESE|CHINESE|JAPANESE|KOREAN|VIETNAMESE|POLISH|UKRAINIAN|GREEK|DUTCH|HEBREW|URDU|BENGALI|TAMIL|TELUGU|TAGALOG|FILIPINO|PERSIAN|FARSI)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val otherLanguageCode = Regex(
        """(?:^|[|:/\[(_–—-])\s*(?:ES|ESP|FR|FRA|PT|POR|DE|GER|IT|ITA|RU|RUS|AR|ARA|HI|HIN|ZH|CHN|JA|JPN|KO|KOR)\s*(?:$|[|:/\])_–—-])""",
        RegexOption.IGNORE_CASE,
    )
    private val aroundTheClock = Regex("""(?<!\d)24\s*[/×x*._-]?\s*7(?!\d)|\b24\s+hours?\b|\bnon[ -]?stop\b""", RegexOption.IGNORE_CASE)
    private val sports = Regex("""\b(?:SPORTS?|NFL|NHL|NBA|MLB|NCAA|NCAAB|NCAAF|ESPN[0-9]*|UFC|MMA|WWE|PPV|SOCCER|FOOTBALL|BASKETBALL|BASEBALL|HOCKEY|GOLF|TENNIS|RUGBY|CRICKET|MOTORSPORTS?|F1|NASCAR|OLYMPICS|MATCHUPS?|GAME PASS|SUNDAY TICKET)\b""", RegexOption.IGNORE_CASE)

    fun is247(label: String?) = label?.let(aroundTheClock::containsMatchIn) == true
    fun isSports(label: String) = sports.containsMatchIn(label.replace('_', ' '))
    fun region(label: String) = GuideCategoryCountry.name(label).let {
        if (it == GuideCategoryCountry.OTHER) {
            if (english.containsMatchIn(label)) "English (no country tag)" else UNKNOWN
        } else it
    }
    fun likelyEnglish(label: String): Boolean =
        !otherLanguage.containsMatchIn(label.replace('_', ' ')) && !otherLanguageCode.containsMatchIn(label) &&
            (english.containsMatchIn(label) || GuideCategoryCountry.name(label) in englishCountries)

    fun regionOrder(region: String): Int = when (region) {
        in englishCountries -> englishCountries.indexOf(region)
        "English (no country tag)" -> englishCountries.size
        UNKNOWN -> 1000
        else -> 100
    }

    /** Explicit show overrides the preset; explicit hide always wins. */
    fun visible(group: String?, englishOnly: Boolean, shown: Set<String>, hidden: Set<String>): Boolean {
        val key = group?.takeUnless(String::isBlank).orEmpty()
        return key !in hidden && (!englishOnly || key in shown || likelyEnglish(key))
    }

    fun <T> order(label: (T) -> String, sportsFirst: Boolean = false): Comparator<T> =
        compareBy<T>({ is247(label(it)) }, { sportsFirst && !isSports(label(it)) },
            { regionOrder(region(label(it))) }, { label(it).lowercase(Locale.ROOT) })
}
