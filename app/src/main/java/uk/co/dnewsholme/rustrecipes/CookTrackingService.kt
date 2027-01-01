package uk.co.dnewsholme.rustrecipes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt

/**
 * Foreground service keeping native BluetoothGatt cooking sessions alive with the screen off.
 * On Android 16+ (API 36), uses multi-segment Notification.ProgressStyle (Cook -> Rest)
 * promoted Live Updates with a status bar pill showing live core temp / predicted ETA,
 * plus Mark Pulled & Mute Alarm actions and a dedicated high-priority alarm channel.
 */
class CookTrackingService : Service() {

    private var alarmRingtone: Ringtone? = null
    private val alarmHandler = Handler(Looper.getMainLooper())
    private val stopAlarmRunnable = Runnable { stopAlarmSound() }
    private var lastAlarmTitle: String = "Cook Alert"
    private var lastAlarmMessage: String = "Target temperature reached!"
    private var hasLiveCookState: Boolean = false
    private var lastTitle: String = "Live Combustion Cook"
    private var lastCoreC: Double = Double.NaN
    private var lastSurfaceC: Double = Double.NaN
    private var lastAmbientC: Double = Double.NaN
    private var lastTargetC: Double = Double.NaN
    private var lastStartC: Double = Double.NaN
    private var lastDesiredCookC: Double = Double.NaN
    private var lastSafeCookLabel: String = ""

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
    }

    override fun onDestroy() {
        isAlarmActive = false
        hasLiveCookState = false
        stopAlarmSound()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isAlarmActive = false
                hasLiveCookState = false
                stopAlarmSound()
                getSystemService(NotificationManager::class.java).cancel(ALARM_NOTIFICATION_ID)
                CookWidgetProvider.clear(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_MARK_PULLED -> {
                isAlarmActive = false
                stopAlarmSound()
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(ALARM_NOTIFICATION_ID)
                if (hasLiveCookState) {
                    val notification = buildNotification(
                        title = lastTitle,
                        coreC = lastCoreC,
                        surfaceC = lastSurfaceC,
                        ambientC = lastAmbientC,
                        targetC = lastTargetC,
                        startC = lastStartC,
                        etaSeconds = -1,
                        stage = "Resting",
                        desiredCookC = lastDesiredCookC,
                        safeCookLabel = lastSafeCookLabel
                    )
                    nm.notify(NOTIFICATION_ID, notification)
                    CookWidgetProvider.update(
                        context = this,
                        title = lastTitle,
                        coreC = lastCoreC,
                        targetC = lastTargetC,
                        etaSeconds = -1,
                        stage = "Resting",
                        desiredCookC = lastDesiredCookC,
                        safeCookLabel = lastSafeCookLabel
                    )
                }
                broadcastUiAction("markPulled")
                return START_STICKY
            }
            ACTION_MUTE_ALARM, ACTION_ALARM_DISMISSED -> {
                isAlarmActive = false
                stopAlarmSound()
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(ALARM_NOTIFICATION_ID)
                broadcastUiAction(intent.getStringExtra(EXTRA_UI_ACTION) ?: "muteAlarm")
                return START_STICKY
            }
            ACTION_SNOOZE_ALARM -> {
                isAlarmActive = false
                stopAlarmSound()
                val nm = getSystemService(NotificationManager::class.java)
                nm.cancel(ALARM_NOTIFICATION_ID)
                val title = intent.getStringExtra(EXTRA_TITLE) ?: lastAlarmTitle
                TimerAlarmScheduler.schedule(
                    context = this,
                    timerId = "snooze_${System.currentTimeMillis()}",
                    label = title,
                    durationSeconds = TimerAlarmHelper.SNOOZE_SECONDS
                )
                return START_STICKY
            }
            ACTION_ALARM -> {
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Cook Alert"
                val message = intent.getStringExtra(EXTRA_MESSAGE) ?: "Target temperature reached!"
                lastAlarmTitle = title
                lastAlarmMessage = message
                startLoopingAlarmSound()
                isAlarmActive = true
                postAlarmNotification(title, message)
                return START_STICKY
            }
            ACTION_UPDATE, ACTION_START -> {
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Live Combustion Cook"
                val coreC = intent.getDoubleExtra(EXTRA_CORE_C, Double.NaN)
                val surfaceC = intent.getDoubleExtra(EXTRA_SURFACE_C, Double.NaN)
                val ambientC = intent.getDoubleExtra(EXTRA_AMBIENT_C, Double.NaN)
                val targetC = intent.getDoubleExtra(EXTRA_TARGET_C, Double.NaN)
                val startC = intent.getDoubleExtra(EXTRA_START_C, Double.NaN)
                val etaSeconds = intent.getIntExtra(EXTRA_ETA_SECONDS, -1)
                val stage = intent.getStringExtra(EXTRA_STAGE) ?: "Cooking"
                val desiredCookC = intent.getDoubleExtra(EXTRA_DESIRED_COOK_C, Double.NaN)
                val safeCookLabel = intent.getStringExtra(EXTRA_SAFECOOK_LABEL).orEmpty()
                lastTitle = title
                lastCoreC = coreC
                lastSurfaceC = surfaceC
                lastAmbientC = ambientC
                lastTargetC = targetC
                lastStartC = startC
                lastDesiredCookC = desiredCookC
                lastSafeCookLabel = safeCookLabel
                hasLiveCookState = true
                val notification = buildNotification(
                    title = title,
                    coreC = coreC,
                    surfaceC = surfaceC,
                    ambientC = ambientC,
                    targetC = targetC,
                    startC = startC,
                    etaSeconds = etaSeconds,
                    stage = stage,
                    desiredCookC = desiredCookC,
                    safeCookLabel = safeCookLabel
                )
                CookWidgetProvider.update(
                    context = this,
                    title = title,
                    coreC = coreC,
                    targetC = targetC,
                    etaSeconds = etaSeconds,
                    stage = stage,
                    desiredCookC = desiredCookC,
                    safeCookLabel = safeCookLabel
                )
                if (intent.action == ACTION_START) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(
                            NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                } else {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun broadcastUiAction(action: String) {
        sendBroadcast(
            Intent(BROADCAST_COOK_ACTION).apply {
                setPackage(packageName)
                putExtra(EXTRA_UI_ACTION, action)
            }
        )
    }

    private fun ensureChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.cook_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = getString(R.string.cook_channel_desc)
                    setShowBadge(false)
                }
            )
        }
        if (nm.getNotificationChannel(ALARM_CHANNEL_ID) == null) {
            val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            nm.createNotificationChannel(
                NotificationChannel(
                    ALARM_CHANNEL_ID,
                    getString(R.string.alarm_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = getString(R.string.alarm_channel_desc)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 450, 200, 450, 200, 650)
                    setSound(
                        alarmSound,
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                }
            )
        }
    }

    private fun startLoopingAlarmSound() {
        stopAlarmSound()
        try {
            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val rt = RingtoneManager.getRingtone(applicationContext, soundUri) ?: return
            rt.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                rt.isLooping = true
            }
            rt.play()
            alarmRingtone = rt
            // Safety auto-stop after 2 minutes so unattended alarms don't ring forever
            alarmHandler.postDelayed(stopAlarmRunnable, 120_000L)
        } catch (_: Exception) {
        }
    }

    private fun stopAlarmSound() {
        isAlarmActive = false
        alarmHandler.removeCallbacks(stopAlarmRunnable)
        try {
            alarmRingtone?.stop()
        } catch (_: Exception) {
        }
        alarmRingtone = null
    }

    private fun postAlarmNotification(title: String, message: String) {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_PATH, "/combustion")
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val muteIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, CookTrackingService::class.java).apply { action = ACTION_MUTE_ALARM },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val snoozeIntent = PendingIntent.getService(
            this,
            12,
            Intent(this, CookTrackingService::class.java).apply {
                action = ACTION_SNOOZE_ALARM
                putExtra(EXTRA_TITLE, title)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val dismissIntent = PendingIntent.getService(
            this,
            13,
            Intent(this, CookTrackingService::class.java).apply { action = ACTION_ALARM_DISMISSED },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = Notification.Builder(this, ALARM_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_probe)
            .setColor("#EF4444".toColorInt())
            .setContentTitle(title)
            .setContentText(message)
            .setContentIntent(openIntent)
            .setDeleteIntent(dismissIntent)
            .setCategory(Notification.CATEGORY_ALARM)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Snooze 2m", snoozeIntent).build())
            .addAction(Notification.Action.Builder(null, "Mute", muteIntent).build())
            .addAction(Notification.Action.Builder(null, "Cancel", dismissIntent).build())
            .extend(
                Notification.WearableExtender()
                    .addAction(Notification.Action.Builder(null, "Snooze 2m", snoozeIntent).build())
                    .addAction(Notification.Action.Builder(null, "Mute", muteIntent).build())
            )
            .build()
        getSystemService(NotificationManager::class.java).notify(ALARM_NOTIFICATION_ID, notif)
    }

    private fun buildNotification(
        title: String,
        coreC: Double,
        surfaceC: Double,
        ambientC: Double,
        targetC: Double,
        startC: Double,
        etaSeconds: Int,
        stage: String,
        desiredCookC: Double = Double.NaN,
        safeCookLabel: String = ""
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_PATH, "/combustion")
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val shortChip = CookNotificationFormatter.formatShortChip(coreC, etaSeconds)
        val contentText = CookNotificationFormatter.formatDetailText(
            coreC = coreC,
            surfaceC = surfaceC,
            ambientC = ambientC,
            targetC = targetC,
            etaSeconds = etaSeconds,
            stage = stage,
            desiredCookC = desiredCookC,
            safeCookLabel = safeCookLabel
        )
        val segments = CookNotificationFormatter.computeSegments(coreC, startC, targetC, stage)

        val markPulledIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, CookTrackingService::class.java).apply { action = ACTION_MARK_PULLED },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CookTrackingService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val isResting = stage.equals("Resting", ignoreCase = true)
        val wearableExtender = Notification.WearableExtender()
            .setContentIcon(R.drawable.ic_stat_probe)
            .setHintHideIcon(false)
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_probe)
            .setColor("#F59E0B".toColorInt())
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
        if (!isResting) {
            builder.addAction(Notification.Action.Builder(null, "Mark Pulled", markPulledIntent).build())
            wearableExtender.addAction(Notification.Action.Builder(null, "Mark Pulled", markPulledIntent).build())
        }
        builder.addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
        wearableExtender.addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
        builder.extend(wearableExtender)

        if (etaSeconds > 0) {
            builder.setWhen(System.currentTimeMillis() + etaSeconds * 1000L)
            builder.setShowWhen(true)
            builder.setUsesChronometer(true)
            builder.setChronometerCountDown(true)
        }

        if (Build.VERSION.SDK_INT >= 36) {
            // Android 16+ multi-segment Live Updates pill (Cook 80% amber -> Rest 20% green)
            val progressStyle = Notification.ProgressStyle()
                .setProgress(segments.totalProgress)
                .setProgressSegments(
                    listOf(
                        Notification.ProgressStyle.Segment(80).setColor("#F59E0B".toColorInt()),
                        Notification.ProgressStyle.Segment(20).setColor("#10B981".toColorInt())
                    )
                )
            builder.setStyle(progressStyle)
            builder.setShortCriticalText(shortChip)
            builder.extras.putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
        } else if (segments.totalProgress > 0) {
            builder.setProgress(100, segments.totalProgress, false)
        }

        return builder.build()
    }

    companion object {
        @Volatile
        var isAlarmActive: Boolean = false

        private const val CHANNEL_ID = "rustrecipes_live_cook"
        private const val ALARM_CHANNEL_ID = "rustrecipes_cook_alarm"
        private const val NOTIFICATION_ID = 4201
        private const val ALARM_NOTIFICATION_ID = 4202
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

        const val BROADCAST_COOK_ACTION = "uk.co.dnewsholme.rustrecipes.COOK_UI_ACTION"
        const val EXTRA_UI_ACTION = "ui_action"
        const val EXTRA_OPEN_PATH = "open_path"

        internal const val ACTION_START = "uk.co.dnewsholme.rustrecipes.COOK_START"
        internal const val ACTION_UPDATE = "uk.co.dnewsholme.rustrecipes.COOK_UPDATE"
        internal const val ACTION_STOP = "uk.co.dnewsholme.rustrecipes.COOK_STOP"
        internal const val ACTION_ALARM = "uk.co.dnewsholme.rustrecipes.COOK_ALARM"
        internal const val ACTION_MARK_PULLED = "uk.co.dnewsholme.rustrecipes.COOK_MARK_PULLED"
        internal const val ACTION_MUTE_ALARM = "uk.co.dnewsholme.rustrecipes.COOK_MUTE_ALARM"
        internal const val ACTION_SNOOZE_ALARM = "uk.co.dnewsholme.rustrecipes.COOK_SNOOZE_ALARM"
        internal const val ACTION_ALARM_DISMISSED = "uk.co.dnewsholme.rustrecipes.COOK_ALARM_DISMISSED"

        internal const val EXTRA_TITLE = "title"
        internal const val EXTRA_MESSAGE = "message"
        internal const val EXTRA_CORE_C = "core_c"
        internal const val EXTRA_SURFACE_C = "surface_c"
        internal const val EXTRA_AMBIENT_C = "ambient_c"
        internal const val EXTRA_TARGET_C = "target_c"
        internal const val EXTRA_START_C = "start_c"
        internal const val EXTRA_ETA_SECONDS = "eta_seconds"
        internal const val EXTRA_STAGE = "stage"
        internal const val EXTRA_DESIRED_COOK_C = "desired_cook_c"
        internal const val EXTRA_SAFECOOK_LABEL = "safecook_label"

        fun startOrUpdate(
            context: Context,
            isStart: Boolean,
            title: String,
            coreC: Double,
            surfaceC: Double,
            ambientC: Double,
            targetC: Double,
            startC: Double,
            etaSeconds: Int,
            stage: String,
            desiredCookC: Double = Double.NaN,
            safeCookLabel: String = ""
        ) {
            val intent = Intent(context, CookTrackingService::class.java).apply {
                action = if (isStart) ACTION_START else ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_CORE_C, coreC)
                putExtra(EXTRA_SURFACE_C, surfaceC)
                putExtra(EXTRA_AMBIENT_C, ambientC)
                putExtra(EXTRA_TARGET_C, targetC)
                putExtra(EXTRA_START_C, startC)
                putExtra(EXTRA_ETA_SECONDS, etaSeconds)
                putExtra(EXTRA_STAGE, stage)
                putExtra(EXTRA_DESIRED_COOK_C, desiredCookC)
                putExtra(EXTRA_SAFECOOK_LABEL, safeCookLabel)
            }
            if (isStart) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }

        fun triggerAlarm(context: Context, title: String, message: String) {
            context.startService(Intent(context, CookTrackingService::class.java).apply {
                action = ACTION_ALARM
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_MESSAGE, message)
            })
        }

        fun muteAlarm(context: Context) {
            try {
                context.startService(Intent(context, CookTrackingService::class.java).apply {
                    action = ACTION_MUTE_ALARM
                })
            } catch (_: Exception) {
                isAlarmActive = false
            }
        }

        fun muteAlarmIfActive(context: Context, uiAction: String = "displayAlarmSilenced"): Boolean {
            if (!isAlarmActive) return false
            return try {
                context.startService(Intent(context, CookTrackingService::class.java).apply {
                    action = ACTION_MUTE_ALARM
                    putExtra(EXTRA_UI_ACTION, uiAction)
                })
                true
            } catch (_: Exception) {
                isAlarmActive = false
                false
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, CookTrackingService::class.java).apply {
                action = ACTION_STOP
            })
        }
    }
}
