package uk.co.dnewsholme.rustrecipes

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CookWidgetProviderTest {

    @Test
    fun updateAndClear_persistWidgetStateAndRunOnUpdate() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val prefs = context.getSharedPreferences("cook_widget_prefs", Context.MODE_PRIVATE)

        CookWidgetProvider.update(
            context = context,
            title = "Brisket",
            coreC = 88.5,
            targetC = 93.0,
            etaSeconds = 1200,
            stage = "Cooking"
        )
        assertEquals("Brisket", prefs.getString("title", null))
        assertTrue(prefs.getString("body", "").orEmpty().contains("88.5°C"))

        val manager = AppWidgetManager.getInstance(context)
        CookWidgetProvider().onUpdate(context, manager, intArrayOf(1))

        CookWidgetProvider.clear(context)
        assertEquals("RustRecipes", prefs.getString("title", null))
        assertEquals("No active cook", prefs.getString("body", null))
    }
}
