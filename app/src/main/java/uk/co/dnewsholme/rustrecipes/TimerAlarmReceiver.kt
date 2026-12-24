package uk.co.dnewsholme.rustrecipes

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * BroadcastReceiver backed by AlarmManager so cooking timers keep counting down
 * in a live notification and fire the looping alarm even with the screen off or app killed.
 */
class TimerAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val timerId = intent?.getStringExtra(EXTRA_TIMER_ID) ?: return
        val label = TimerAlarmHelper.formatCountdownLabel(intent.getStringExtra(EXTRA_LABEL).orEmpty())
        when (intent.action) {
            ACTION_TIMER_CANCEL -> {
                TimerAlarmScheduler.cancel(context, timerId)
            }
            ACTION_TIMER_FIRED -> {
                TimerAlarmScheduler.cancelNotification(context, timerId)
                CookTrackingService.triggerAlarm(context, "Timer Finished", "$label is done!")
            }
        }
    }

    companion object {
        const val ACTION_TIMER_FIRED = "uk.co.dnewsholme.rustrecipes.TIMER_FIRED"
        const val ACTION_TIMER_CANCEL = "uk.co.dnewsholme.rustrecipes.TIMER_CANCEL"
        const val EXTRA_TIMER_ID = "timer_id"
        const val EXTRA_LABEL = "timer_label"
    }
}

object TimerAlarmScheduler {
    // Use v2 channel ID with IMPORTANCE_DEFAULT (silent) so countdown timers show in status bar & lock screen
    private const val CHANNEL_ID = "rustrecipes_timers_v2"

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Cooking Timers",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Ongoing countdown notifications for active cooking timers"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(true)
                }
            )
        }
    }

    fun schedule(context: Context, timerId: String, label: String, durationSeconds: Long) {
        val safeId = timerId.trim().ifBlank { return }
        val safeLabel = TimerAlarmHelper.formatCountdownLabel(label)
        val clampedSec = TimerAlarmHelper.clampDurationSeconds(durationSeconds)
        val triggerAtMs = System.currentTimeMillis() + clampedSec * 1000L
        val reqCode = TimerAlarmHelper.notificationIdForTimer(safeId)

        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val alarmIntent = PendingIntent.getBroadcast(
            context,
            reqCode,
            Intent(context, TimerAlarmReceiver::class.java).apply {
                action = TimerAlarmReceiver.ACTION_TIMER_FIRED
                putExtra(TimerAlarmReceiver.EXTRA_TIMER_ID, safeId)
                putExtra(TimerAlarmReceiver.EXTRA_LABEL, safeLabel)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        try {
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.canScheduleExactAlarms()
            } else {
                true
            }
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, alarmIntent)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, alarmIntent)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, alarmIntent)
        }

        postCountdownNotification(context, safeId, safeLabel, triggerAtMs, reqCode)
    }

    fun cancel(context: Context, timerId: String) {
        val safeId = timerId.trim().ifBlank { return }
        val reqCode = TimerAlarmHelper.notificationIdForTimer(safeId)
        val am = context.getSystemService(AlarmManager::class.java)
        val alarmIntent = PendingIntent.getBroadcast(
            context,
            reqCode,
            Intent(context, TimerAlarmReceiver::class.java).apply {
                action = TimerAlarmReceiver.ACTION_TIMER_FIRED
                putExtra(TimerAlarmReceiver.EXTRA_TIMER_ID, safeId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        )
        if (am != null && alarmIntent != null) {
            am.cancel(alarmIntent)
            alarmIntent.cancel()
        }
        cancelNotification(context, safeId)
    }

    fun cancelNotification(context: Context, timerId: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(TimerAlarmHelper.notificationIdForTimer(timerId))
    }

    private fun postCountdownNotification(
        context: Context,
        timerId: String,
        label: String,
        triggerAtMs: Long,
        notifId: Int
    ) {
        ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        val openIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelIntent = PendingIntent.getBroadcast(
            context,
            notifId + 10_000,
            Intent(context, TimerAlarmReceiver::class.java).apply {
                action = TimerAlarmReceiver.ACTION_TIMER_CANCEL
                putExtra(TimerAlarmReceiver.EXTRA_TIMER_ID, timerId)
                putExtra(TimerAlarmReceiver.EXTRA_LABEL, label)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_probe)
            .setContentTitle(label)
            .setContentText("Cooking timer running")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setWhen(triggerAtMs)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .addAction(Notification.Action.Builder(null, "Cancel", cancelIntent).build())

        nm.notify(notifId, builder.build())
        android.util.Log.i("RustRecipesTimer", "posted countdown notifId=$notifId channel=$CHANNEL_ID")
    }
}
