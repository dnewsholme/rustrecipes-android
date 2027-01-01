package uk.co.dnewsholme.rustrecipes

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CookTrackingServiceTest {

    @Test
    fun service_handlesAllActionsCleanly() {
        val controller = Robolectric.buildService(CookTrackingService::class.java).create()
        val service = controller.get()
        assertNotNull(service)

        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply {
                action = CookTrackingService.ACTION_START
                putExtra(CookTrackingService.EXTRA_TITLE, "Ribeye Steak")
                putExtra(CookTrackingService.EXTRA_CORE_C, 50.5)
                putExtra(CookTrackingService.EXTRA_SURFACE_C, 65.0)
                putExtra(CookTrackingService.EXTRA_AMBIENT_C, 120.0)
                putExtra(CookTrackingService.EXTRA_TARGET_C, 57.0)
                putExtra(CookTrackingService.EXTRA_START_C, 18.0)
                putExtra(CookTrackingService.EXTRA_ETA_SECONDS, 600)
                putExtra(CookTrackingService.EXTRA_STAGE, "Cooking")
            },
            0,
            1
        )

        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply {
                action = CookTrackingService.ACTION_UPDATE
                putExtra(CookTrackingService.EXTRA_TITLE, "Ribeye Steak")
                putExtra(CookTrackingService.EXTRA_CORE_C, 54.0)
                putExtra(CookTrackingService.EXTRA_TARGET_C, 57.0)
                putExtra(CookTrackingService.EXTRA_START_C, 18.0)
                putExtra(CookTrackingService.EXTRA_ETA_SECONDS, 180)
                putExtra(CookTrackingService.EXTRA_STAGE, "Resting")
            },
            0,
            2
        )

        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply { action = CookTrackingService.ACTION_MARK_PULLED },
            0,
            3
        )
        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply {
                action = CookTrackingService.ACTION_ALARM
                putExtra(CookTrackingService.EXTRA_TITLE, "Target Reached")
                putExtra(CookTrackingService.EXTRA_MESSAGE, "Pull steak now!")
            },
            0,
            4
        )
        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply { action = CookTrackingService.ACTION_MUTE_ALARM },
            0,
            5
        )
        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply {
                action = CookTrackingService.ACTION_SNOOZE_ALARM
                putExtra(CookTrackingService.EXTRA_TITLE, "Rest Steak")
            },
            0,
            6
        )
        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply { action = CookTrackingService.ACTION_ALARM_DISMISSED },
            0,
            7
        )
        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply { action = CookTrackingService.ACTION_STOP },
            0,
            8
        )
        controller.destroy()
    }

    @Test
    fun markPulled_silencesAlarmUpdatesNotificationToRestingAndBroadcasts() {
        val controller = Robolectric.buildService(CookTrackingService::class.java).create()
        val service = controller.get()
        val nm = service.getSystemService(NotificationManager::class.java)
        val shadowNm = Shadows.shadowOf(nm)
        val shadowApp = Shadows.shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())

        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply {
                action = CookTrackingService.ACTION_START
                putExtra(CookTrackingService.EXTRA_TITLE, "Beef Roast")
                putExtra(CookTrackingService.EXTRA_CORE_C, 50.5)
                putExtra(CookTrackingService.EXTRA_TARGET_C, 51.0)
                putExtra(CookTrackingService.EXTRA_START_C, 18.0)
                putExtra(CookTrackingService.EXTRA_ETA_SECONDS, 300)
                putExtra(CookTrackingService.EXTRA_STAGE, "Cooking")
            },
            0,
            1
        )
        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply {
                action = CookTrackingService.ACTION_ALARM
                putExtra(CookTrackingService.EXTRA_TITLE, "Target Temp Reached")
                putExtra(CookTrackingService.EXTRA_MESSAGE, "Pull beef now!")
            },
            0,
            2
        )
        assertTrue(CookTrackingService.isAlarmActive)
        assertNotNull(shadowNm.getNotification(4202))

        service.onStartCommand(
            Intent(service, CookTrackingService::class.java).apply {
                action = CookTrackingService.ACTION_MARK_PULLED
            },
            0,
            3
        )

        assertFalse(CookTrackingService.isAlarmActive)
        assertNull(shadowNm.getNotification(4202))

        val liveNotif = shadowNm.getNotification(4201)
        assertNotNull(liveNotif)
        val contentText = liveNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue("Expected Resting in notification text, got: $contentText", contentText.contains("Resting"))
        val actionTitles = liveNotif.actions?.map { it.title?.toString() }.orEmpty()
        assertFalse("Expected Mark Pulled action removed when Resting, got: $actionTitles", actionTitles.contains("Mark Pulled"))
        assertTrue(actionTitles.contains("Stop"))

        val markBroadcast = shadowApp.broadcastIntents.lastOrNull {
            it.action == CookTrackingService.BROADCAST_COOK_ACTION
        }
        assertNotNull(markBroadcast)
        assertEquals("markPulled", markBroadcast!!.getStringExtra(CookTrackingService.EXTRA_UI_ACTION))

        controller.destroy()
    }

    @Test
    fun muteAlarmIfActive_onlyStartsServiceWhenAlarmActive() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        CookTrackingService.isAlarmActive = false
        assertFalse(CookTrackingService.muteAlarmIfActive(app))

        CookTrackingService.isAlarmActive = true
        assertTrue(CookTrackingService.muteAlarmIfActive(app, "displayAlarmSilenced"))
        CookTrackingService.isAlarmActive = false
    }
}
