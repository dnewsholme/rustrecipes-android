package uk.co.dnewsholme.rustrecipes

import android.content.Context
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DynamicShortcutManagerTest {

    @Test
    fun parseShortcutsJson_sanitizesDeduplicatesAndCaps() {
        val json = """
            [
              {"id":"meal 1","title":"Tonight: Curry","path":"/recipe/curry","kind":"meal"},
              {"id":"meal 1","title":"Duplicate","path":"/recipe/dup"},
              {"id":"recent_2","title":"Sourdough Bread","path":"/recipe/sourdough"},
              {"id":"recent_3","title":"Ignored Third","path":"/recipe/three"},
              {"id":"bad_path","title":"Bad","path":"recipe/no-slash"}
            ]
        """.trimIndent()
        val parsed = DynamicShortcutManager.parseShortcutsJson(json, maxCount = 2)
        assertEquals(2, parsed.size)
        assertEquals("meal_1", parsed[0].id)
        assertTrue(parsed[0].isMealPlan)
        assertEquals("recent_2", parsed[1].id)
        assertEquals("/recipe/sourdough", parsed[1].path)

        assertTrue(DynamicShortcutManager.parseShortcutsJson("not-json").isEmpty())
    }

    @Test
    fun extractTodaysMealShortcut_handlesArrayAndObject() {
        val objJson = """{"meals":[{"date":"2026-12-25","recipe_id":"pie","recipe_title":"Shepherd's Pie"}]}"""
        val match = DynamicShortcutManager.extractTodaysMealShortcut(objJson, "2026-12-25")
        assertNotNull(match)
        assertEquals("tonight_meal", match?.id)
        assertEquals("/recipe/pie", match?.path)
        assertTrue(match?.label?.contains("Shepherd's Pie") == true)

        val arrJson = """[{"date":"2026-12-24","recipe_id":"old","title":"Old Meal"}]"""
        assertNull(DynamicShortcutManager.extractTodaysMealShortcut(arrJson, "2026-12-25"))
        assertNotNull(DynamicShortcutManager.extractTodaysMealShortcut(arrJson, "2026-12-24"))
    }

    @Test
    fun updateFromJson_andDefaults_populateDynamicShortcuts() {
        val context: Context = ApplicationProvider.getApplicationContext()
        DynamicShortcutManager.ensureDefaultsIfEmpty(context)
        val defaults = ShortcutManagerCompat.getDynamicShortcuts(context)
        assertEquals(2, defaults.size)

        DynamicShortcutManager.updateFromJson(
            context,
            """[{"id":"recent_1","title":"Roast Chicken","path":"/recipe/roast"}]"""
        )
        val updated = ShortcutManagerCompat.getDynamicShortcuts(context)
        assertEquals(2, updated.size)
        assertEquals("recent_1", updated[0].id)
    }
}
