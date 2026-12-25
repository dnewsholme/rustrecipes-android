package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleReconnectPolicyTest {

    @Test
    fun manualDisconnect_neverRetries() {
        val decision = BleReconnectPolicy.nextDecision(1, manualDisconnect = true, liveCookActive = true)
        assertFalse(decision.shouldRetry)
        assertEquals(0L, decision.delayMs)
        assertFalse(decision.useAutoConnect)
    }

    @Test
    fun backoff_progressesAndSwitchesToAutoConnectAtAttempt3() {
        val a1 = BleReconnectPolicy.nextDecision(1, manualDisconnect = false, liveCookActive = true)
        val a2 = BleReconnectPolicy.nextDecision(2, manualDisconnect = false, liveCookActive = true)
        val a3 = BleReconnectPolicy.nextDecision(3, manualDisconnect = false, liveCookActive = true)
        val a4 = BleReconnectPolicy.nextDecision(4, manualDisconnect = false, liveCookActive = true)
        val a5 = BleReconnectPolicy.nextDecision(5, manualDisconnect = false, liveCookActive = true)

        assertTrue(a1.shouldRetry && !a1.useAutoConnect && a1.delayMs == 2_000L)
        assertTrue(a2.shouldRetry && !a2.useAutoConnect && a2.delayMs == 4_000L)
        assertTrue(a3.shouldRetry && a3.useAutoConnect && a3.delayMs == 8_000L)
        assertTrue(a4.shouldRetry && a4.useAutoConnect && a4.delayMs == 15_000L)
        assertTrue(a5.shouldRetry && a5.useAutoConnect && a5.delayMs == 30_000L)
    }

    @Test
    fun attemptCaps_differBetweenIdleAndActiveCook() {
        assertFalse(BleReconnectPolicy.nextDecision(BleReconnectPolicy.MAX_IDLE_ATTEMPTS + 1, false, false).shouldRetry)
        assertTrue(BleReconnectPolicy.nextDecision(BleReconnectPolicy.MAX_IDLE_ATTEMPTS + 1, false, true).shouldRetry)
        assertFalse(BleReconnectPolicy.nextDecision(BleReconnectPolicy.MAX_LIVE_COOK_ATTEMPTS + 1, false, true).shouldRetry)
    }
}
