package uk.co.dnewsholme.rustrecipes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

/**
 * Foreground service keeping native BluetoothGatt cooking sessions alive with the screen off.
 * On Android 16+ (API 36), opts into Live Updates (promoted ongoing notifications) with a
 * status bar pill showing live core temp / predicted ETA and a ProgressStyle cook progress bar.
 */
class CookTrackingService : Service() {

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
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
                val notification = buildNotification(
                    title = title,
                    coreC = coreC,
                    surfaceC = surfaceC,
                    ambientC = ambientC,
                    targetC = targetC,
                    startC = startC,
                    etaSeconds = etaSeconds,
                    stage = stage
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
                    val nm = getSystemService(NotificationManager::class.java)
                    nm.notify(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.cook_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.cook_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        title: String,
        coreC: Double,
        surfaceC: Double,
        ambientC: Double,
        targetC: Double,
        startC: Double,
        etaSeconds: Int,
        stage: String
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val etaSecondsVal = etaSeconds
        val shortChip = CookNotificationFormatter.formatShortChip(coreC, etaSecondsVal)
        val contentText = CookNotificationFormatter.formatDetailText(
            coreC = coreC,
            surfaceC = surfaceC,
            ambientC = ambientC,
            targetC = targetC,
            etaSeconds = etaSecondsVal,
            stage = stage
        )

        val progressMax = 100
        val progressVal = CookNotificationFormatter.computeProgress(coreC, startC, targetC)

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CookTrackingService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_probe)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())

        if (etaSeconds > 0) {
            builder.setWhen(System.currentTimeMillis() + etaSeconds * 1000L)
            builder.setShowWhen(true)
            builder.setUsesChronometer(true)
            builder.setChronometerCountDown(true)
        }

        if (Build.VERSION.SDK_INT >= 36) {
            // Android 16+ Live Updates (promoted ongoing notification chip + ProgressStyle bar)
            val progressStyle = Notification.ProgressStyle()
                .setProgress(progressVal)
                .setProgressSegments(
                    listOf(Notification.ProgressStyle.Segment(progressMax))
                )
            builder.setStyle(progressStyle)
            builder.setShortCriticalText(shortChip)
            builder.extras.putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
        } else if (progressVal > 0) {
            builder.setProgress(progressMax, progressVal, false)
        }

        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "rustrecipes_live_cook"
        private const val NOTIFICATION_ID = 4201
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

        private const val ACTION_START = "uk.co.dnewsholme.rustrecipes.COOK_START"
        private const val ACTION_UPDATE = "uk.co.dnewsholme.rustrecipes.COOK_UPDATE"
        private const val ACTION_STOP = "uk.co.dnewsholme.rustrecipes.COOK_STOP"

        private const val EXTRA_TITLE = "title"
        private const val EXTRA_CORE_C = "core_c"
        private const val EXTRA_SURFACE_C = "surface_c"
        private const val EXTRA_AMBIENT_C = "ambient_c"
        private const val EXTRA_TARGET_C = "target_c"
        private const val EXTRA_START_C = "start_c"
        private const val EXTRA_ETA_SECONDS = "eta_seconds"
        private const val EXTRA_STAGE = "stage"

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
            stage: String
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
            }
            if (isStart) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, CookTrackingService::class.java).apply {
                action = ACTION_STOP
            })
        }
    }
}
