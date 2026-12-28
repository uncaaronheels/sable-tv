package com.aaron.nasmoviestv.ui.livetv

import com.aaron.nasmoviestv.core.livetv.LiveChannel
import com.aaron.nasmoviestv.core.livetv.ChannelCategories
import com.aaron.nasmoviestv.repo.Category

/** A Guide-only snapshot, built off the UI thread; changing groups uses a prebuilt view. */
internal class GuideLineup private constructor(
    val byKey: Map<String, LiveChannel>,
    val favoriteKeys: Set<String>,
    private val views: Map<String, View>,
) {
    class View(val channels: List<LiveChannel>) {
        val positions = channels.withIndex().associate { (index, channel) -> channel.key to index }
    }

    fun view(category: String): View = views[category] ?: EMPTY_VIEW

    fun playbackReturnCategory(current: String, channelKey: String): String? = when {
        channelKey in view(current).positions -> current
        channelKey in view(Category.ALL).positions -> Category.ALL
        else -> null
    }

    companion object {
        private val EMPTY_VIEW = View(emptyList())
        val EMPTY = GuideLineup(emptyMap(), emptySet(), emptyMap())

        fun of(channels: List<LiveChannel>, favorites: List<String>, hidden: Set<String>,
               englishOnly: Boolean = false, shown: Set<String> = emptySet()): GuideLineup {
            val byKey = channels.associateBy { it.key }
            val visibleGroups = HashMap<String?, Boolean>()
            val visible = channels.filter { channel ->
                visibleGroups.getOrPut(channel.group) {
                    ChannelCategories.visible(channel.group, englishOnly, shown, hidden)
                }
            }.partition { !ChannelCategories.is247(it.group) }.let { (regular, loops) -> regular + loops }
            val views = visible.filter { !it.group.isNullOrBlank() }.groupBy { it.group.orEmpty() }
                .mapValuesTo(mutableMapOf()) { (_, items) -> View(items) }
            views[Category.ALL] = View(visible)
            views[Category.FAVORITES] = View(favorites.mapNotNull(byKey::get).filter {
                !englishOnly || visibleGroups[it.group] == true
            })
            return GuideLineup(byKey, favorites.toSet(), views)
        }
    }
}
