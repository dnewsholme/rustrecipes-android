package uk.co.dnewsholme.rustrecipes

/**
 * Pure policy deciding GATT auto-reconnect backoff and autoConnect mode when a Combustion
 * probe temporarily drops out of Bluetooth range.
 */
object BleReconnectPolicy {
    const val MAX_IDLE_ATTEMPTS = 10
    const val MAX_LIVE_COOK_ATTEMPTS = 120

    data class ReconnectDecision(
        val shouldRetry: Boolean,
        val delayMs: Long,
        val useAutoConnect: Boolean
    )

    fun nextDecision(
        attempt: Int,
        manualDisconnect: Boolean,
        liveCookActive: Boolean
    ): ReconnectDecision {
        if (manualDisconnect || attempt <= 0) {
            return ReconnectDecision(shouldRetry = false, delayMs = 0L, useAutoConnect = false)
        }
        val maxAttempts = if (liveCookActive) MAX_LIVE_COOK_ATTEMPTS else MAX_IDLE_ATTEMPTS
        if (attempt > maxAttempts) {
            return ReconnectDecision(shouldRetry = false, delayMs = 0L, useAutoConnect = false)
        }
        val delayMs = when (attempt) {
            1 -> 2_000L
            2 -> 4_000L
            3 -> 8_000L
            4 -> 15_000L
            else -> 30_000L
        }
        return ReconnectDecision(
            shouldRetry = true,
            delayMs = delayMs,
            useAutoConnect = attempt >= 3
        )
    }
}
