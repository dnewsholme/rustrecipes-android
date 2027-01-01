package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Test

class CookNotificationFormatterTest {

    @Test
    fun computeProgress_interpolatesAndClamps() {
        assertEquals(0, CookNotificationFormatter.computeProgress(20.0, 20.0, 60.0))
        assertEquals(50, CookNotificationFormatter.computeProgress(40.0, 20.0, 60.0))
        assertEquals(100, CookNotificationFormatter.computeProgress(60.0, 20.0, 60.0))
        assertEquals(100, CookNotificationFormatter.computeProgress(72.0, 20.0, 60.0))
        assertEquals(0, CookNotificationFormatter.computeProgress(10.0, 20.0, 60.0))
    }

    @Test
    fun computeProgress_handlesMissingValuesAndBadStart() {
        assertEquals(0, CookNotificationFormatter.computeProgress(Double.NaN, 20.0, 60.0))
        assertEquals(0, CookNotificationFormatter.computeProgress(40.0, 20.0, Double.NaN))
        // If startC is missing or >= targetC, falls back to 20°C baseline
        assertEquals(50, CookNotificationFormatter.computeProgress(40.0, Double.NaN, 60.0))
        assertEquals(50, CookNotificationFormatter.computeProgress(40.0, 70.0, 60.0))
    }

    @Test
    fun formatEta_formatsMinutesAndHours() {
        assertEquals("", CookNotificationFormatter.formatEta(-1))
        assertEquals("", CookNotificationFormatter.formatEta(0))
        assertEquals("<1m", CookNotificationFormatter.formatEta(10))
        assertEquals("1m", CookNotificationFormatter.formatEta(45))
        assertEquals("12m", CookNotificationFormatter.formatEta(720))
        assertEquals("1h5m", CookNotificationFormatter.formatEta(3900))
    }

    @Test
    fun formatShortChip_buildsCompactStatusBarPillText() {
        assertEquals("54° · 12m", CookNotificationFormatter.formatShortChip(54.2, 720))
        assertEquals("54°", CookNotificationFormatter.formatShortChip(54.2, -1))
        assertEquals("12m", CookNotificationFormatter.formatShortChip(Double.NaN, 720))
        assertEquals("Live", CookNotificationFormatter.formatShortChip(Double.NaN, 0))
    }

    @Test
    fun formatDetailText_includesAvailableFields() {
        val full = CookNotificationFormatter.formatDetailText(
            coreC = 54.2,
            surfaceC = 68.5,
            ambientC = 121.0,
            targetC = 60.0,
            etaSeconds = 720,
            stage = "Cooking"
        )
        assertEquals("Cooking · Core 54.2°C → 60°C · Surf 68.5°C · Amb 121°C · ETA 12m", full)

        val minimal = CookNotificationFormatter.formatDetailText(
            coreC = Double.NaN,
            surfaceC = Double.NaN,
            ambientC = Double.NaN,
            targetC = Double.NaN,
            etaSeconds = -1,
            stage = ""
        )
        assertEquals("Cooking · Core —", minimal)
    }

    @Test
    fun computeSegments_splitsCookAndRestStages() {
        val heating = CookNotificationFormatter.computeSegments(40.0, 20.0, 60.0, "Cooking")
        assertEquals(40, heating.cookProgress)
        assertEquals(0, heating.restProgress)
        assertEquals(40, heating.totalProgress)

        val resting = CookNotificationFormatter.computeSegments(61.0, 20.0, 60.0, "Resting")
        assertEquals(80, resting.cookProgress)
        assertEquals(90, resting.totalProgress)

        val done = CookNotificationFormatter.computeSegments(63.0, 20.0, 60.0, "Safe")
        assertEquals(100, done.totalProgress)
    }

    @Test
    fun formatDetailText_includesDesiredCookAndSafeCookLabel() {
        val text = CookNotificationFormatter.formatDetailText(
            coreC = 42.5,
            surfaceC = Double.NaN,
            ambientC = Double.NaN,
            targetC = 51.0,
            etaSeconds = -1,
            stage = "Cooking",
            desiredCookC = 60.0,
            safeCookLabel = "Lamb Cuts"
        )
        assertEquals("Cooking · Core 42.5°C → Pull 51°C (Cook 60°C) · SafeCook: Lamb Cuts", text)
    }
}
