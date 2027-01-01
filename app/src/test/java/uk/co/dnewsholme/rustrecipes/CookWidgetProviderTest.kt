package uk.co.dnewsholme.rustrecipes

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CookWidgetProviderTest {

    @Test
    fun updateAndClear_persistWidgetStateAndRunOnUpdate() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val prefs = context.getSharedPreferences("cook_widget_prefs", Context.MODE_PRIVATE)
        val manager = AppWidgetManager.getInstance(context)
        val widgetId = shadowOf(manager).createWidget(CookWidgetProvider::class.java, R.layout.widget_live_cook)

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

        CookWidgetProvider().onUpdate(context, manager, intArrayOf(widgetId))

        CookWidgetProvider.clear(context)
        assertEquals("RustRecipes", prefs.getString("title", null))
        assertEquals("No active cook", prefs.getString("body", null))
    }

    @Test
    fun update_includesDesiredCookAndSafeCookLabel() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val prefs = context.getSharedPreferences("cook_widget_prefs", Context.MODE_PRIVATE)

        CookWidgetProvider.update(
            context = context,
            title = "Lamb Roast",
            coreC = 42.5,
            targetC = 51.0,
            etaSeconds = 900,
            stage = "Cooking",
            desiredCookC = 60.0,
            safeCookLabel = "Lamb Cuts"
        )
        assertEquals("Lamb Roast", prefs.getString("title", null))
        val body = prefs.getString("body", "").orEmpty()
        assertTrue(body.contains("51°C/60°C"))
        assertTrue(body.contains("Lamb Cuts"))
    }
}
