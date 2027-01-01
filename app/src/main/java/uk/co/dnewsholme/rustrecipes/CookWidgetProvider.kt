package uk.co.dnewsholme.rustrecipes

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.edit

/**
 * Compact 2x1 home screen widget displaying the active live Combustion cook
 * (title, core temp, target, ETA) and launching straight into /combustion on tap.
 */
class CookWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val title = prefs.getString(KEY_TITLE, "RustRecipes") ?: "RustRecipes"
        val body = prefs.getString(KEY_BODY, "No active cook") ?: "No active cook"
        for (id in widgetIds) {
            manager.updateAppWidget(id, buildViews(context, title, body))
        }
    }

    companion object {
        private const val PREFS_NAME = "cook_widget_prefs"
        private const val KEY_TITLE = "title"
        private const val KEY_BODY = "body"

        fun update(
            context: Context,
            title: String,
            coreC: Double,
            targetC: Double,
            etaSeconds: Int,
            stage: String,
            desiredCookC: Double = Double.NaN,
            safeCookLabel: String = ""
        ) {
            val coreText = if (!coreC.isNaN()) String.format(java.util.Locale.US, "%.1f°C", coreC) else "—"
            val targetText = when {
                !targetC.isNaN() && !desiredCookC.isNaN() && kotlin.math.abs(desiredCookC - targetC) >= 0.5 ->
                    String.format(java.util.Locale.US, " → %.0f°C/%.0f°C", targetC, desiredCookC)
                !targetC.isNaN() ->
                    String.format(java.util.Locale.US, " → %.0f°C", targetC)
                else -> ""
            }
            val eta = CookNotificationFormatter.formatEta(etaSeconds)
            val body = buildString {
                append(stage.ifBlank { "Cooking" })
                append(" · ")
                append(coreText)
                append(targetText)
                if (eta.isNotEmpty()) append(" · $eta")
                if (safeCookLabel.isNotBlank()) append(" · ${safeCookLabel.trim()}")
            }
            saveAndPush(context, title, body)
        }

        fun clear(context: Context) {
            saveAndPush(context, "RustRecipes", "No active cook")
        }

        private fun saveAndPush(context: Context, title: String, body: String) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                putString(KEY_TITLE, title)
                putString(KEY_BODY, body)
            }

            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, CookWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context, title, body)
            for (id in ids) {
                manager.updateAppWidget(id, views)
            }
        }

        private fun buildViews(context: Context, title: String, body: String): RemoteViews {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(CookTrackingService.EXTRA_OPEN_PATH, "/combustion")
            }
            val pending = PendingIntent.getActivity(
                context,
                90,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            return RemoteViews(context.packageName, R.layout.widget_live_cook).apply {
                setTextViewText(R.id.widget_title, title)
                setTextViewText(R.id.widget_body, body)
                setOnClickPendingIntent(R.id.widget_root, pending)
            }
        }
    }
}
