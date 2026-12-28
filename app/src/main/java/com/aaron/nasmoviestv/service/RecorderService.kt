package com.aaron.nasmoviestv.service

import com.aaron.nasmoviestv.core.recording.RemotePage
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aaron.nasmoviestv.MainActivity
import com.aaron.nasmoviestv.NASMoviesApp
import com.aaron.nasmoviestv.R
import com.aaron.nasmoviestv.core.TimeFormat
import com.aaron.nasmoviestv.core.recording.JobStatus
import com.aaron.nasmoviestv.core.recording.PairingManager
import com.aaron.nasmoviestv.core.recording.RecorderApi
import com.aaron.nasmoviestv.core.recording.RecorderApiRouter
import com.aaron.nasmoviestv.core.recording.RecorderHttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Foreground service that keeps recordings, downloads and (optionally) the iPhone pairing API alive.
 * A foreground notification stops Android from killing the process mid-recording; a partial wake lock + Wi-Fi lock
 * keep the stream flowing while the TV is "asleep". Between recordings the service stops itself and an exact
 * AlarmManager alarm (setAlarmClock = exact + allowed in Doze) starts it again 60 s before the next recording.
 */
class RecorderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private var api: List<RecorderHttpServer> = emptyList()
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val app get() = application as NASMoviesApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    private suspend fun run() {
        acquireLocks()
        var idleTicks = 0
        var guideMaintenance: Job? = null
        while (scope.isActive) {
            runCatching { app.recorder.tick() }.onFailure { Log.e(TAG, "tick", it) }
            if (guideMaintenance?.isActive != true && app.recorder.claimGuideCheck()) {
                guideMaintenance = scope.launch {
                    try {
                        try { app.liveTv.refreshIfNeeded() }
                        finally { app.recorder.expandSeries(); app.finder.scan() }
                    }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { Log.e(TAG, "series maintenance", e) }
                }
            }
            if (wake?.isHeld != true) {
                wake = null
                acquireLocks()
            }
            updateApiServer()
            notify(buildNotification())
            scheduleAlarm(this, app)
            val busy = app.recorder.needsService || guideMaintenance?.isActive == true || app.downloads.activeCount > 0 || app.settings.value.recorderApiEnabled
            idleTicks = if (busy) 0 else idleTicks + 1
            if (idleTicks >= 2) break
            delay(15_000)
        }
        stopApi()
        releaseLocks()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateApiServer() {
        val want = app.settings.value.recorderApiEnabled
        if (want && api.isEmpty()) {
            val router = RecorderApiRouter(pairing(this), app.recorder) { app.recorder.serverName }
            val page = RemotePage(app, router.pairing)
            api = listOf(RecorderApi.PORT, RecorderApi.IOS_DEFAULT_PORT).mapNotNull { port ->
                runCatching { RecorderHttpServer(port, router, page).also { it.start(15_000, false) } }.onFailure { Log.e(TAG, "API port $port", it) }.getOrNull()
            }
        } else if (!want && api.isNotEmpty()) stopApi()
    }

    private fun stopApi() { api.forEach { runCatching { it.stop() } }; api = emptyList() }

    private fun acquireLocks() {
        if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NASMovies:recorder").apply { setReferenceCounted(false); acquire(12 * 3600_000L) }
        @Suppress("DEPRECATION")
        if (wifi == null) wifi = applicationContext.getSystemService(WifiManager::class.java)?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "NASMovies:recorder")?.apply { setReferenceCounted(false); acquire() }
    }

    private fun releaseLocks() { runCatching { wake?.release() }; runCatching { wifi?.release() }; wake = null; wifi = null }

    private fun buildNotification(): Notification {
        val st = app.recorder.state.value
        val rec = st.jobs.filter { it.status == JobStatus.RECORDING }
        val uploads = st.jobs.count { it.status == JobStatus.UPLOADING }
        val dl = app.downloads.tasks.value.filter { it.isActive }
        val title = when {
            rec.isNotEmpty() -> "Recording: " + rec.joinToString(", ") { it.title }
            uploads > 0 -> "Delivering $uploads recording${if (uploads == 1) "" else "s"}"
            dl.isNotEmpty() -> "Downloading ${dl.size} file${if (dl.size == 1) "" else "s"}"
            app.settings.value.recorderApiEnabled -> "Recorder ready for your iPhone"
            else -> "Sable Sports recorder"
        }
        val text = when {
            rec.isNotEmpty() -> rec.joinToString(" · ") { "${it.channelName} · ${TimeFormat.fileSize(app.recorder.progressBytes(it.id))}" }
            uploads > 0 -> "Recordings are kept on the Shield until the destination is available."
            dl.isNotEmpty() -> dl.joinToString(" · ") { "${it.title.take(30)} ${(it.progress * 100).toInt()}%" }
            else -> app.recorder.nextWakeup()?.let { "Next recording " + java.time.format.DateTimeFormatter.ofPattern("EEE h:mm a").withZone(java.time.ZoneId.systemDefault()).format(it) } ?: "Recorder ready"
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_record).setContentTitle(title).setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open).setCategory(NotificationCompat.CATEGORY_SERVICE).build()
    }

    private fun notify(n: Notification) = getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)

    override fun onDestroy() { stopApi(); releaseLocks(); scope.cancel(); super.onDestroy() }

    companion object {
        private const val TAG = "RecorderService"
        const val CHANNEL = "recorder"
        const val NOTIF_ID = 42
        @Volatile private var pairingManager: PairingManager? = null

        fun pairing(ctx: Context): PairingManager = pairingManager ?: synchronized(this) {
            pairingManager ?: PairingManager(File(ctx.filesDir, "paired-devices.json")).also { pairingManager = it }
        }

        fun createChannel(ctx: Context) {
            val ch = NotificationChannel(CHANNEL, "Recordings & downloads", NotificationManager.IMPORTANCE_LOW)
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }

        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, RecorderService::class.java)) }.onFailure { Log.w(TAG, "start", it) }
        }

        /** Start the service if something needs it now; otherwise just arm the alarm for the next recording. */
        fun sync(app: NASMoviesApp) {
            scheduleAlarm(app, app)
            if (app.recorder.needsService || app.downloads.activeCount > 0 || app.settings.value.recorderApiEnabled) start(app)
        }

        fun scheduleAlarm(ctx: Context, app: NASMoviesApp) {
            val am = ctx.getSystemService(AlarmManager::class.java)
            val pi = PendingIntent.getBroadcast(ctx, 1, Intent(ctx, AlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val next = app.recorder.nextServiceWakeup()
            if (next == null) { am.cancel(pi); return }
        val at = maxOf(System.currentTimeMillis() + 1000, next.toEpochMilli())
            val show = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            try {
                if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                else am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
            } catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
        }
    }
}

/** Exact alarm → start the foreground service just before a recording. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = RecorderService.start(context)
}

/** After a reboot (or app update) re-arm alarms and restart the API server if enabled. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as NASMoviesApp
        RecorderService.sync(app)
        if (app.recorder.state.value.jobs.any { it.status == JobStatus.SCHEDULED }) RecorderService.start(context)
    }
}
