package uk.co.dnewsholme.rustrecipes

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppHealthInspectorTest {

    @Test
    fun evaluateNotificationsCoversAllStates() {
        assertEquals("warn", AppHealthInspector.evaluateNotifications(notificationsEnabled = true, postPermissionGranted = false).status)
        assertEquals("warn", AppHealthInspector.evaluateNotifications(notificationsEnabled = false, postPermissionGranted = true).status)
        assertEquals("ok", AppHealthInspector.evaluateNotifications(notificationsEnabled = true, postPermissionGranted = true).status)
    }

    @Test
    fun evaluateExactAlarmsAndBattery() {
        val alarmOk = AppHealthInspector.evaluateExactAlarms(true)
        assertEquals("ok", alarmOk.status)
        val alarmWarn = AppHealthInspector.evaluateExactAlarms(false)
        assertEquals("warn", alarmWarn.status)
        assertEquals("exactAlarm", alarmWarn.action)

        val battOk = AppHealthInspector.evaluateBattery(true)
        assertEquals("ok", battOk.status)
        val battWarn = AppHealthInspector.evaluateBattery(false)
        assertEquals("warn", battWarn.status)
        assertEquals("battery", battWarn.action)
    }

    @Test
    fun evaluateBluetoothCoversHardwarePermissionAndAdapterStates() {
        assertEquals("unsupported", AppHealthInspector.evaluateBluetooth(hasAdapter = false, adapterEnabled = false, permissionsGranted = false).status)
        assertEquals("warn", AppHealthInspector.evaluateBluetooth(hasAdapter = true, adapterEnabled = true, permissionsGranted = false).status)
        assertEquals("off", AppHealthInspector.evaluateBluetooth(hasAdapter = true, adapterEnabled = false, permissionsGranted = true).status)
        assertEquals("ok", AppHealthInspector.evaluateBluetooth(hasAdapter = true, adapterEnabled = true, permissionsGranted = true).status)
    }

    @Test
    fun evaluateAppLinksCoversApi31DomainStates() {
        assertEquals("off", AppHealthInspector.evaluateAppLinks(null, Build.VERSION_CODES.S, null).status)
        assertEquals("ok", AppHealthInspector.evaluateAppLinks("recipes.example.com", Build.VERSION_CODES.R, null).status)
        assertEquals(
            "ok",
            AppHealthInspector.evaluateAppLinks(
                "recipes.example.com",
                Build.VERSION_CODES.S,
                AppLinkState.VERIFIED
            ).status
        )
        assertEquals(
            "ok",
            AppHealthInspector.evaluateAppLinks(
                "recipes.example.com",
                Build.VERSION_CODES.S,
                AppLinkState.SELECTED
            ).status
        )
        val unverified = AppHealthInspector.evaluateAppLinks(
            "recipes.example.com",
            Build.VERSION_CODES.S,
            AppLinkState.NONE
        )
        assertEquals("warn", unverified.status)
        assertEquals("appLinks", unverified.action)
        assertEquals(
            "off",
            AppHealthInspector.evaluateAppLinks(
                "other.example.com",
                Build.VERSION_CODES.S,
                AppLinkState.UNREGISTERED
            ).status
        )
    }

    @Test
    fun evaluateBiometricCoversStates() {
        assertEquals("unsupported", AppHealthInspector.evaluateBiometric(hardwareAvailable = false, enabled = false).status)
        assertEquals("off", AppHealthInspector.evaluateBiometric(hardwareAvailable = true, enabled = false).status)
        assertEquals("ok", AppHealthInspector.evaluateBiometric(hardwareAvailable = true, enabled = true).status)
    }

    @Test
    fun inspectSerializesJsonAndPlainTextReport() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(MainActivity.KEY_SERVER_URL, "https://recipes.example.com/app")
            putLong(BackgroundSyncWorker.KEY_LAST_BG_SYNC_AT, 1735000000000L)
        }

        val report = AppHealthInspector.inspect(ctx)
        assertEquals("recipes.example.com", report.serverHost)
        assertEquals(6, report.checks.size)

        val json = JSONObject(report.toJsonString())
        assertEquals("recipes.example.com", json.getString("serverHost"))
        assertEquals(6, json.getJSONArray("checks").length())
        assertEquals(report.issueCount, json.getInt("issueCount"))
        assertEquals(report.summaryStatus, json.getString("summaryStatus"))
        assertNotNull(json.getString("appVersion"))

        val plain = report.formatPlainTextReport()
        assertTrue(plain.contains("recipes.example.com"))
        assertTrue(plain.contains("Notifications"))
        assertTrue(plain.contains("Exact Timer Alarms"))
    }
}
