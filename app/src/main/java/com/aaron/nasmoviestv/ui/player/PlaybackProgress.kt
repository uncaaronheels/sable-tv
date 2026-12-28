package com.aaron.nasmoviestv.ui.player

/** Tracks the media clock for one input. Reading duration or receiving Playing alone cannot confirm a resume. */
internal class PlaybackProgress(val startAtMs: Long, startedAtMs: Long, private val allowClockReset: Boolean = false) {
    enum class Timeout { STARTUP, STALLED }

    var confirmedPositionMs: Long? = null
        private set
    private var previousSampleMs: Long? = null
    private var lastAdvanceAtMs = startedAtMs
    private var seekPending = false
    private var pendingTargetMs: Long? = null
    private var outputAdvanced = false

    fun observe(positionMs: Long, nowMs: Long) {
        val target = pendingTargetMs
        if (target != null && kotlin.math.abs(positionMs - target) > 5_000L) return
        val minimum = if (seekPending || allowClockReset) 0L
            else confirmedPositionMs ?: (startAtMs - 2_000L).coerceAtLeast(0L)
        if (positionMs < minimum) return

        val previous = previousSampleMs
        previousSampleMs = positionMs
        if (previous != null && positionMs > previous) {
            confirmedPositionMs = positionMs
            lastAdvanceAtMs = nowMs
            seekPending = false
            pendingTargetMs = null
        }
    }

    fun seek(nowMs: Long, targetMs: Long? = null) {
        seekPending = true
        pendingTargetMs = targetMs
        deferTimeout(nowMs)
    }

    fun deferTimeout(nowMs: Long) {
        lastAdvanceAtMs = nowMs
        previousSampleMs = null
    }

    fun observeOutput(nowMs: Long) { outputAdvanced = true; lastAdvanceAtMs = nowMs }

    fun waitingForPlayback(nowMs: Long): Boolean = nowMs - lastAdvanceAtMs >= 5_000L

    fun timeout(nowMs: Long): Timeout? {
        val sinceAdvance = nowMs - lastAdvanceAtMs
        return when {
            confirmedPositionMs == null && !outputAdvanced && sinceAdvance >= 12_000L -> Timeout.STARTUP
            (confirmedPositionMs != null || outputAdvanced) && sinceAdvance >= 20_000L -> Timeout.STALLED
            else -> null
        }
    }

    fun reachedEnd(durationMs: Long): Boolean {
        val position = confirmedPositionMs ?: return false
        return durationMs <= 0L || position >= durationMs - 15_000L
    }

    fun markCompleted(durationMs: Long) {
        if (durationMs > 0L) confirmedPositionMs = durationMs
    }
}
