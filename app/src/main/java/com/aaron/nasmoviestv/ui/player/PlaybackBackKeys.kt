package com.aaron.nasmoviestv.ui.player

/** A physical Back press belongs to the player that was active when the press began. */
internal class PlaybackBackKeys {
    data class Key(val deviceId: Int, val code: Int, val downTime: Long)

    private var owner: Key? = null
    private var onHold: (() -> Unit)? = null

    fun owns(key: Key) = owner == key

    fun down(key: Key, repeat: Int, stop: (() -> Unit)?): Boolean {
        if (owns(key)) return true
        if (repeat != 0) return false
        owner = key.takeIf { stop != null }
        onHold = stop
        return stop != null
    }

    fun hold(key: Key, stop: (() -> Unit)?) {
        if (!owns(key)) return
        val action = onHold
        onHold = null
        if (action === stop) action?.invoke()
    }

    fun up(key: Key, canceled: Boolean, longPress: Boolean, stop: (() -> Unit)?, back: () -> Unit): Boolean {
        if (!owns(key)) return false
        val action = onHold
        reset()
        if (!canceled && action != null && action === stop) {
            if (longPress) action() else back()
        }
        return true
    }

    fun reset() {
        owner = null
        onHold = null
    }
}
