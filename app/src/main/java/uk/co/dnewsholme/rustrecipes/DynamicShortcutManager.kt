package uk.co.dnewsholme.rustrecipes

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Manages the 2 dynamic Android launcher shortcut slots (paired with 2 static shortcuts
 * in shortcuts.xml for 4 total visible shortcuts on standard launchers).
 */
object DynamicShortcutManager {
    private const val MAX_DYNAMIC = 2
    private const val MAX_SHORT_LABEL = 25
    private const val MAX_LONG_LABEL = 50
    private val ID_SANITIZE = Regex("[^A-Za-z0-9_-]")

    data class ShortcutSpec(
        val id: String,
        val label: String,
        val path: String,
        val isMealPlan: Boolean = false
    )

    fun parseShortcutsJson(json: String, maxCount: Int = MAX_DYNAMIC): List<ShortcutSpec> {
        if (json.isBlank() || maxCount <= 0) return emptyList()
        return try {
            val arr = JSONArray(json)
            val seen = HashSet<String>()
            val out = ArrayList<ShortcutSpec>()
            for (i in 0 until arr.length()) {
                if (out.size >= maxCount) break
                val obj = arr.optJSONObject(i) ?: continue
                val rawId = obj.optString("id", "").trim()
                val safeId = ID_SANITIZE.replace(rawId, "_").trim('_')
                val label = obj.optString("title", obj.optString("label", "")).trim()
                val path = obj.optString("path", "").trim()
                if (safeId.isEmpty() || label.isEmpty() || !path.startsWith("/")) continue
                if (!seen.add(safeId)) continue
                val kind = obj.optString("kind", "").trim().lowercase()
                out.add(
                    ShortcutSpec(
                        id = safeId,
                        label = label,
                        path = path,
                        isMealPlan = kind == "meal" || kind == "meal_plan"
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun extractTodaysMealShortcut(mealPlanJson: String, todayIso: String): ShortcutSpec? {
        if (mealPlanJson.isBlank() || todayIso.isBlank()) return null
        return try {
            val trimmed = mealPlanJson.trim()
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val obj = JSONObject(trimmed)
                obj.optJSONArray("meals") ?: return null
            }
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val date = item.optString("date", "").trim()
                if (!date.startsWith(todayIso)) continue
                val recipeId = item.optString("recipe_id", "").trim()
                val title = item.optString("recipe_title", item.optString("title", "")).trim()
                if (recipeId.isEmpty() || title.isEmpty()) continue
                return ShortcutSpec(
                    id = "tonight_meal",
                    label = "Tonight: $title",
                    path = "/recipe/$recipeId",
                    isMealPlan = true
                )
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun fallbackSpecs(context: Context): List<ShortcutSpec> = listOf(
        ShortcutSpec("meal_plan", context.getString(R.string.shortcut_meal_plan), "/meal-plan"),
        ShortcutSpec("temps", context.getString(R.string.shortcut_temps), "/temps")
    )

    fun ensureDefaultsIfEmpty(context: Context) {
        try {
            if (ShortcutManagerCompat.getDynamicShortcuts(context).isEmpty()) {
                applySpecs(context, fallbackSpecs(context))
            }
        } catch (_: Exception) {
        }
    }

    fun updateFromJson(context: Context, shortcutsJson: String) {
        val parsed = parseShortcutsJson(shortcutsJson, MAX_DYNAMIC)
        applySpecs(context, parsed)
    }

    fun updateFromBackgroundMealPlan(
        context: Context,
        mealPlanJson: String,
        todayIso: String = LocalDate.now().toString()
    ) {
        val tonight = extractTodaysMealShortcut(mealPlanJson, todayIso) ?: return
        try {
            val existing = ShortcutManagerCompat.getDynamicShortcuts(context)
                .filter { it.id != tonight.id && it.id != "meal_plan" }
                .mapNotNull { info ->
                    val path = info.intent.getStringExtra(CookTrackingService.EXTRA_OPEN_PATH) ?: return@mapNotNull null
                    ShortcutSpec(info.id, info.shortLabel.toString(), path)
                }
            applySpecs(context, listOf(tonight) + existing)
        } catch (_: Exception) {
        }
    }

    private fun applySpecs(context: Context, primary: List<ShortcutSpec>) {
        try {
            val merged = ArrayList<ShortcutSpec>()
            val seen = HashSet<String>()
            for (spec in primary + fallbackSpecs(context)) {
                if (merged.size >= MAX_DYNAMIC) break
                if (seen.add(spec.id)) {
                    merged.add(spec)
                }
            }
            val infos = merged.map { spec ->
                val shortLabel = spec.label.take(MAX_SHORT_LABEL)
                val longLabel = spec.label.take(MAX_LONG_LABEL)
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra(CookTrackingService.EXTRA_OPEN_PATH, spec.path)
                }
                ShortcutInfoCompat.Builder(context, spec.id)
                    .setShortLabel(shortLabel)
                    .setLongLabel(longLabel)
                    .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                    .setIntent(launchIntent)
                    .build()
            }
            ShortcutManagerCompat.setDynamicShortcuts(context, infos)
            merged.firstOrNull()?.let { ShortcutManagerCompat.reportShortcutUsed(context, it.id) }
        } catch (_: Exception) {
        }
    }
}
