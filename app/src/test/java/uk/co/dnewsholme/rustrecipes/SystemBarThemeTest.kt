package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemBarThemeTest {

    @Test
    fun parseHexColor_acceptsSixDigitHexWithOrWithoutHash() {
        assertEquals(0xFF0F1115.toInt(), SystemBarTheme.parseHexColor("#0f1115"))
        assertEquals(0xFFF8FAFC.toInt(), SystemBarTheme.parseHexColor("F8FAFC"))
        assertNull(SystemBarTheme.parseHexColor("#fff"))
        assertNull(SystemBarTheme.parseHexColor("not-a-color"))
        assertNull(SystemBarTheme.parseHexColor(null))
    }

    @Test
    fun isLightColor_distinguishesLightAndDarkThemes() {
        assertFalse(SystemBarTheme.isLightColor(0xFF0F1115.toInt())) // dark
        assertFalse(SystemBarTheme.isLightColor(0xFF2E3440.toInt())) // nord
        assertTrue(SystemBarTheme.isLightColor(0xFFF8FAFC.toInt()))  // light
        assertTrue(SystemBarTheme.isLightColor(0xFFF4F1EA.toInt()))  // botanical
    }

    @Test
    fun clampSyncIntervalHours_handlesZeroAndBounds() {
        assertEquals(0L, SystemBarTheme.clampSyncIntervalHours(0L))
        assertEquals(0L, SystemBarTheme.clampSyncIntervalHours(-3L))
        assertEquals(3L, SystemBarTheme.clampSyncIntervalHours(3L))
        assertEquals(24L, SystemBarTheme.clampSyncIntervalHours(48L))
    }
}
