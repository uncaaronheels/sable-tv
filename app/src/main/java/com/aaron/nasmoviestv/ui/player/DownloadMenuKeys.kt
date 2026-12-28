package com.aaron.nasmoviestv.ui.player

/** Only an initial OK down may open one menu. The same release never confirms a download. */
internal class DownloadMenuKeys {
    enum class Outcome { WAIT, PLAYER_MENU, DOWNLOAD_FIRST }
    private var pressed = false

    fun down(repeat: Int, isLongPress: Boolean, heldMs: Long): Outcome {
        if (repeat == 0) pressed = true
        if (repeat > 0 && pressed && (isLongPress || heldMs >= 500)) {
            pressed = false
            return Outcome.DOWNLOAD_FIRST
        }
        return Outcome.WAIT
    }

    fun up(canceled: Boolean, heldMs: Long): Outcome {
        val valid = pressed && !canceled
        pressed = false
        return if (!valid) Outcome.WAIT else if (heldMs >= 500) Outcome.DOWNLOAD_FIRST else Outcome.PLAYER_MENU
    }
}
