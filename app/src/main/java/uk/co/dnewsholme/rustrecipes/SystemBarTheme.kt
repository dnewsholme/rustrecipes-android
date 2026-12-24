package uk.co.dnewsholme.rustrecipes

/**
 * Pure JVM helpers for system bar theming and background sync interval clamping.
 */
object SystemBarTheme {

    fun parseHexColor(raw: String?): Int? {
        val clean = raw?.trim()?.removePrefix("#") ?: return null
        if (clean.length != 6) return null
        return try {
            (0xFF000000L or clean.toLong(16)).toInt()
        } catch (_: Exception) {
            null
        }
    }

    fun isLightColor(argb: Int): Boolean {
        val r = ((argb shr 16) and 0xFF) / 255.0
        val g = ((argb shr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        val luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
        return luminance > 0.5
    }

    /**
     * 0 disables periodic background sync; otherwise clamped between 1 and 24 hours.
     */
    fun clampSyncIntervalHours(hours: Long): Long {
        return when {
            hours <= 0L -> 0L
            hours > 24L -> 24L
            else -> hours
        }
    }
}
