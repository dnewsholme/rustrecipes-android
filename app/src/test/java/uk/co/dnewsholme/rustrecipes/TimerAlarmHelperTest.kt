package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerAlarmHelperTest {

    @Test
    fun notificationIdForTimer_isDeterministicAndInDedicatedRange() {
        val id1 = TimerAlarmHelper.notificationIdForTimer("abc123")
        val id2 = TimerAlarmHelper.notificationIdForTimer("abc123")
        assertEquals(id1, id2)
        assertTrue(id1 in 5000..5999)
    }

    @Test
    fun clampDurationSeconds_boundsValuesSafely() {
        assertEquals(1L, TimerAlarmHelper.clampDurationSeconds(0L))
        assertEquals(1L, TimerAlarmHelper.clampDurationSeconds(-10L))
        assertEquals(120L, TimerAlarmHelper.clampDurationSeconds(120L))
        assertEquals(86400L, TimerAlarmHelper.clampDurationSeconds(999999L))
    }

    @Test
    fun formatCountdownLabel_fallsBackWhenBlank() {
        assertEquals("Cooking Timer", TimerAlarmHelper.formatCountdownLabel("   "))
        assertEquals("Rest Steak", TimerAlarmHelper.formatCountdownLabel("  Rest Steak  "))
    }
}
