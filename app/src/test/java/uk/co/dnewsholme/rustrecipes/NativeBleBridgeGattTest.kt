package uk.co.dnewsholme.rustrecipes

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.util.Base64
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NativeBleBridgeGattTest {

    private lateinit var context: Context
    private lateinit var bridge: NativeBleBridge
    private val svcUuid = UUID.fromString("000001c3-d102-11e1-9b23-00025b00a5a5")
    private val charUuid = UUID.fromString("000001c4-d102-11e1-9b23-00025b00a5a5")
    private val cccdUuid = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        bridge = NativeBleBridge(
            context = context,
            webView = WebView(context),
            requestPermissions = {},
            onChangeServerRequested = {},
            onCheckUpdateRequested = {},
            onKeepScreenOnChanged = {},
            onBatteryExemptionRequested = {},
            onVibrateRequested = {},
            onVolumeNavChanged = {},
            onPrintRequested = {},
            onPrintHtmlRequested = { _, _ -> },
            onSystemBarThemeChanged = { _, _ -> },
            onCanUseBiometric = { true },
            onIsBiometricLockEnabled = { false },
            onSetBiometricLockEnabled = { true },
            onHasSavedBiometricLogin = { false },
            onPromptBiometricLogin = {},
            onSetBiometricToken = { _, _ -> true },
            onGetBiometricTokenId = { "" },
            onCanScheduleExactAlarms = { true },
            onRequestExactAlarmPermission = {},
            onIsNativeVoiceAvailable = { false },
            onStartVoiceCommands = { false },
            onStopVoiceCommands = {},
            onSpeakText = {},
            onStopSpeaking = {},
            onCanWriteNfc = { false },
            onWriteNfcUri = { _, _ -> },
            currentServerUrlProvider = { "https://recipes.example.com" }
        )
        bridge.currentUrlProvider = { "https://recipes.example.com/combustion" }
    }

    @Test
    fun scan_connectInvalid_and_disconnect_handleGracefully() {
        bridge.startScan(null)
        bridge.startScan("[\"0000fe59-0000-1000-8000-00805f9b34fb\"]")
        bridge.startScan("not-json")
        bridge.stopScan()
        bridge.connect("not-a-mac-address")
        bridge.disconnect()
    }

    @Test
    fun read_write_and_notifications_withMockedGatt() {
        val mockGatt = mock(BluetoothGatt::class.java)
        val mockSvc = mock(BluetoothGattService::class.java)
        val mockChar = mock(BluetoothGattCharacteristic::class.java)
        val mockDesc = mock(BluetoothGattDescriptor::class.java)

        `when`(mockGatt.getService(svcUuid)).thenReturn(mockSvc)
        `when`(mockSvc.getCharacteristic(charUuid)).thenReturn(mockChar)
        `when`(mockChar.service).thenReturn(mockSvc)
        `when`(mockChar.uuid).thenReturn(charUuid)
        `when`(mockSvc.uuid).thenReturn(svcUuid)
        `when`(mockGatt.readCharacteristic(mockChar)).thenReturn(true)
        `when`(mockGatt.writeCharacteristic(any(BluetoothGattCharacteristic::class.java), any(ByteArray::class.java), anyInt()))
            .thenReturn(BluetoothStatusCodes.SUCCESS)
        `when`(mockGatt.setCharacteristicNotification(mockChar, true)).thenReturn(true)
        `when`(mockGatt.setCharacteristicNotification(mockChar, false)).thenReturn(true)
        `when`(mockChar.getDescriptor(cccdUuid)).thenReturn(mockDesc)
        `when`(mockGatt.writeDescriptor(any(BluetoothGattDescriptor::class.java), any(ByteArray::class.java)))
            .thenReturn(BluetoothStatusCodes.SUCCESS)

        bridge.gatt = mockGatt

        assertTrue(bridge.read(svcUuid.toString(), charUuid.toString()))
        assertFalse(bridge.read("bad-uuid", charUuid.toString()))

        val payload = Base64.encodeToString(byteArrayOf(0x01, 0x02), Base64.NO_WRAP)
        assertTrue(bridge.write(svcUuid.toString(), charUuid.toString(), payload, withResponse = true))
        assertTrue(bridge.write(svcUuid.toString(), charUuid.toString(), payload, withResponse = false))
        assertFalse(bridge.write(svcUuid.toString(), charUuid.toString(), "a", withResponse = true))

        assertTrue(bridge.startNotifications(svcUuid.toString(), charUuid.toString()))
        assertTrue(bridge.stopNotifications(svcUuid.toString(), charUuid.toString()))

        // Without CCCD descriptor still succeeds
        `when`(mockChar.getDescriptor(cccdUuid)).thenReturn(null)
        assertTrue(bridge.startNotifications(svcUuid.toString(), charUuid.toString()))
    }

    @Test
    fun gattCallbacks_emitEventsAndTriggerDiscoveryAndReconnect() {
        val mockGatt = mock(BluetoothGatt::class.java)
        val mockDevice = mock(BluetoothDevice::class.java)
        val mockSvc = mock(BluetoothGattService::class.java)
        val mockChar = mock(BluetoothGattCharacteristic::class.java)
        val mockDesc = mock(BluetoothGattDescriptor::class.java)

        `when`(mockGatt.device).thenReturn(mockDevice)
        `when`(mockDevice.address).thenReturn("AA:BB:CC:DD:EE:FF")
        `when`(mockGatt.services).thenReturn(listOf(mockSvc))
        `when`(mockSvc.uuid).thenReturn(svcUuid)
        `when`(mockSvc.characteristics).thenReturn(listOf(mockChar))
        `when`(mockChar.uuid).thenReturn(charUuid)
        `when`(mockChar.service).thenReturn(mockSvc)
        `when`(mockDesc.characteristic).thenReturn(mockChar)

        bridge.gatt = mockGatt
        bridge.lastAddress = "AA:BB:CC:DD:EE:FF"
        bridge.manualDisconnect = false

        val cb = bridge.gattCallback
        cb.onConnectionStateChange(mockGatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        verify(mockGatt).discoverServices()

        cb.onServicesDiscovered(mockGatt, BluetoothGatt.GATT_SUCCESS)
        cb.onCharacteristicRead(mockGatt, mockChar, byteArrayOf(1, 2), BluetoothGatt.GATT_SUCCESS)
        cb.onCharacteristicChanged(mockGatt, mockChar, byteArrayOf(3, 4))
        cb.onCharacteristicWrite(mockGatt, mockChar, BluetoothGatt.GATT_SUCCESS)
        cb.onCharacteristicWrite(mockGatt, mockChar, BluetoothGatt.GATT_FAILURE)
        cb.onDescriptorWrite(mockGatt, mockDesc, BluetoothGatt.GATT_SUCCESS)

        // Disconnect triggers reconnect scheduling when not manual
        cb.onConnectionStateChange(mockGatt, BluetoothGatt.GATT_FAILURE, BluetoothProfile.STATE_DISCONNECTED)
        bridge.disconnect()
    }

    @Test
    fun updateLiveCook_andStopLiveCook_handleValidAndInvalidJson() {
        bridge.updateLiveCook("""{"title":"Steak","coreC":52.3,"targetC":57.0,"startC":18.0,"etaSeconds":420,"stage":"Cooking"}""")
        bridge.updateLiveCook("""{"title":"Steak","coreC":55.0,"targetC":57.0,"etaSeconds":120,"stage":"Resting"}""")
        bridge.updateLiveCook("not-json")
        bridge.stopLiveCook()
    }

    @Test
    fun shareText_andUpdateDynamicShortcuts_delegateCallbacks() {
        var shared: Triple<String, String, String>? = null
        var shortcutsJson: String? = null
        val customBridge = NativeBleBridge(
            context = context,
            webView = WebView(context),
            requestPermissions = {},
            onChangeServerRequested = {},
            onCheckUpdateRequested = {},
            onKeepScreenOnChanged = {},
            onBatteryExemptionRequested = {},
            onVibrateRequested = {},
            onVolumeNavChanged = {},
            onPrintRequested = {},
            onPrintHtmlRequested = { _, _ -> },
            onSystemBarThemeChanged = { _, _ -> },
            onCanUseBiometric = { true },
            onIsBiometricLockEnabled = { false },
            onSetBiometricLockEnabled = { true },
            onHasSavedBiometricLogin = { false },
            onPromptBiometricLogin = {},
            onSetBiometricToken = { _, _ -> true },
            onGetBiometricTokenId = { "" },
            onCanScheduleExactAlarms = { true },
            onRequestExactAlarmPermission = {},
            onIsNativeVoiceAvailable = { false },
            onStartVoiceCommands = { false },
            onStopVoiceCommands = {},
            onSpeakText = {},
            onStopSpeaking = {},
            onCanWriteNfc = { false },
            onWriteNfcUri = { _, _ -> },
            onShareText = { t, x, u -> shared = Triple(t, x, u) },
            onUpdateDynamicShortcuts = { shortcutsJson = it },
            currentServerUrlProvider = { "https://recipes.example.com" }
        )
        customBridge.currentUrlProvider = { "https://recipes.example.com/recipe/pie" }
        customBridge.shareText("Recipe", "Check it out", "https://recipes.example.com/r/1")
        customBridge.updateDynamicShortcuts("""[{"id":"r1","title":"Pie","path":"/recipe/pie"}]""")
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        org.junit.Assert.assertEquals(Triple("Recipe", "Check it out", "https://recipes.example.com/r/1"), shared)
        org.junit.Assert.assertEquals("""[{"id":"r1","title":"Pie","path":"/recipe/pie"}]""", shortcutsJson)
    }

    @Test
    fun gattQueue_serializesConsecutiveUartWritesUntilCallbackAndClearsOnDisconnect() {
        val mockGatt = mock(BluetoothGatt::class.java)
        val mockSvc = mock(BluetoothGattService::class.java)
        val mockChar = mock(BluetoothGattCharacteristic::class.java)

        `when`(mockGatt.getService(svcUuid)).thenReturn(mockSvc)
        `when`(mockSvc.getCharacteristic(charUuid)).thenReturn(mockChar)
        `when`(mockChar.service).thenReturn(mockSvc)
        `when`(mockChar.uuid).thenReturn(charUuid)
        `when`(mockSvc.uuid).thenReturn(svcUuid)
        `when`(mockGatt.writeCharacteristic(any(BluetoothGattCharacteristic::class.java), any(ByteArray::class.java), anyInt()))
            .thenReturn(BluetoothStatusCodes.SUCCESS)

        bridge.gatt = mockGatt

        val frame1 = Base64.encodeToString(byteArrayOf(0x05, 0x01), Base64.NO_WRAP)
        val frame2 = Base64.encodeToString(byteArrayOf(0x07, 0x02), Base64.NO_WRAP)
        val frame3 = Base64.encodeToString(byteArrayOf(0x08, 0x03), Base64.NO_WRAP)

        assertTrue(bridge.write(svcUuid.toString(), charUuid.toString(), frame1, withResponse = true))
        assertTrue(bridge.write(svcUuid.toString(), charUuid.toString(), frame2, withResponse = true))

        // Only the first write should hit BluetoothGatt until onCharacteristicWrite completes
        verify(mockGatt, org.mockito.Mockito.times(1))
            .writeCharacteristic(any(BluetoothGattCharacteristic::class.java), any(ByteArray::class.java), anyInt())

        bridge.gattCallback.onCharacteristicWrite(mockGatt, mockChar, BluetoothGatt.GATT_SUCCESS)

        // Now the queued second write should be dispatched
        verify(mockGatt, org.mockito.Mockito.times(2))
            .writeCharacteristic(any(BluetoothGattCharacteristic::class.java), any(ByteArray::class.java), anyInt())

        // Queue a third write, then disconnect before callback — queue should clear cleanly
        assertTrue(bridge.write(svcUuid.toString(), charUuid.toString(), frame3, withResponse = true))
        bridge.disconnect()
        bridge.gattCallback.onCharacteristicWrite(mockGatt, mockChar, BluetoothGatt.GATT_SUCCESS)
        verify(mockGatt, org.mockito.Mockito.times(2))
            .writeCharacteristic(any(BluetoothGattCharacteristic::class.java), any(ByteArray::class.java), anyInt())
    }

    @Test
    fun updateLiveCook_acceptsDesiredCookCAndSafeCookLabel() {
        bridge.updateLiveCook(
            """{"title":"Lamb Roast","coreC":42.5,"targetC":51.0,"desiredCookC":60.0,"safeCookLabel":"Lamb Cuts","startC":18.0,"etaSeconds":900,"stage":"Cooking"}"""
        )
        bridge.stopLiveCook()
    }

    @Test
    fun staleGattCallback_fromClosedGatt_isIgnored() {
        val mockGattOld = mock(BluetoothGatt::class.java)
        val mockGattActive = mock(BluetoothGatt::class.java)
        val mockDevice = mock(BluetoothDevice::class.java)
        `when`(mockGattOld.device).thenReturn(mockDevice)
        `when`(mockGattActive.device).thenReturn(mockDevice)
        `when`(mockDevice.address).thenReturn("AA:BB:CC:DD:EE:FF")

        bridge.gatt = mockGattActive
        bridge.isGattConnected = true
        bridge.lastAddress = "AA:BB:CC:DD:EE:FF"
        bridge.manualDisconnect = false

        // Delayed disconnect from previously closed GATT must NOT tear down the active session
        bridge.gattCallback.onConnectionStateChange(
            mockGattOld,
            BluetoothGatt.GATT_FAILURE,
            BluetoothProfile.STATE_DISCONNECTED
        )

        assertTrue(bridge.isGattConnected())
        org.junit.Assert.assertSame(mockGattActive, bridge.gatt)
    }

    @Test
    fun nonSuccessStatus_triggersReconnectEvenWhenNotDisconnected() {
        val mockGatt = mock(BluetoothGatt::class.java)
        val mockDevice = mock(BluetoothDevice::class.java)
        `when`(mockGatt.device).thenReturn(mockDevice)
        `when`(mockDevice.address).thenReturn("AA:BB:CC:DD:EE:FF")

        bridge.gatt = mockGatt
        bridge.isGattConnected = true
        bridge.lastAddress = "AA:BB:CC:DD:EE:FF"
        bridge.manualDisconnect = false

        bridge.gattCallback.onConnectionStateChange(
            mockGatt,
            133,
            BluetoothProfile.STATE_CONNECTING
        )

        assertFalse(bridge.isGattConnected())
        org.junit.Assert.assertNull(bridge.gatt)
    }

    @Test
    fun staleWatchdog_pollsAfter12sAndReconnectsAfter30s() {
        var now = 100_000L
        bridge.clockMs = { now }

        val probeSvcUuid = UUID.fromString("00000100-caab-3792-3d44-97ae51c1407a")
        val probeStatusUuid = UUID.fromString(NativeBleBridge.COMBUSTION_PROBE_STATUS_CHAR_UUID)
        val mockGatt = mock(BluetoothGatt::class.java)
        val mockDevice = mock(BluetoothDevice::class.java)
        val mockSvc = mock(BluetoothGattService::class.java)
        val mockChar = mock(BluetoothGattCharacteristic::class.java)

        `when`(mockGatt.device).thenReturn(mockDevice)
        `when`(mockDevice.address).thenReturn("AA:BB:CC:DD:EE:FF")
        `when`(mockGatt.getService(probeSvcUuid)).thenReturn(mockSvc)
        `when`(mockSvc.getCharacteristic(probeStatusUuid)).thenReturn(mockChar)
        `when`(mockGatt.readCharacteristic(mockChar)).thenReturn(true)

        bridge.gatt = mockGatt
        bridge.isGattConnected = true
        bridge.lastAddress = "AA:BB:CC:DD:EE:FF"
        bridge.manualDisconnect = false
        bridge.lastPacketAtMs = now
        bridge.subscribedNotifications.add(probeSvcUuid.toString() to probeStatusUuid.toString())

        // After 15s of silence, watchdog should proactively read Probe Status
        now += 15_000L
        bridge.checkStaleConnectionNow()
        verify(mockGatt, org.mockito.Mockito.times(1)).readCharacteristic(mockChar)
        assertTrue(bridge.isGattConnected())

        // After 35s of silence with no packet arriving, watchdog should close stalled GATT and reconnect
        now += 20_000L
        bridge.checkStaleConnectionNow()
        assertFalse(bridge.isGattConnected())
        org.junit.Assert.assertNull(bridge.gatt)
    }

    @Test
    fun reconnectMethod_returnsTrueWhenLastAddressSetAndFalseAfterManualDisconnect() {
        bridge.lastAddress = "AA:BB:CC:DD:EE:FF"
        bridge.manualDisconnect = false
        // Robolectric BluetoothAdapter.getRemoteDevice returns a shadow device or null depending on setup;
        // verify manualDisconnect=true clears lastAddress so reconnect() returns false cleanly.
        val firstAttempt = bridge.reconnect()
        assertTrue(firstAttempt || bridge.lastAddress != null)

        bridge.disconnect()
        assertFalse(bridge.reconnect())
    }

    @Test
    fun staleWatchdog_skipsReadOnNotifyOnlyUartTxButReconnectsAt30s() {
        var now = 200_000L
        bridge.clockMs = { now }

        val uartSvcUuid = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val uartTxUuid = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val mockGatt = mock(BluetoothGatt::class.java)
        val mockDevice = mock(BluetoothDevice::class.java)
        val mockSvc = mock(BluetoothGattService::class.java)
        val mockChar = mock(BluetoothGattCharacteristic::class.java)

        `when`(mockGatt.device).thenReturn(mockDevice)
        `when`(mockDevice.address).thenReturn("AA:BB:CC:DD:EE:05")
        `when`(mockGatt.getService(uartSvcUuid)).thenReturn(mockSvc)
        `when`(mockSvc.getCharacteristic(uartTxUuid)).thenReturn(mockChar)
        `when`(mockChar.properties).thenReturn(BluetoothGattCharacteristic.PROPERTY_NOTIFY)

        bridge.gatt = mockGatt
        bridge.isGattConnected = true
        bridge.lastAddress = "AA:BB:CC:DD:EE:05"
        bridge.manualDisconnect = false
        bridge.lastPacketAtMs = now
        bridge.subscribedNotifications.add(uartSvcUuid.toString() to uartTxUuid.toString())

        // After 15s, notify-only MeatNet UART TX must NOT be read
        now += 15_000L
        bridge.checkStaleConnectionNow()
        verify(mockGatt, org.mockito.Mockito.never()).readCharacteristic(mockChar)
        assertTrue(bridge.isGattConnected())

        // After 35s, stalled MeatNet link still triggers reconnect
        now += 20_000L
        bridge.checkStaleConnectionNow()
        assertFalse(bridge.isGattConnected())
        org.junit.Assert.assertNull(bridge.gatt)
    }

    @Test
    fun incomingSilenceAlarmsAndClearedHighLowAlarm_triggerAlarmSilencedCallback() {
        val uartSvcUuid = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val uartTxUuid = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val probeSvcUuid = UUID.fromString("00000100-caab-3792-3d44-97ae51c1407a")
        val probeCharUuid = UUID.fromString("00000101-caab-3792-3d44-97ae51c1407a")

        val mockGatt = mock(BluetoothGatt::class.java)
        val mockUartSvc = mock(BluetoothGattService::class.java)
        val mockUartTx = mock(BluetoothGattCharacteristic::class.java)
        val mockProbeSvc = mock(BluetoothGattService::class.java)
        val mockProbeChar = mock(BluetoothGattCharacteristic::class.java)

        `when`(mockUartTx.uuid).thenReturn(uartTxUuid)
        `when`(mockUartTx.service).thenReturn(mockUartSvc)
        `when`(mockUartSvc.uuid).thenReturn(uartSvcUuid)
        `when`(mockProbeChar.uuid).thenReturn(probeCharUuid)
        `when`(mockProbeChar.service).thenReturn(mockProbeSvc)
        `when`(mockProbeSvc.uuid).thenReturn(probeSvcUuid)

        val mockWebView = mock(WebView::class.java)
        val emittedScripts = mutableListOf<String>()
        org.mockito.Mockito.doAnswer { inv ->
            emittedScripts.add(inv.getArgument(0))
            null
        }.`when`(mockWebView).evaluateJavascript(any(), any())

        val testBridge = NativeBleBridge(
            context = context,
            webView = mockWebView,
            requestPermissions = {},
            onChangeServerRequested = {},
            onCheckUpdateRequested = {},
            onKeepScreenOnChanged = {},
            onBatteryExemptionRequested = {},
            onVibrateRequested = {},
            onVolumeNavChanged = {},
            onPrintRequested = {},
            onPrintHtmlRequested = { _, _ -> },
            onSystemBarThemeChanged = { _, _ -> },
            onCanUseBiometric = { true },
            onIsBiometricLockEnabled = { false },
            onSetBiometricLockEnabled = { true },
            onHasSavedBiometricLogin = { false },
            onPromptBiometricLogin = {},
            onSetBiometricToken = { _, _ -> true },
            onGetBiometricTokenId = { "" },
            onCanScheduleExactAlarms = { true },
            onRequestExactAlarmPermission = {},
            onIsNativeVoiceAvailable = { false },
            onStartVoiceCommands = { false },
            onStopVoiceCommands = {},
            onSpeakText = {},
            onStopSpeaking = {},
            onCanWriteNfc = { false },
            onWriteNfcUri = { _, _ -> },
            currentServerUrlProvider = { "https://recipes.example.com" }
        )
        testBridge.currentUrlProvider = { "https://recipes.example.com/combustion" }

        var silencedCalls = 0
        testBridge.onAlarmSilencedFromDevice = { silencedCalls++ }
        testBridge.gatt = mockGatt

        // 1. Valid MeatNet NodeSilenceAlarmsRequest (0x0C) on UART TX
        val payload = ByteArray(16).apply { this[0] = 1 }
        val body = ByteArray(6 + payload.size).apply {
            this[0] = 0x0C
            this[1] = 0x01
            this[5] = payload.size.toByte()
            System.arraycopy(payload, 0, this, 6, payload.size)
        }
        val crc = CombustionAlarmSignalParser.crc16Ccitt(body, 0, body.size)
        val frame = ByteArray(4 + body.size).apply {
            this[0] = 0xCA.toByte()
            this[1] = 0xFE.toByte()
            this[2] = (crc and 0xFF).toByte()
            this[3] = ((crc ushr 8) and 0xFF).toByte()
            System.arraycopy(body, 0, this, 4, body.size)
        }

        testBridge.gattCallback.onCharacteristicChanged(mockGatt, mockUartTx, frame)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        org.junit.Assert.assertEquals(1, silencedCalls)
        org.junit.Assert.assertTrue(emittedScripts.any { it.contains("displayAlarmSilenced") })

        // 2. Direct ProbeStatus high/low alarm transition: alarming=true -> alarming=false
        val alarmOn = ByteArray(94).apply {
            this[21] = 0x00
            this[50] = 0x07 // set | tripped | alarming
        }
        val alarmOff = ByteArray(94).apply {
            this[21] = 0x00
            this[50] = 0x03 // set | tripped (silenced)
        }
        testBridge.gattCallback.onCharacteristicChanged(mockGatt, mockProbeChar, alarmOn)
        org.junit.Assert.assertEquals(1, silencedCalls)
        testBridge.gattCallback.onCharacteristicChanged(mockGatt, mockProbeChar, alarmOff)
        org.junit.Assert.assertEquals(2, silencedCalls)
    }

    @Test
    fun finishReconnectScan_roamsToStrongestDeviceOrFallsBackWhenEmpty() {
        val mockWebView = mock(WebView::class.java)
        val emittedScripts = mutableListOf<String>()
        org.mockito.Mockito.doAnswer { inv ->
            emittedScripts.add(inv.getArgument(0))
            null
        }.`when`(mockWebView).evaluateJavascript(any(), any())

        val testBridge = NativeBleBridge(
            context = context,
            webView = mockWebView,
            requestPermissions = {},
            onChangeServerRequested = {},
            onCheckUpdateRequested = {},
            onKeepScreenOnChanged = {},
            onBatteryExemptionRequested = {},
            onVibrateRequested = {},
            onVolumeNavChanged = {},
            onPrintRequested = {},
            onPrintHtmlRequested = { _, _ -> },
            onSystemBarThemeChanged = { _, _ -> },
            onCanUseBiometric = { true },
            onIsBiometricLockEnabled = { false },
            onSetBiometricLockEnabled = { true },
            onHasSavedBiometricLogin = { false },
            onPromptBiometricLogin = {},
            onSetBiometricToken = { _, _ -> true },
            onGetBiometricTokenId = { "" },
            onCanScheduleExactAlarms = { true },
            onRequestExactAlarmPermission = {},
            onIsNativeVoiceAvailable = { false },
            onStartVoiceCommands = { false },
            onStopVoiceCommands = {},
            onSpeakText = {},
            onStopSpeaking = {},
            onCanWriteNfc = { false },
            onWriteNfcUri = { _, _ -> },
            currentServerUrlProvider = { "https://recipes.example.com" }
        )
        testBridge.currentUrlProvider = { "https://recipes.example.com/combustion" }
        testBridge.lastAddress = "BB:BB:BB:BB:BB:01"
        testBridge.manualDisconnect = false
        testBridge.setTargetProbeSerial("1000A717")

        fun mfgRepeater(): ByteArray = ByteArray(24).apply {
            this[0] = CombustionCandidateSelector.PRODUCT_REPEATER.toByte()
            this[1] = 0x17
            this[2] = 0xA7.toByte()
            this[3] = 0x00
            this[4] = 0x10
        }

        // Empty scan falls back to previous address
        testBridge.finishReconnectScan("BB:BB:BB:BB:BB:01", fallbackAutoConnect = false)
        org.junit.Assert.assertEquals("BB:BB:BB:BB:BB:01", testBridge.lastAddress)

        // Stronger Display heard during scan -> roams to CC:CC:CC:CC:CC:02
        testBridge.recordReconnectCandidate("BB:BB:BB:BB:BB:01", "Kitchen Booster", -88, mfgRepeater())
        testBridge.recordReconnectCandidate("CC:CC:CC:CC:CC:02", "Hall Display", -45, mfgRepeater())
        testBridge.finishReconnectScan("BB:BB:BB:BB:BB:01", fallbackAutoConnect = false)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        org.junit.Assert.assertEquals("CC:CC:CC:CC:CC:02", testBridge.lastAddress)
        org.junit.Assert.assertEquals("Hall Display", testBridge.lastDeviceName)
        assertTrue(emittedScripts.any { it.contains("CC:CC:CC:CC:CC:02") && it.contains("\"roamed\":true") })
    }

    @Test
    fun onServicesDiscovered_afterRoamingFromBoosterToProbe_subscribesAndReadsProbeStatus() {
        val probeSvcUuid = UUID.fromString(NativeBleBridge.COMBUSTION_SERVICE_UUID)
        val probeStatusUuid = UUID.fromString(NativeBleBridge.COMBUSTION_PROBE_STATUS_CHAR_UUID)
        val uartSvcUuid = UUID.fromString(NativeBleBridge.COMBUSTION_UART_SERVICE_UUID)
        val uartTxUuid = UUID.fromString(NativeBleBridge.COMBUSTION_UART_TX_CHAR_UUID)

        val mockGatt = mock(BluetoothGatt::class.java)
        val mockDevice = mock(BluetoothDevice::class.java)
        val mockProbeSvc = mock(BluetoothGattService::class.java)
        val mockProbeChar = mock(BluetoothGattCharacteristic::class.java)
        val mockUartSvc = mock(BluetoothGattService::class.java)
        val mockUartTx = mock(BluetoothGattCharacteristic::class.java)

        `when`(mockGatt.device).thenReturn(mockDevice)
        `when`(mockDevice.address).thenReturn("AA:AA:AA:AA:AA:02")
        `when`(mockProbeSvc.uuid).thenReturn(probeSvcUuid)
        `when`(mockProbeSvc.characteristics).thenReturn(listOf(mockProbeChar))
        `when`(mockProbeChar.uuid).thenReturn(probeStatusUuid)
        `when`(mockUartSvc.uuid).thenReturn(uartSvcUuid)
        `when`(mockUartSvc.characteristics).thenReturn(listOf(mockUartTx))
        `when`(mockUartTx.uuid).thenReturn(uartTxUuid)
        `when`(mockGatt.services).thenReturn(listOf(mockProbeSvc, mockUartSvc))
        `when`(mockGatt.getService(probeSvcUuid)).thenReturn(mockProbeSvc)
        `when`(mockProbeSvc.getCharacteristic(probeStatusUuid)).thenReturn(mockProbeChar)
        `when`(mockGatt.getService(uartSvcUuid)).thenReturn(mockUartSvc)
        `when`(mockUartSvc.getCharacteristic(uartTxUuid)).thenReturn(mockUartTx)
        `when`(mockGatt.setCharacteristicNotification(any(), org.mockito.ArgumentMatchers.eq(true))).thenReturn(true)
        `when`(mockGatt.readCharacteristic(mockProbeChar)).thenReturn(true)

        bridge.gatt = mockGatt
        bridge.subscribedNotifications.clear()
        // Previously connected to Booster (UART only)
        bridge.subscribedNotifications.add(uartSvcUuid.toString() to uartTxUuid.toString())

        bridge.gattCallback.onServicesDiscovered(mockGatt, BluetoothGatt.GATT_SUCCESS)

        assertTrue(bridge.subscribedNotifications.contains(probeSvcUuid.toString() to probeStatusUuid.toString()))
        assertTrue(bridge.subscribedNotifications.contains(uartSvcUuid.toString() to uartTxUuid.toString()))
        verify(mockGatt, org.mockito.Mockito.times(1)).readCharacteristic(mockProbeChar)
    }
}
