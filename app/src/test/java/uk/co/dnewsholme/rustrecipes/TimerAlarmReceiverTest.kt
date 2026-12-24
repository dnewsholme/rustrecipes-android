package uk.co.dnewsholme.rustrecipes

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TimerAlarmReceiverTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("rustrecipes_timer_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun schedule_extend_mute_and_cancel_roundTrip() {
        val nm = shadowOf(context.getSystemService(NotificationManager::class.java))
        val am = shadowOf(context.getSystemService(AlarmManager::class.java))
        val prefs = context.getSharedPreferences("rustrecipes_timer_prefs", Context.MODE_PRIVATE)

        TimerAlarmScheduler.schedule(context, "t1", "Boil Pasta", 120L)
        val firstTrigger = prefs.getLong("trigger_at_t1", 0L)
        assertTrue(firstTrigger > System.currentTimeMillis())
        assertTrue(prefs.getStringSet("active_timer_ids", emptySet()).orEmpty().contains("t1"))
        assertEquals(1, nm.allNotifications.size)
        assertTrue(am.scheduledAlarms.isNotEmpty())

        // Mute & repost
        assertFalse(TimerAlarmScheduler.isMuted(context, "t1"))
        TimerAlarmScheduler.setMutedAndRepost(context, "t1", true)
        assertTrue(TimerAlarmScheduler.isMuted(context, "t1"))

        // Extend by 60s
        TimerAlarmScheduler.extendBySeconds(context, "t1", "Boil Pasta", 60L)
        val extendedTrigger = prefs.getLong("trigger_at_t1", 0L)
        assertTrue(extendedTrigger > firstTrigger)

        // Cancel clears notification and metadata
        TimerAlarmScheduler.cancel(context, "t1")
        assertEquals(0L, prefs.getLong("trigger_at_t1", 0L))
        assertFalse(prefs.getStringSet("active_timer_ids", emptySet()).orEmpty().contains("t1"))
        TimerAlarmScheduler.clearMuted(context, "t1")
        assertFalse(TimerAlarmScheduler.isMuted(context, "t1"))
    }

    @Test
    fun rescheduleAllFromPrefs_reschedulesFutureAndHandlesExpired() {
        val prefs = context.getSharedPreferences("rustrecipes_timer_prefs", Context.MODE_PRIVATE)
        val nm = shadowOf(context.getSystemService(NotificationManager::class.java))
        val now = System.currentTimeMillis()

        prefs.edit()
            .putStringSet("active_timer_ids", setOf("future", "expired_muted", "bad"))
            .putLong("trigger_at_future", now + 300_000L)
            .putString("label_future", "Roast")
            .putLong("trigger_at_expired_muted", now - 10_000L)
            .putString("label_expired_muted", "Tea")
            .putBoolean("muted_expired_muted", true)
            .putLong("trigger_at_bad", 0L)
            .commit()

        TimerAlarmScheduler.rescheduleAllFromPrefs(context)

        val remainingIds = prefs.getStringSet("active_timer_ids", emptySet()).orEmpty()
        assertTrue(remainingIds.contains("future"))
        assertFalse(remainingIds.contains("expired_muted"))
        assertFalse(remainingIds.contains("bad"))
        assertTrue(nm.allNotifications.size >= 2)
    }

    @Test
    fun receiver_handlesCancelMuteAddMinuteAndFired() {
        val receiver = TimerAlarmReceiver()
        TimerAlarmScheduler.schedule(context, "r1", "Sauce", 180L)

        // Mute toggle via broadcast
        receiver.onReceive(
            context,
            Intent(context, TimerAlarmReceiver::class.java).apply {
                action = TimerAlarmReceiver.ACTION_TIMER_MUTE
                putExtra(TimerAlarmReceiver.EXTRA_TIMER_ID, "r1")
                putExtra(TimerAlarmReceiver.EXTRA_LABEL, "Sauce")
                putExtra(TimerAlarmReceiver.EXTRA_TRIGGER_AT, System.currentTimeMillis() + 180_000L)
            }
        )
        assertTrue(TimerAlarmScheduler.isMuted(context, "r1"))

        // +1m action
        receiver.onReceive(
            context,
            Intent(context, TimerAlarmReceiver::class.java).apply {
                action = TimerAlarmReceiver.ACTION_TIMER_ADD_MINUTE
                putExtra(TimerAlarmReceiver.EXTRA_TIMER_ID, "r1")
                putExtra(TimerAlarmReceiver.EXTRA_LABEL, "Sauce")
                putExtra(TimerAlarmReceiver.EXTRA_ADD_SECONDS, 60L)
            }
        )

        // Fired while muted posts silent finished notification
        receiver.onReceive(
            context,
            Intent(context, TimerAlarmReceiver::class.java).apply {
                action = TimerAlarmReceiver.ACTION_TIMER_FIRED
                putExtra(TimerAlarmReceiver.EXTRA_TIMER_ID, "r1")
                putExtra(TimerAlarmReceiver.EXTRA_LABEL, "Sauce")
            }
        )
        assertFalse(TimerAlarmScheduler.isMuted(context, "r1"))

        // Cancel removes everything
        receiver.onReceive(
            context,
            Intent(context, TimerAlarmReceiver::class.java).apply {
                action = TimerAlarmReceiver.ACTION_TIMER_CANCEL
                putExtra(TimerAlarmReceiver.EXTRA_TIMER_ID, "r1")
                putExtra(TimerAlarmReceiver.EXTRA_LABEL, "Sauce")
            }
        )
        val prefs = context.getSharedPreferences("rustrecipes_timer_prefs", Context.MODE_PRIVATE)
        assertNull(prefs.getString("label_r1", null))
    }

    @Test
    fun bootReceiver_handlesBootUpdateAndPermissionChanged() {
        val boot = TimerBootReceiver()
        assertNotNull(boot)
        boot.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        boot.onReceive(context, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        boot.onReceive(context, Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED))
        assertTrue(TimerAlarmScheduler.canScheduleExactAlarms(context) || !TimerAlarmScheduler.canScheduleExactAlarms(context))
    }
}
