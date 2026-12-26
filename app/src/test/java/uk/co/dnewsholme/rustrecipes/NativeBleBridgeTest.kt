package uk.co.dnewsholme.rustrecipes

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NativeBleBridgeTest {

    private lateinit var context: Context
    private lateinit var bridge: NativeBleBridge
    private var calledFlags = mutableSetOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        calledFlags.clear()
        val webView = WebView(context)
        bridge = NativeBleBridge(
            context = context,
            webView = webView,
            requestPermissions = { calledFlags.add("perms") },
            onChangeServerRequested = { calledFlags.add("server") },
            onCheckUpdateRequested = { calledFlags.add("update") },
            onKeepScreenOnChanged = { calledFlags.add("wake:$it") },
            onBatteryExemptionRequested = { calledFlags.add("battery") },
            onVibrateRequested = { calledFlags.add("vibrate:$it") },
            onVolumeNavChanged = { calledFlags.add("vol:$it") },
            onPrintRequested = { calledFlags.add("print:$it") },
            onPrintHtmlRequested = { _, job -> calledFlags.add("printHtml:$job") },
            onSystemBarThemeChanged = { hex, _ -> calledFlags.add("bar:$hex") },
            onCanUseBiometric = { true },
            onIsBiometricLockEnabled = { true },
            onSetBiometricLockEnabled = { true },
            onHasSavedBiometricLogin = { true },
            onPromptBiometricLogin = { calledFlags.add("bioPrompt") },
            onSetBiometricToken = { _, _ -> true },
            onGetBiometricTokenId = { "tok-1" },
            onCanScheduleExactAlarms = { true },
            onRequestExactAlarmPermission = { calledFlags.add("exactPerm") },
            onIsNativeVoiceAvailable = { false },
            onStartVoiceCommands = { true },
            onStopVoiceCommands = { calledFlags.add("voiceStop") },
            onSpeakText = { calledFlags.add("speak:$it") },
            onStopSpeaking = { calledFlags.add("speakStop") },
            onCanWriteNfc = { true },
            onWriteNfcUri = { uri, _ -> calledFlags.add("nfc:$uri") },
            onPullToRefreshEnabledChanged = { calledFlags.add("ptr:$it") },
            onGetAppHealthJson = { """{"summaryStatus":"ok","issueCount":0,"checks":[]}""" },
            onOpenAppHealthAction = { calledFlags.add("healthAction:$it") },
            onSetScreenSecureChanged = { calledFlags.add("secure:$it") },
            currentServerUrlProvider = { "https://recipes.example.com/recipes" }
        )
        bridge.currentUrlProvider = { "https://recipes.example.com/recipes/cook" }
    }

    @Test
    fun bridgeMethodsAndEmitters_delegateAndReturnExpectedValues() {
        assertEquals(BuildConfig.VERSION_NAME, bridge.getVersionName())
        assertEquals(BuildConfig.VERSION_CODE, bridge.getVersionCode())
        assertTrue(bridge.canScheduleExactAlarms())
        assertFalse(bridge.isNativeVoiceAvailable())
        assertTrue(bridge.startVoiceCommands())
        assertTrue(bridge.canWriteNfc())
        assertTrue(bridge.canUseBiometric())
        assertTrue(bridge.isBiometricLockEnabled())
        assertTrue(bridge.setBiometricLockEnabled(true))
        assertTrue(bridge.hasSavedBiometricLogin())
        assertTrue(bridge.setBiometricToken("secret", "tok-1"))
        assertEquals("tok-1", bridge.getBiometricTokenId())
        assertEquals(BackgroundSyncWorker.DEFAULT_INTERVAL_HOURS.toInt(), bridge.getBackgroundSyncIntervalHours())
        assertEquals(0L, bridge.getLastBackgroundSyncAt())
        assertEquals("", bridge.consumeBackgroundSyncSnapshot())

        bridge.setBackgroundSyncIntervalHours(6)
        assertEquals(6, bridge.getBackgroundSyncIntervalHours())
        bridge.triggerBackgroundSyncNow()

        bridge.changeServerUrl()
        bridge.checkForUpdate()
        bridge.ensurePermissions()
        bridge.setKeepScreenOn(true)
        bridge.requestBatteryOptimizationExemption()
        bridge.vibrate(100)
        bridge.setVolumeNavEnabled(true)
        bridge.printCurrentPage("Soup")
        bridge.printHtml("<p>hi</p>", "Report")
        bridge.scheduleTimer("bt1", "Boil", 60)
        bridge.setTimerMuted("bt1", true)
        bridge.cancelTimer("bt1")
        bridge.setSystemBarTheme("#0F1115", false)
        bridge.promptBiometricLogin()
        bridge.requestExactAlarmPermission()
        bridge.stopVoiceCommands()
        bridge.speakText("Hello")
        bridge.stopSpeaking()
        bridge.writeNfcUri("rustrecipes://recipe/a", "A")
        bridge.setPullToRefreshEnabled(false)
        bridge.setPullToRefreshEnabled(true)
        bridge.setScreenSecure(true)
        bridge.setScreenSecure(false)
        assertTrue(bridge.getAppHealthJson().contains("\"summaryStatus\":\"ok\""))
        bridge.openAppHealthAction("notifications")
        bridge.openAppHealthAction("   ")
        bridge.emitUiAction("markPulled")
        bridge.emitVolumeKey("up")
        bridge.emitVoiceCommand("next", "next step")
        bridge.emitVoiceCommand("timer", "timer 5", 5)
        bridge.emitVoiceState(true)
        bridge.emitVoiceState(false, "denied")
        bridge.emitBiometricLoginResult(true, token = "abc")
        bridge.cleanup()
    }

    @Test
    fun bridgeMethods_rejectUntrustedOrigins() {
        bridge.currentUrlProvider = { "https://evil.example.com/recipes" }
        assertFalse(bridge.canUseBiometric())
        assertFalse(bridge.isBiometricLockEnabled())
        assertFalse(bridge.setBiometricLockEnabled(true))
        assertFalse(bridge.hasSavedBiometricLogin())
        assertFalse(bridge.setBiometricToken("secret", "tok-1"))
        assertEquals("", bridge.getBiometricTokenId())
        assertEquals("", bridge.consumeBackgroundSyncSnapshot())
        assertEquals(0, bridge.getBackgroundSyncIntervalHours())
        assertEquals(0L, bridge.getLastBackgroundSyncAt())
        assertEquals("", bridge.getAppHealthJson())
        assertFalse(bridge.canScheduleExactAlarms())
        assertFalse(bridge.canWriteNfc())
        assertFalse(bridge.startVoiceCommands())

        bridge.changeServerUrl()
        bridge.promptBiometricLogin()
        bridge.printHtml("<p>x</p>", "Job")
        bridge.writeNfcUri("rustrecipes://recipe/a", "A")
        bridge.setScreenSecure(true)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(calledFlags.isEmpty())

        // Base-path prefix confusion (/recipes-other) must also be rejected
        bridge.currentUrlProvider = { "https://recipes.example.com/recipes-other" }
        assertFalse(bridge.canUseBiometric())
    }
}
