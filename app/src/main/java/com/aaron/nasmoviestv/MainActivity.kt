package com.aaron.nasmoviestv

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.delay
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.aaron.nasmoviestv.service.RecorderService
import com.aaron.nasmoviestv.ui.AppRoot
import com.aaron.nasmoviestv.ui.player.PlaybackBackKeys
import com.aaron.nasmoviestv.ui.theme.NASMoviesTheme

class MainActivity : ComponentActivity() {
    private val app get() = application as NASMoviesApp

    /** Set while the shared player is mounted, in all three presentation modes. */
    internal var stopActivePlayback: (() -> Unit)? = null
    private val backHandler = Handler(Looper.getMainLooper())
    private val playbackBackKeys = PlaybackBackKeys()
    private var heldBackDown: KeyEvent? = null
    private val stopHeldBack = Runnable {
        heldBackDown?.let { playbackBackKeys.hold(it.physicalKey(), stopActivePlayback) }
    }

    private fun KeyEvent.physicalKey() = PlaybackBackKeys.Key(deviceId, keyCode, downTime)

    private fun KeyEvent.asBack() = if (keyCode == KeyEvent.KEYCODE_BACK) this else
        KeyEvent(downTime, eventTime, action, KeyEvent.KEYCODE_BACK, repeatCount, metaState, deviceId, scanCode, flags, source)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK && event.keyCode != KeyEvent.KEYCODE_ESCAPE) return super.dispatchKeyEvent(event)
        val key = event.physicalKey()
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (playbackBackKeys.owns(key)) {
                    if (!event.isCanceled && event.eventTime - event.downTime >= 1_000L) stopHeldBack.run()
                    return true
                }
                if (event.repeatCount != 0) return super.dispatchKeyEvent(event.asBack())
                backHandler.removeCallbacks(stopHeldBack)
                heldBackDown = null
                if (!playbackBackKeys.down(key, event.repeatCount, stopActivePlayback)) return super.dispatchKeyEvent(event.asBack())
                heldBackDown = KeyEvent(event)
                backHandler.postAtTime(stopHeldBack, event.downTime + 1_000L)
                return true
            }
            KeyEvent.ACTION_UP -> {
                val down = heldBackDown ?: return super.dispatchKeyEvent(event.asBack())
                if (!playbackBackKeys.owns(key)) return super.dispatchKeyEvent(event.asBack())
                backHandler.removeCallbacks(stopHeldBack)
                heldBackDown = null
                return playbackBackKeys.up(key, event.isCanceled, event.eventTime - down.downTime >= 1_000L, stopActivePlayback) {
                    // Send a single ordinary press through the existing focused screen/Back dispatcher.
                    super.dispatchKeyEvent(down.asBack())
                    super.dispatchKeyEvent(event.asBack())
                }
            }
            else -> return heldBackDown != null || super.dispatchKeyEvent(event.asBack())
        }
    }

    override fun onStop() {
        backHandler.removeCallbacks(stopHeldBack)
        heldBackDown = null
        playbackBackKeys.reset()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val s by app.settings.state.collectAsState()
            NASMoviesTheme(s) {
                var showBrand by remember { mutableStateOf(true) }
                LaunchedEffect(Unit) { delay(650); showBrand = false }
                Box(Modifier.fillMaxSize()) {
                    AppRoot(app)
                    if (showBrand) Image(painterResource(R.drawable.sable_welcome), null,
                        Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onStart() {
        super.onStart()
        app.library.refreshIfStale()
        app.liveTv.refreshIfStale()
        RecorderService.sync(app)
    }

    /** Keep the screen on while the player is up (called from the player). */
    fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
