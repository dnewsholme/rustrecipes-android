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
}
