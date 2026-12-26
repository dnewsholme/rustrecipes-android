package uk.co.dnewsholme.rustrecipes

import android.content.Context
import androidx.core.content.edit
import android.webkit.CookieManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager worker that refreshes cached recipes and meal plan JSON in the background
 * using the user's saved server URL and WebView session cookies.
 */
class BackgroundSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawServerUrl = prefs.getString(KEY_SERVER_URL, null) ?: return@withContext Result.success()
        val serverUrl = ServerUrlValidator.normalizeHttpsUrl(rawServerUrl)
            ?: return@withContext Result.success()

        val cookie = try {
            CookieManager.getInstance().getCookie(serverUrl)
        } catch (_: Exception) {
            null
        }

        val recipesJson = fetchJson("$serverUrl/api/v1/recipes", cookie)
        val mealPlanJson = fetchJson("$serverUrl/api/v1/meal-plan", cookie)
        val shoppingListJson = fetchJson("$serverUrl/api/v1/shopping-list", cookie)

        if (recipesJson == null && mealPlanJson == null && shoppingListJson == null) {
            return@withContext Result.retry()
        }

        prefs.edit {
            if (recipesJson != null) putString(KEY_BG_RECIPES_JSON, recipesJson)
            if (mealPlanJson != null) putString(KEY_BG_MEAL_PLAN_JSON, mealPlanJson)
            if (shoppingListJson != null) putString(KEY_BG_SHOPPING_LIST_JSON, shoppingListJson)
            putLong(KEY_LAST_BG_SYNC_AT, System.currentTimeMillis())
            putBoolean(KEY_BG_SYNC_DIRTY, true)
        }

        if (mealPlanJson != null) {
            DynamicShortcutManager.updateFromBackgroundMealPlan(applicationContext, mealPlanJson)
        }

        Result.success()
    }

    private fun fetchJson(urlStr: String, cookie: String?): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/json")
                if (!cookie.isNullOrBlank()) {
                    setRequestProperty("Cookie", cookie)
                }
            }
            try {
                if (conn.responseCode !in 200..299) return null
                val contentType = conn.contentType?.lowercase().orEmpty()
                if (!contentType.contains("json")) return null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0L
                conn.inputStream.use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        total += read
                        if (total > MAX_RESPONSE_BYTES) return null
                        out.write(buf, 0, read)
                    }
                }
                out.toString(Charsets.UTF_8.name())
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 10L * 1024L * 1024L
        const val PREFS_NAME = "rustrecipes_prefs"
        const val KEY_SERVER_URL = "server_url"
        const val KEY_BG_SYNC_INTERVAL_HOURS = "bg_sync_interval_hours"
        const val KEY_LAST_BG_SYNC_AT = "last_bg_sync_at"
        const val KEY_BG_RECIPES_JSON = "bg_cached_recipes_json"
        const val KEY_BG_MEAL_PLAN_JSON = "bg_cached_meal_plan_json"
        const val KEY_BG_SHOPPING_LIST_JSON = "bg_cached_shopping_list_json"
        const val KEY_BG_SYNC_DIRTY = "bg_sync_dirty"
        const val DEFAULT_INTERVAL_HOURS = 3L
    }
}

object BackgroundSyncScheduler {
    private const val PERIODIC_WORK_NAME = "rustrecipes_periodic_bg_sync"
    private const val ONE_TIME_WORK_NAME = "rustrecipes_immediate_bg_sync"

    fun schedule(context: Context, intervalHours: Long) {
        val clamped = SystemBarTheme.clampSyncIntervalHours(intervalHours)
        val prefs = context.getSharedPreferences(BackgroundSyncWorker.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit { putLong(BackgroundSyncWorker.KEY_BG_SYNC_INTERVAL_HOURS, clamped) }

        val wm = WorkManager.getInstance(context)
        if (clamped == 0L) {
            wm.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<BackgroundSyncWorker>(clamped, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        wm.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun runNow(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<BackgroundSyncWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            ONE_TIME_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun consumeCachedSnapshot(context: Context): String {
        val prefs = context.getSharedPreferences(BackgroundSyncWorker.PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(BackgroundSyncWorker.KEY_BG_SYNC_DIRTY, false)) {
            return ""
        }
        val recipesRaw = prefs.getString(BackgroundSyncWorker.KEY_BG_RECIPES_JSON, null)
        val mealsRaw = prefs.getString(BackgroundSyncWorker.KEY_BG_MEAL_PLAN_JSON, null)
        val shoppingRaw = prefs.getString(BackgroundSyncWorker.KEY_BG_SHOPPING_LIST_JSON, null)
        val syncedAt = prefs.getLong(BackgroundSyncWorker.KEY_LAST_BG_SYNC_AT, 0L)
        prefs.edit { putBoolean(BackgroundSyncWorker.KEY_BG_SYNC_DIRTY, false) }

        val obj = JSONObject().apply {
            put("updatedAt", syncedAt)
            if (!recipesRaw.isNullOrBlank()) put("recipesJson", recipesRaw)
            if (!mealsRaw.isNullOrBlank()) put("mealPlanJson", mealsRaw)
            if (!shoppingRaw.isNullOrBlank()) put("shoppingListJson", shoppingRaw)
        }
        return obj.toString()
    }
}
