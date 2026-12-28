package com.aaron.nasmoviestv.ui.sports

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.widget.Toast
import com.aaron.nasmoviestv.MainActivity
import com.aaron.nasmoviestv.R
import com.aaron.nasmoviestv.core.sports.SportsGame

class GameReminder : BroadcastReceiver() {
    companion object {
        private const val CHANNEL = "games"
        private fun intent(ctx: Context, game: SportsGame) =
            Intent(ctx, GameReminder::class.java)
                .setData(Uri.Builder().scheme("game").authority("reminder")
                    .appendPath(game.league.name).appendPath(game.away).appendPath(game.home)
                    .appendPath(game.start.toString()).build())
                .putExtra("title", "${game.away} vs ${game.home}")
                .putExtra("start", requireNotNull(game.start).toEpochMilli())

        fun pending(ctx: Context, game: SportsGame): PendingIntent? =
            PendingIntent.getBroadcast(ctx, 0, intent(ctx, game), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)

        fun toggle(ctx: Context, game: SportsGame) {
            val alarms = ctx.getSystemService(AlarmManager::class.java)!!
            val notifications = ctx.getSystemService(NotificationManager::class.java)!!
            val existing = pending(ctx, game)
            notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Game reminders", NotificationManager.IMPORTANCE_HIGH))
            val message = when {
                existing != null -> {
                    alarms.cancel(existing)
                    existing.cancel()
                    "Reminder cancelled"
                }
                !notifications.areNotificationsEnabled() || notifications.getNotificationChannel(CHANNEL)?.importance == 0 ->
                    "Enable game notifications in Android settings"
                else -> {
                    val time = maxOf(System.currentTimeMillis(), requireNotNull(game.start).toEpochMilli() - 600000L)
                    val alarm = PendingIntent.getBroadcast(ctx, 0, intent(ctx, game), PendingIntent.FLAG_IMMUTABLE)
                    if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
                        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm)
                        "Reminder set"
                    } else {
                        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm)
                        "Reminder set · timing may vary"
                    }
                }
            }
            Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val start = intent.getLongExtra("start", 0)
        if (System.currentTimeMillis() > start + 600000L) return
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val manager = context.getSystemService(NotificationManager::class.java)!!
        if (manager.areNotificationsEnabled()) manager.notify(intent.dataString, 1,
            Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_record)
                .setContentTitle(intent.getStringExtra("title"))
                .setContentText("Starts at " + android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(start)))
                .setContentIntent(open).setAutoCancel(true).setTimeoutAfter(1200000L).build())
    }
}
