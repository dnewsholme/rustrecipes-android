package uk.co.dnewsholme.rustrecipes

/**
 * Pure formatting helpers for live cook notifications and Android 16+ Live Update pills.
 * Kept free of Android framework dependencies so it runs in fast JVM unit tests.
 */
object CookNotificationFormatter {

    data class CookSegments(val cookProgress: Int, val restProgress: Int, val totalProgress: Int)

    fun computeProgress(coreC: Double, startC: Double, targetC: Double): Int {
        if (coreC.isNaN() || targetC.isNaN()) return 0
        val base = if (!startC.isNaN() && startC < targetC) startC else 20.0
        val span = (targetC - base).coerceAtLeast(1.0)
        return (((coreC - base) / span) * 100.0).toInt().coerceIn(0, 100)
    }

    /**
     * Splits a cook into an 80-point Cooking segment + 20-point Resting segment for
     * multi-segment Android 16+ ProgressStyle notifications.
     */
    fun computeSegments(coreC: Double, startC: Double, targetC: Double, stage: String): CookSegments {
        val normalized = stage.lowercase()
        return if (normalized.contains("rest")) {
            CookSegments(cookProgress = 80, restProgress = 10, totalProgress = 90)
        } else if (normalized.contains("done") || normalized.contains("safe") || normalized.contains("removed")) {
            CookSegments(cookProgress = 80, restProgress = 20, totalProgress = 100)
        } else {
            val pct = computeProgress(coreC, startC, targetC)
            val cookPts = (pct * 80) / 100
            CookSegments(cookProgress = cookPts, restProgress = 0, totalProgress = cookPts)
        }
    }

    fun formatEta(seconds: Int): String {
        if (seconds <= 0) return ""
        val m = (seconds + 30) / 60
        if (m <= 0) return "<1m"
        return if (m >= 60) "${m / 60}h${m % 60}m" else "${m}m"
    }

    fun formatShortChip(coreC: Double, etaSeconds: Int): String = buildString {
        if (!coreC.isNaN()) append(String.format(java.util.Locale.US, "%.0f°", coreC))
        val etaStr = formatEta(etaSeconds)
        if (etaStr.isNotEmpty()) {
            if (isNotEmpty()) append(" · ")
            append(etaStr)
        }
        if (isEmpty()) append("Live")
    }

    fun formatDetailText(
        coreC: Double,
        surfaceC: Double,
        ambientC: Double,
        targetC: Double,
        etaSeconds: Int,
        stage: String,
        desiredCookC: Double = Double.NaN,
        safeCookLabel: String = ""
    ): String {
        val coreStr = if (!coreC.isNaN()) String.format(java.util.Locale.US, "%.1f°C", coreC) else "—"
        val targetStr = when {
            !targetC.isNaN() && !desiredCookC.isNaN() && kotlin.math.abs(desiredCookC - targetC) >= 0.5 ->
                String.format(java.util.Locale.US, "Pull %.0f°C (Cook %.0f°C)", targetC, desiredCookC)
            !targetC.isNaN() ->
                String.format(java.util.Locale.US, "%.0f°C", targetC)
            else -> ""
        }
        val etaStr = formatEta(etaSeconds)

        val parts = mutableListOf<String>()
        parts.add(stage.ifBlank { "Cooking" })
        parts.add("Core $coreStr" + if (targetStr.isNotEmpty()) " → $targetStr" else "")
        if (!surfaceC.isNaN()) parts.add(String.format(java.util.Locale.US, "Surf %.1f°C", surfaceC))
        if (!ambientC.isNaN()) parts.add(String.format(java.util.Locale.US, "Amb %.0f°C", ambientC))
        if (etaStr.isNotEmpty()) parts.add("ETA $etaStr")
        if (safeCookLabel.isNotBlank()) parts.add("SafeCook: ${safeCookLabel.trim()}")
        return parts.joinToString(" · ")
    }
}
