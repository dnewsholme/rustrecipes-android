package uk.co.dnewsholme.rustrecipes

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.widget.RemoteViews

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
                TimerAlarmScheduler.clearMuted(context, timerId)
                // Tell the web UI so its countdown stops too
                context.sendBroadcast(
                    Intent(CookTrackingService.BROADCAST_COOK_ACTION).apply {
                        setPackage(context.packageName)
                        putExtra(CookTrackingService.EXTRA_UI_ACTION, "timerCancel:$timerId")
                    }
                )
            }
            ACTION_TIMER_MUTE -> {
                val triggerAt = intent.getLongExtra(EXTRA_TRIGGER_AT, 0L)
                val nowMuted = !TimerAlarmScheduler.isMuted(context, timerId)
                TimerAlarmScheduler.setMuted(context, timerId, nowMuted)
                if (triggerAt > System.currentTimeMillis()) {
                    TimerAlarmScheduler.repostCountdown(context, timerId, label, triggerAt)
                }
            }
            ACTION_TIMER_ADD_MINUTE -> {
                val addSecs = intent.getLongExtra(EXTRA_ADD_SECONDS, TimerAlarmHelper.ADD_MINUTE_SECONDS)
                TimerAlarmScheduler.extendBySeconds(context, timerId, label, addSecs)
                context.sendBroadcast(
                    Intent(CookTrackingService.BROADCAST_COOK_ACTION).apply {
                        setPackage(context.packageName)
                        putExtra(CookTrackingService.EXTRA_UI_ACTION, "timerExtend:$timerId:$addSecs")
                    }
                )
            }
            ACTION_TIMER_FIRED -> {
                TimerAlarmScheduler.cancelNotification(context, timerId)
                TimerAlarmScheduler.clearScheduleMeta(context, timerId)
                if (TimerAlarmScheduler.isMuted(context, timerId)) {
                    TimerAlarmScheduler.clearMuted(context, timerId)
                    TimerAlarmScheduler.postSilentFinished(context, timerId, label)
                } else {
                    CookTrackingService.triggerAlarm(context, "Timer Finished", "$label is done!")
                }
            }
        }
    }

    companion object {
        const val ACTION_TIMER_FIRED = "uk.co.dnewsholme.rustrecipes.TIMER_FIRED"
        const val ACTION_TIMER_CANCEL = "uk.co.dnewsholme.rustrecipes.TIMER_CANCEL"
        const val ACTION_TIMER_MUTE = "uk.co.dnewsholme.rustrecipes.TIMER_MUTE"
        const val ACTION_TIMER_ADD_MINUTE = "uk.co.dnewsholme.rustrecipes.TIMER_ADD_MINUTE"
        const val EXTRA_TIMER_ID = "timer_id"
        const val EXTRA_LABEL = "timer_label"
        const val EXTRA_TRIGGER_AT = "timer_trigger_at"
        const val EXTRA_ADD_SECONDS = "timer_add_seconds"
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

        saveScheduleMeta(context, safeId, safeLabel, triggerAtMs)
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
        clearScheduleMeta(context, safeId)
    }

    fun cancelNotification(context: Context, timerId: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(TimerAlarmHelper.notificationIdForTimer(timerId))
    }

    private fun mutePrefs(context: Context) =
        context.getSharedPreferences("rustrecipes_timer_prefs", Context.MODE_PRIVATE)

    fun isMuted(context: Context, timerId: String): Boolean =
        mutePrefs(context).getBoolean("muted_$timerId", false)

    fun setMuted(context: Context, timerId: String, muted: Boolean) {
        mutePrefs(context).edit().putBoolean("muted_$timerId", muted).apply()
    }

    fun clearMuted(context: Context, timerId: String) {
        mutePrefs(context).edit().remove("muted_$timerId").apply()
    }

    private const val KEY_ACTIVE_TIMER_IDS = "active_timer_ids"

    fun canScheduleExactAlarms(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
        } else {
            true
        }
    }

    private fun saveScheduleMeta(context: Context, timerId: String, label: String, triggerAtMs: Long) {
        val prefs = mutePrefs(context)
        val ids = HashSet(prefs.getStringSet(KEY_ACTIVE_TIMER_IDS, emptySet()).orEmpty())
        ids.add(timerId)
        prefs.edit()
            .putStringSet(KEY_ACTIVE_TIMER_IDS, ids)
            .putLong("trigger_at_$timerId", triggerAtMs)
            .putString("label_$timerId", label)
            .apply()
    }

    fun clearScheduleMeta(context: Context, timerId: String) {
        val prefs = mutePrefs(context)
        val ids = HashSet(prefs.getStringSet(KEY_ACTIVE_TIMER_IDS, emptySet()).orEmpty())
        ids.remove(timerId)
        prefs.edit()
            .putStringSet(KEY_ACTIVE_TIMER_IDS, ids)
            .remove("trigger_at_$timerId")
            .remove("label_$timerId")
            .apply()
    }

    fun extendBySeconds(context: Context, timerId: String, label: String, addSeconds: Long) {
        val safeId = timerId.trim().ifBlank { return }
        val prefs = mutePrefs(context)
        val now = System.currentTimeMillis()
        val currentTrigger = prefs.getLong("trigger_at_$safeId", now)
        val newTriggerAt = TimerAlarmHelper.computeExtendedTriggerMs(currentTrigger, now, addSeconds)
        val remainingSecs = ((newTriggerAt - now) / 1000L).coerceAtLeast(1L)
        schedule(context, safeId, label, remainingSecs)
    }

    fun rescheduleAllFromPrefs(context: Context) {
        val prefs = mutePrefs(context)
        val ids = HashSet(prefs.getStringSet(KEY_ACTIVE_TIMER_IDS, emptySet()).orEmpty())
        val now = System.currentTimeMillis()
        for (id in ids) {
            val triggerAt = prefs.getLong("trigger_at_$id", 0L)
            val label = TimerAlarmHelper.formatCountdownLabel(prefs.getString("label_$id", "").orEmpty())
            when {
                triggerAt <= 0L -> clearScheduleMeta(context, id)
                triggerAt > now -> {
                    val remSecs = ((triggerAt - now) / 1000L).coerceAtLeast(1L)
                    schedule(context, id, label, remSecs)
                }
                else -> {
                    clearScheduleMeta(context, id)
                    if (isMuted(context, id)) {
                        clearMuted(context, id)
                        postSilentFinished(context, id, label)
                    } else {
                        CookTrackingService.triggerAlarm(context, "Timer Finished", "$label is done!")
                    }
                }
            }
        }
    }

    fun setMutedAndRepost(context: Context, timerId: String, muted: Boolean) {
        val safeId = timerId.trim().ifBlank { return }
        setMuted(context, safeId, muted)
        val prefs = mutePrefs(context)
        val triggerAt = prefs.getLong("trigger_at_$safeId", 0L)
        if (triggerAt > System.currentTimeMillis()) {
            val label = TimerAlarmHelper.formatCountdownLabel(prefs.getString("label_$safeId", "").orEmpty())
            repostCountdown(context, safeId, label, triggerAt)
        }
    }

    fun repostCountdown(context: Context, timerId: String, label: String, triggerAtMs: Long) {
        postCountdownNotification(
            context, timerId, label, triggerAtMs, TimerAlarmHelper.notificationIdForTimer(timerId)
        )
    }

    fun postSilentFinished(context: Context, timerId: String, label: String) {
        ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val notifId = TimerAlarmHelper.notificationIdForTimer(timerId)
        val openIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        nm.notify(
            notifId,
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_probe)
                .setColor(Color.parseColor("#F59E0B"))
                .setContentTitle("Timer finished")
                .setContentText("$label is done (muted)")
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build()
        )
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
        val muted = isMuted(context, timerId)
        val muteIntent = PendingIntent.getBroadcast(
            context,
            notifId + 20_000,
            Intent(context, TimerAlarmReceiver::class.java).apply {
                action = TimerAlarmReceiver.ACTION_TIMER_MUTE
                putExtra(TimerAlarmReceiver.EXTRA_TIMER_ID, timerId)
                putExtra(TimerAlarmReceiver.EXTRA_LABEL, label)
                putExtra(TimerAlarmReceiver.EXTRA_TRIGGER_AT, triggerAtMs)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val addMinuteIntent = PendingIntent.getBroadcast(
            context,
            notifId + 30_000,
            Intent(context, TimerAlarmReceiver::class.java).apply {
                action = TimerAlarmReceiver.ACTION_TIMER_ADD_MINUTE
                putExtra(TimerAlarmReceiver.EXTRA_TIMER_ID, timerId)
                putExtra(TimerAlarmReceiver.EXTRA_LABEL, label)
                putExtra(TimerAlarmReceiver.EXTRA_ADD_SECONDS, TimerAlarmHelper.ADD_MINUTE_SECONDS)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val remainingMs = (triggerAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
        val elapsedBase = SystemClock.elapsedRealtime() + remainingMs
        val customView = RemoteViews(context.packageName, R.layout.notification_timer).apply {
            setTextViewText(R.id.timer_label, if (muted) "$label • Muted" else label)
            setChronometer(R.id.timer_chronometer, elapsedBase, null, true)
            setChronometerCountDown(R.id.timer_chronometer, true)
        }

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_probe)
            .setColor(Color.parseColor("#F59E0B"))
            .setContentTitle(label)
            .setContentText(if (muted) "Muted" else "Cooking timer")
            .setCustomContentView(customView)
            .setCustomBigContentView(customView)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setWhen(triggerAtMs)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .addAction(Notification.Action.Builder(null, "+1m", addMinuteIntent).build())
            .addAction(
                Notification.Action.Builder(
                    null,
                    if (muted) "Unmute" else "Mute",
                    muteIntent
                ).build()
            )
            .addAction(Notification.Action.Builder(null, "Cancel", cancelIntent).build())

        if (Build.VERSION.SDK_INT >= 36) {
            // Android 16+ promoted ongoing (Live Update) notification: status bar chip with countdown
            builder.extras.putBoolean("android.requestPromotedOngoing", true)
        }

        nm.notify(notifId, builder.build())
        android.util.Log.i("RustRecipesTimer", "posted countdown notifId=$notifId channel=$CHANNEL_ID")
    }
}
