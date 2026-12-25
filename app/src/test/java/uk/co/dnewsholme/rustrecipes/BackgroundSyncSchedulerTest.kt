package uk.co.dnewsholme.rustrecipes

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackgroundSyncSchedulerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.getSharedPreferences(BackgroundSyncWorker.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun consumeCachedSnapshot_returnsEmptyWhenCleanAndJsonWhenDirty() {
        assertEquals("", BackgroundSyncScheduler.consumeCachedSnapshot(context))

        context.getSharedPreferences(BackgroundSyncWorker.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(BackgroundSyncWorker.KEY_BG_RECIPES_JSON, "[{\"id\":\"1\"}]")
            .putString(BackgroundSyncWorker.KEY_BG_MEAL_PLAN_JSON, "[]")
            .putString(BackgroundSyncWorker.KEY_BG_SHOPPING_LIST_JSON, "[{\"name\":\"Milk\"}]")
            .putLong(BackgroundSyncWorker.KEY_LAST_BG_SYNC_AT, 123456L)
            .putBoolean(BackgroundSyncWorker.KEY_BG_SYNC_DIRTY, true)
            .commit()

        val snapshot = BackgroundSyncScheduler.consumeCachedSnapshot(context)
        assertTrue(snapshot.contains("recipesJson"))
        assertTrue(snapshot.contains("shoppingListJson"))
        assertTrue(snapshot.contains("123456"))
        assertEquals("", BackgroundSyncScheduler.consumeCachedSnapshot(context))
    }

    @Test
    fun scheduleAndRunNow_persistIntervalAndEnqueueWork() {
        val prefs = context.getSharedPreferences(BackgroundSyncWorker.PREFS_NAME, Context.MODE_PRIVATE)

        BackgroundSyncScheduler.schedule(context, 3L)
        assertEquals(3L, prefs.getLong(BackgroundSyncWorker.KEY_BG_SYNC_INTERVAL_HOURS, -1L))

        BackgroundSyncScheduler.schedule(context, 0L)
        assertEquals(0L, prefs.getLong(BackgroundSyncWorker.KEY_BG_SYNC_INTERVAL_HOURS, -1L))

        BackgroundSyncScheduler.runNow(context)
    }
}
