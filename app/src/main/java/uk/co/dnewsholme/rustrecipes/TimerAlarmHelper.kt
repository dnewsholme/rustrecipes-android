package uk.co.dnewsholme.rustrecipes

import kotlin.math.abs

/**
 * Pure JVM helpers for scheduling cooking timers and snooze intervals.
 */
object TimerAlarmHelper {
    const val SNOOZE_SECONDS = 120L

    fun notificationIdForTimer(timerId: String): Int {
        val hash = abs(timerId.hashCode())
        return 5000 + (hash % 1000)
    }

    fun clampDurationSeconds(seconds: Long): Long {
        return seconds.coerceIn(1L, 24L * 3600L)
    }

    fun formatCountdownLabel(label: String): String {
        val clean = label.trim()
        return if (clean.isEmpty()) "Cooking Timer" else clean
    }
}
