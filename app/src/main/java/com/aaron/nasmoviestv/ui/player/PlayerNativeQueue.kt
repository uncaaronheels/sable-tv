package com.aaron.nasmoviestv.ui.player

import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher

/** Invalidates work before a new VLC input or player disposal, including results already on their way to the UI. */
internal class PlayerWorkGeneration {
    private val current = AtomicLong(0)
    fun next(): Long = current.incrementAndGet()
    fun accepts(generation: Long): Boolean = current.get() == generation
}

/** Serialize potentially blocking libVLC commands across primary sessions, keeping the Android UI thread free. */
internal object PlayerNativeQueue {
    val dispatcher = Executors.newSingleThreadExecutor { action ->
        Thread(action, "Sable-VLC").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
}
