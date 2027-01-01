package uk.co.dnewsholme.rustrecipes

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.core.util.size
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Pure native Android BluetoothGatt + BluetoothLeScanner bridge exposed to the WebView as
 * `window.RustRecipesNativeBle`. Bypasses Chromium's Android Web Bluetooth wrapper completely
 * (avoiding the Android 17 / Chrome 159-161 BluetoothGattCharacteristicWrapper NPE).
 */
@SuppressLint("MissingPermission")
class NativeBleBridge(
    private val context: Context,
    private val webView: WebView,
    private val requestPermissions: () -> Unit,
    private val onChangeServerRequested: () -> Unit,
    private val onCheckUpdateRequested: () -> Unit,
    private val onKeepScreenOnChanged: (Boolean) -> Unit,
    private val onBatteryExemptionRequested: () -> Unit,
    private val onVibrateRequested: (Long) -> Unit,
    private val onVolumeNavChanged: (Boolean) -> Unit,
    private val onPrintRequested: (String) -> Unit,
    private val onPrintHtmlRequested: (String, String) -> Unit,
    private val onSystemBarThemeChanged: (String, Boolean) -> Unit,
    private val onCanUseBiometric: () -> Boolean,
    private val onIsBiometricLockEnabled: () -> Boolean,
    private val onSetBiometricLockEnabled: (Boolean) -> Boolean,
    private val onHasSavedBiometricLogin: () -> Boolean,
    private val onPromptBiometricLogin: () -> Unit,
    private val onSetBiometricToken: (String, String) -> Boolean,
    private val onGetBiometricTokenId: () -> String,
    private val onCanScheduleExactAlarms: () -> Boolean,
    private val onRequestExactAlarmPermission: () -> Unit,
    private val onIsNativeVoiceAvailable: () -> Boolean,
    private val onStartVoiceCommands: () -> Boolean,
    private val onStopVoiceCommands: () -> Unit,
    private val onSpeakText: (String) -> Unit,
    private val onStopSpeaking: () -> Unit,
    private val onCanWriteNfc: () -> Boolean,
    private val onWriteNfcUri: (String, String) -> Unit,
    private val onShareText: (String, String, String) -> Unit = { _, _, _ -> },
    private val onUpdateDynamicShortcuts: (String) -> Unit = {},
    private val onPullToRefreshEnabledChanged: (Boolean) -> Unit = {},
    private val onGetAppHealthJson: () -> String = { AppHealthInspector.inspect(context).toJsonString() },
    private val onOpenAppHealthAction: (String) -> Unit = {},
    private val onSetScreenSecureChanged: (Boolean) -> Unit = {},
    private val currentServerUrlProvider: () -> String? = {
        context.getSharedPreferences(BackgroundSyncWorker.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(BackgroundSyncWorker.KEY_SERVER_URL, null)
    }
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    internal var currentUrlProvider: () -> String? = { webView.url }
    private val btManager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = btManager?.adapter

    private fun isTrustedUrl(url: String?): Boolean {
        val serverUrl = currentServerUrlProvider() ?: return false
        return ServerUrlValidator.isSameOriginAndBasePath(serverUrl, url)
    }

    internal fun requireTrustedOrigin(): Boolean {
        val currentUrl = if (Looper.myLooper() == Looper.getMainLooper()) {
            currentUrlProvider()
        } else {
            val latch = java.util.concurrent.CountDownLatch(1)
            var url: String? = null
            val posted = mainHandler.post {
                try {
                    url = currentUrlProvider()
                } finally {
                    latch.countDown()
                }
            }
            if (!posted) return false
            try {
                if (!latch.await(2L, java.util.concurrent.TimeUnit.SECONDS)) return false
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
            url
        }
        val trusted = isTrustedUrl(currentUrl)
        if (!trusted) {
            Log.w("RustRecipesBridge", "Rejected bridge call from untrusted origin")
        }
        return trusted
    }

    internal var gatt: BluetoothGatt? = null
    private var scanCallback: ScanCallback? = null
    private var liveCookStarted = false
    internal var lastAddress: String? = null
    internal var manualDisconnect = false
    private var reconnectAttempts = 0
    private var reconnectRunnable: Runnable? = null
    internal var lastLiveCookTitle: String = "Live Combustion Cook"
    internal val subscribedNotifications = LinkedHashSet<Pair<String, String>>()
    private val gattQueueLock = Any()
    private val gattOpQueue = ArrayDeque<Pair<String, () -> Boolean>>()
    private var gattOpInFlight = false
    private var gattOpWatchdog: Runnable? = null

    private fun scheduleGattWatchdogLocked(label: String) {
        gattOpWatchdog?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            synchronized(gattQueueLock) {
                if (gattOpInFlight) {
                    emitDiag("warn", "native-gatt-queue", "watchdog timeout for $label")
                    gattOpInFlight = false
                    drainNextGattOpLocked()
                }
            }
        }
        gattOpWatchdog = r
        mainHandler.postDelayed(r, 5000L)
    }

    private fun enqueueGattOp(label: String, op: () -> Boolean): Boolean {
        synchronized(gattQueueLock) {
            if (gattOpInFlight) {
                gattOpQueue.addLast(label to op)
                return true
            }
            gattOpInFlight = true
            val started = try {
                op()
            } catch (_: Exception) {
                false
            }
            if (started) {
                scheduleGattWatchdogLocked(label)
                return true
            }
            gattOpInFlight = false
            drainNextGattOpLocked()
            return false
        }
    }

    private fun completeGattOp() {
        synchronized(gattQueueLock) {
            gattOpWatchdog?.let { mainHandler.removeCallbacks(it) }
            gattOpWatchdog = null
            gattOpInFlight = false
            drainNextGattOpLocked()
        }
    }

    private fun drainNextGattOpLocked() {
        while (gattOpQueue.isNotEmpty()) {
            val (label, nextOp) = gattOpQueue.removeFirst()
            gattOpInFlight = true
            val started = try {
                nextOp()
            } catch (_: Exception) {
                false
            }
            if (started) {
                scheduleGattWatchdogLocked(label)
                break
            }
            emitDiag("warn", "native-gatt-queue", "queued $label failed")
            gattOpInFlight = false
        }
    }

    private fun resetGattQueue() {
        synchronized(gattQueueLock) {
            gattOpWatchdog?.let { mainHandler.removeCallbacks(it) }
            gattOpWatchdog = null
            gattOpQueue.clear()
            gattOpInFlight = false
        }
    }

    @JavascriptInterface
    fun isAvailable(): Boolean = adapter != null

    @JavascriptInterface
    fun getVersionName(): String = BuildConfig.VERSION_NAME

    @JavascriptInterface
    fun getVersionCode(): Int = BuildConfig.VERSION_CODE

    @JavascriptInterface
    fun changeServerUrl() {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onChangeServerRequested() }
    }

    @JavascriptInterface
    fun checkForUpdate() {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onCheckUpdateRequested() }
    }

    @JavascriptInterface
    fun ensurePermissions() {
        if (!requireTrustedOrigin()) return
        mainHandler.post { requestPermissions() }
    }

    @JavascriptInterface
    fun setKeepScreenOn(enabled: Boolean) {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onKeepScreenOnChanged(enabled) }
    }

    @JavascriptInterface
    fun setScreenSecure(enabled: Boolean) {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onSetScreenSecureChanged(enabled) }
    }

    @JavascriptInterface
    fun requestBatteryOptimizationExemption() {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onBatteryExemptionRequested() }
    }

    @JavascriptInterface
    fun triggerCookAlarm(title: String, message: String) {
        if (!requireTrustedOrigin()) return
        CookTrackingService.triggerAlarm(context, title, message)
    }

    @JavascriptInterface
    fun muteCookAlarm() {
        if (!requireTrustedOrigin()) return
        CookTrackingService.muteAlarm(context)
    }

    @JavascriptInterface
    fun vibrate(durationMs: Long) {
        if (!requireTrustedOrigin()) return
        val clamped = durationMs.coerceIn(10L, 500L)
        mainHandler.post { onVibrateRequested(clamped) }
    }

    @JavascriptInterface
    fun setVolumeNavEnabled(enabled: Boolean) {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onVolumeNavChanged(enabled) }
    }

    @JavascriptInterface
    fun printCurrentPage(jobName: String) {
        if (!requireTrustedOrigin()) return
        val safeName = jobName.trim().ifBlank { "RustRecipes" }
        mainHandler.post { onPrintRequested(safeName) }
    }

    @JavascriptInterface
    fun printHtml(html: String, jobName: String) {
        if (!requireTrustedOrigin()) return
        val safeName = jobName.trim().ifBlank { "RustRecipes Report" }
        mainHandler.post { onPrintHtmlRequested(html, safeName) }
    }

    @JavascriptInterface
    fun scheduleTimer(timerId: String, label: String, durationSeconds: Long) {
        if (!requireTrustedOrigin()) return
        android.util.Log.i("RustRecipesTimer", "bridge scheduleTimer id=$timerId secs=$durationSeconds")
        mainHandler.post {
            try {
                TimerAlarmScheduler.schedule(context, timerId, label, durationSeconds)
            } catch (e: Exception) {
                android.util.Log.e("RustRecipesTimer", "scheduleTimer failed", e)
            }
        }
    }

    @JavascriptInterface
    fun cancelTimer(timerId: String) {
        if (!requireTrustedOrigin()) return
        android.util.Log.i("RustRecipesTimer", "bridge cancelTimer id=$timerId")
        mainHandler.post {
            try {
                TimerAlarmScheduler.cancel(context, timerId)
            } catch (e: Exception) {
                android.util.Log.e("RustRecipesTimer", "cancelTimer failed", e)
            }
        }
    }

    @JavascriptInterface
    fun setTimerMuted(timerId: String, muted: Boolean) {
        if (!requireTrustedOrigin()) return
        android.util.Log.i("RustRecipesTimer", "bridge setTimerMuted id=$timerId muted=$muted")
        mainHandler.post {
            try {
                TimerAlarmScheduler.setMutedAndRepost(context, timerId, muted)
            } catch (e: Exception) {
                android.util.Log.e("RustRecipesTimer", "setTimerMuted failed", e)
            }
        }
    }

    @JavascriptInterface
    fun canScheduleExactAlarms(): Boolean {
        if (!requireTrustedOrigin()) return false
        return onCanScheduleExactAlarms()
    }

    @JavascriptInterface
    fun requestExactAlarmPermission() {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onRequestExactAlarmPermission() }
    }

    @JavascriptInterface
    fun isNativeVoiceAvailable(): Boolean {
        if (!requireTrustedOrigin()) return false
        return onIsNativeVoiceAvailable()
    }

    @JavascriptInterface
    fun startVoiceCommands(): Boolean {
        if (!requireTrustedOrigin()) return false
        return onStartVoiceCommands()
    }

    @JavascriptInterface
    fun stopVoiceCommands() {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onStopVoiceCommands() }
    }

    @JavascriptInterface
    fun speakText(text: String) {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onSpeakText(text) }
    }

    @JavascriptInterface
    fun stopSpeaking() {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onStopSpeaking() }
    }

    @JavascriptInterface
    fun canWriteNfc(): Boolean {
        if (!requireTrustedOrigin()) return false
        return onCanWriteNfc()
    }

    @JavascriptInterface
    fun writeNfcUri(uri: String, label: String) {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onWriteNfcUri(uri, label) }
    }

    @JavascriptInterface
    fun setSystemBarTheme(bgHex: String, isLight: Boolean) {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onSystemBarThemeChanged(bgHex, isLight) }
    }

    @JavascriptInterface
    fun canUseBiometric(): Boolean {
        if (!requireTrustedOrigin()) return false
        return onCanUseBiometric()
    }

    @JavascriptInterface
    fun isBiometricLockEnabled(): Boolean {
        if (!requireTrustedOrigin()) return false
        return onIsBiometricLockEnabled()
    }

    @JavascriptInterface
    fun setBiometricLockEnabled(enabled: Boolean): Boolean {
        if (!requireTrustedOrigin()) return false
        return onSetBiometricLockEnabled(enabled)
    }

    @JavascriptInterface
    fun hasSavedBiometricLogin(): Boolean {
        if (!requireTrustedOrigin()) return false
        return onHasSavedBiometricLogin()
    }

    @JavascriptInterface
    fun promptBiometricLogin() {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onPromptBiometricLogin() }
    }

    @JavascriptInterface
    fun setBiometricToken(token: String, tokenId: String): Boolean {
        if (!requireTrustedOrigin()) return false
        return onSetBiometricToken(token, tokenId)
    }

    @JavascriptInterface
    fun getBiometricTokenId(): String {
        if (!requireTrustedOrigin()) return ""
        return onGetBiometricTokenId()
    }

    @JavascriptInterface
    fun shareText(title: String, text: String, url: String) {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onShareText(title, text, url) }
    }

    @JavascriptInterface
    fun updateDynamicShortcuts(shortcutsJson: String) {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onUpdateDynamicShortcuts(shortcutsJson) }
    }

    @JavascriptInterface
    fun setPullToRefreshEnabled(enabled: Boolean) {
        if (!requireTrustedOrigin()) return
        mainHandler.post { onPullToRefreshEnabledChanged(enabled) }
    }

    @JavascriptInterface
    fun getAppHealthJson(): String {
        if (!requireTrustedOrigin()) return ""
        return onGetAppHealthJson()
    }

    @JavascriptInterface
    fun openAppHealthAction(action: String) {
        if (!requireTrustedOrigin()) return
        val clean = action.trim()
        if (clean.isEmpty()) return
        mainHandler.post { onOpenAppHealthAction(clean) }
    }

    fun emitBiometricLoginResult(success: Boolean, message: String? = null, token: String? = null) {
        emit(
            JSONObject().apply {
                put("type", "biometricLoginResult")
                put("success", success)
                if (!message.isNullOrBlank()) put("message", message)
                if (!token.isNullOrBlank()) put("token", token)
            },
            requireTrustedOrigin = true
        )
    }

    @JavascriptInterface
    fun getBackgroundSyncIntervalHours(): Int {
        if (!requireTrustedOrigin()) return 0
        val prefs = context.getSharedPreferences(BackgroundSyncWorker.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(
            BackgroundSyncWorker.KEY_BG_SYNC_INTERVAL_HOURS,
            BackgroundSyncWorker.DEFAULT_INTERVAL_HOURS
        ).toInt()
    }

    @JavascriptInterface
    fun setBackgroundSyncIntervalHours(hours: Int) {
        if (!requireTrustedOrigin()) return
        BackgroundSyncScheduler.schedule(context, hours.toLong())
    }

    @JavascriptInterface
    fun getLastBackgroundSyncAt(): Long {
        if (!requireTrustedOrigin()) return 0L
        val prefs = context.getSharedPreferences(BackgroundSyncWorker.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(BackgroundSyncWorker.KEY_LAST_BG_SYNC_AT, 0L)
    }

    @JavascriptInterface
    fun triggerBackgroundSyncNow() {
        if (!requireTrustedOrigin()) return
        BackgroundSyncScheduler.runNow(context)
    }

    @JavascriptInterface
    fun consumeBackgroundSyncSnapshot(): String {
        if (!requireTrustedOrigin()) return ""
        return BackgroundSyncScheduler.consumeCachedSnapshot(context)
    }

    fun emitUiAction(action: String) {
        emit(JSONObject().apply {
            put("type", "uiAction")
            put("action", action)
        })
    }

    fun emitVolumeKey(direction: String) {
        emit(JSONObject().apply {
            put("type", "volumeKey")
            put("direction", direction)
        })
    }

    fun emitVoiceCommand(command: String, transcript: String, minutes: Int? = null) {
        emit(JSONObject().apply {
            put("type", "voiceCommand")
            put("command", command)
            put("transcript", transcript)
            if (minutes != null) put("minutes", minutes)
        })
    }

    fun emitVoiceState(listening: Boolean, error: String? = null) {
        emit(JSONObject().apply {
            put("type", "voiceState")
            put("listening", listening)
            if (!error.isNullOrBlank()) put("error", error)
        })
    }

    private fun emitDiag(level: String, op: String, detail: String) {
        emit(JSONObject().apply {
            put("type", "diag")
            put("level", level)
            put("op", op)
            put("detail", detail)
        })
    }

    @JavascriptInterface
    fun startScan(serviceUuidsJson: String?) {
        if (!requireTrustedOrigin()) return
        val scanner = adapter?.bluetoothLeScanner ?: run {
            emitError("BLE scanner unavailable")
            return
        }
        stopScan()

        val filters = mutableListOf<ScanFilter>()
        if (!serviceUuidsJson.isNullOrBlank()) {
            try {
                val arr = JSONArray(serviceUuidsJson)
                for (i in 0 until arr.length()) {
                    val uuidStr = arr.optString(i)
                    if (uuidStr.isNotBlank()) {
                        filters.add(
                            ScanFilter.Builder()
                                .setServiceUuid(ParcelUuid(UUID.fromString(uuidStr)))
                                .build()
                        )
                    }
                }
            } catch (_: Exception) {
                // Fall back to unfiltered scan
            }
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val mfg = result.scanRecord?.manufacturerSpecificData
                val mfgObj = JSONObject()
                if (mfg != null) {
                    for (i in 0 until mfg.size) {
                        val id = mfg.keyAt(i)
                        val bytes = mfg.valueAt(i)
                        mfgObj.put(id.toString(), Base64.encodeToString(bytes, Base64.NO_WRAP))
                    }
                }
                emit(
                    JSONObject().apply {
                        put("type", "scanResult")
                        put("deviceId", result.device.address)
                        put("name", result.device.name ?: result.scanRecord?.deviceName ?: JSONObject.NULL)
                        put("rssi", result.rssi)
                        put("manufacturerData", mfgObj)
                    }
                )
            }

            override fun onScanFailed(errorCode: Int) {
                emitError("BLE scan failed (code $errorCode)")
            }
        }
        scanCallback = cb
        try {
            if (filters.isEmpty()) scanner.startScan(null, settings, cb)
            else scanner.startScan(filters, settings, cb)
        } catch (e: SecurityException) {
            emitError("Bluetooth scan permission required")
            mainHandler.post { requestPermissions() }
        }
    }

    @JavascriptInterface
    fun stopScan() {
        if (!requireTrustedOrigin()) return
        stopScanInternal()
    }

    private fun stopScanInternal() {
        val cb = scanCallback ?: return
        scanCallback = null
        try {
            adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {
        }
    }

    @JavascriptInterface
    fun connect(deviceAddress: String) {
        if (!requireTrustedOrigin()) return
        val device = try {
            adapter?.getRemoteDevice(deviceAddress)
        } catch (_: IllegalArgumentException) {
            null
        } ?: run {
            emitError("Invalid BLE address: $deviceAddress")
            return
        }

        manualDisconnect = false
        reconnectAttempts = 0
        lastAddress = deviceAddress
        cancelReconnect()
        closeGattOnly()
        try {
            emitDiag("info", "native-gatt-connect", "connecting to $deviceAddress")
            gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: SecurityException) {
            emitDiag("error", "native-gatt-connect", "missing BLUETOOTH_CONNECT permission")
            emitError("Bluetooth connect permission required")
            mainHandler.post { requestPermissions() }
        }
    }

    @JavascriptInterface
    fun disconnect() {
        if (!requireTrustedOrigin()) return
        disconnectInternal()
    }

    private fun disconnectInternal() {
        manualDisconnect = true
        lastAddress = null
        reconnectAttempts = 0
        subscribedNotifications.clear()
        cancelReconnect()
        closeGattOnly()
    }

    private fun cancelReconnect() {
        reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
        reconnectRunnable = null
    }

    private fun closeGattOnly() {
        resetGattQueue()
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {
        } finally {
            gatt = null
        }
    }

    @JavascriptInterface
    fun read(serviceUuid: String, charUuid: String): Boolean {
        if (!requireTrustedOrigin()) return false
        if (gatt == null) return false
        val ch = findCharacteristic(serviceUuid, charUuid) ?: return false
        return enqueueGattOp("read:$charUuid") {
            val curGatt = gatt ?: return@enqueueGattOp false
            try {
                curGatt.readCharacteristic(ch)
            } catch (_: SecurityException) {
                false
            }
        }
    }

    @JavascriptInterface
    fun write(serviceUuid: String, charUuid: String, base64Data: String, withResponse: Boolean): Boolean {
        if (!requireTrustedOrigin()) return false
        if (gatt == null) return false
        val ch = findCharacteristic(serviceUuid, charUuid) ?: return false
        val bytes = try {
            Base64.decode(base64Data, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return false
        }
        val writeType = if (withResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        return enqueueGattOp("write:$charUuid") {
            val curGatt = gatt ?: return@enqueueGattOp false
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    curGatt.writeCharacteristic(ch, bytes, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    ch.writeType = writeType
                    @Suppress("DEPRECATION")
                    ch.value = bytes
                    @Suppress("DEPRECATION")
                    curGatt.writeCharacteristic(ch)
                }
            } catch (_: SecurityException) {
                false
            }
        }
    }

    @JavascriptInterface
    fun startNotifications(serviceUuid: String, charUuid: String): Boolean {
        if (!requireTrustedOrigin()) return false
        return startNotificationsInternal(serviceUuid, charUuid)
    }

    private fun startNotificationsInternal(serviceUuid: String, charUuid: String): Boolean {
        val g = gatt ?: return false
        val ch = findCharacteristic(serviceUuid, charUuid) ?: return false
        return try {
            if (!g.setCharacteristicNotification(ch, true)) return false
            subscribedNotifications.add(serviceUuid to charUuid)
            val cccd = ch.getDescriptor(CCCD_UUID) ?: return true
            val enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            enqueueGattOp("notify:$charUuid") {
                val curGatt = gatt ?: return@enqueueGattOp false
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        curGatt.writeDescriptor(cccd, enable) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        cccd.value = enable
                        @Suppress("DEPRECATION")
                        curGatt.writeDescriptor(cccd)
                    }
                } catch (_: SecurityException) {
                    false
                }
            }
        } catch (_: SecurityException) {
            false
        }
    }

    @JavascriptInterface
    fun stopNotifications(serviceUuid: String, charUuid: String): Boolean {
        if (!requireTrustedOrigin()) return false
        subscribedNotifications.remove(serviceUuid to charUuid)
        val g = gatt ?: return false
        val ch = findCharacteristic(serviceUuid, charUuid) ?: return false
        return try {
            g.setCharacteristicNotification(ch, false)
        } catch (_: SecurityException) {
            false
        }
    }

    @JavascriptInterface
    fun updateLiveCook(json: String) {
        if (!requireTrustedOrigin()) return
        try {
            val obj = JSONObject(json)
            val isStart = !liveCookStarted
            liveCookStarted = true
            val title = obj.optString("title", "Live Combustion Cook")
            lastLiveCookTitle = title
            CookTrackingService.startOrUpdate(
                context = context,
                isStart = isStart,
                title = title,
                coreC = if (obj.has("coreC") && !obj.isNull("coreC")) obj.optDouble("coreC") else Double.NaN,
                surfaceC = if (obj.has("surfaceC") && !obj.isNull("surfaceC")) obj.optDouble("surfaceC") else Double.NaN,
                ambientC = if (obj.has("ambientC") && !obj.isNull("ambientC")) obj.optDouble("ambientC") else Double.NaN,
                targetC = if (obj.has("targetC") && !obj.isNull("targetC")) obj.optDouble("targetC") else Double.NaN,
                startC = if (obj.has("startC") && !obj.isNull("startC")) obj.optDouble("startC") else Double.NaN,
                etaSeconds = obj.optInt("etaSeconds", -1),
                stage = obj.optString("stage", "Cooking"),
                desiredCookC = if (obj.has("desiredCookC") && !obj.isNull("desiredCookC")) obj.optDouble("desiredCookC") else Double.NaN,
                safeCookLabel = obj.optString("safeCookLabel", "").trim()
            )
        } catch (e: Exception) {
            emitError("Live cook notification update failed: ${e.message}")
        }
    }

    @JavascriptInterface
    fun stopLiveCook() {
        if (!requireTrustedOrigin()) return
        liveCookStarted = false
        CookTrackingService.stop(context)
    }

    fun cleanup() {
        stopScanInternal()
        disconnectInternal()
    }

    private fun findCharacteristic(serviceUuid: String, charUuid: String): BluetoothGattCharacteristic? {
        return try {
            val svc = gatt?.getService(UUID.fromString(serviceUuid)) ?: return null
            svc.getCharacteristic(UUID.fromString(charUuid))
        } catch (_: Exception) {
            null
        }
    }

    internal val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                reconnectAttempts = 0
                cancelReconnect()
                emitDiag("info", "native-gatt-state", "connected ${g.device.address}")
                emit(JSONObject().apply {
                    put("type", "connected")
                    put("deviceId", g.device.address)
                })
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                resetGattQueue()
                val addr = lastAddress
                val decision = BleReconnectPolicy.nextDecision(
                    attempt = reconnectAttempts + 1,
                    manualDisconnect = manualDisconnect || addr == null,
                    liveCookActive = liveCookStarted
                )
                emitDiag("warn", "native-gatt-state", "disconnected ${g.device.address} (status=$status, willReconnect=${decision.shouldRetry})")
                emit(JSONObject().apply {
                    put("type", "disconnected")
                    put("deviceId", g.device.address)
                    put("status", status)
                    put("willReconnect", decision.shouldRetry)
                    put("attempt", reconnectAttempts + 1)
                })
                if (decision.shouldRetry && addr != null) {
                    reconnectAttempts++
                    emitDiag(
                        "info",
                        "native-gatt-reconnect",
                        "attempt $reconnectAttempts in ${decision.delayMs}ms (autoConnect=${decision.useAutoConnect})"
                    )
                    emit(JSONObject().apply {
                        put("type", "reconnecting")
                        put("deviceId", addr)
                        put("attempt", reconnectAttempts)
                        put("delayMs", decision.delayMs)
                        put("autoConnect", decision.useAutoConnect)
                    })
                    if (liveCookStarted) {
                        CookTrackingService.startOrUpdate(
                            context = context,
                            isStart = false,
                            title = lastLiveCookTitle,
                            coreC = Double.NaN,
                            surfaceC = Double.NaN,
                            ambientC = Double.NaN,
                            targetC = Double.NaN,
                            startC = Double.NaN,
                            etaSeconds = -1,
                            stage = "Reconnecting…"
                        )
                    }
                    val task = Runnable {
                        if (!manualDisconnect && lastAddress == addr) {
                            try {
                                closeGattOnly()
                                val dev = adapter?.getRemoteDevice(addr)
                                if (dev != null) {
                                    gatt = dev.connectGatt(context, decision.useAutoConnect, this, BluetoothDevice.TRANSPORT_LE)
                                }
                            } catch (_: Exception) {
                            }
                        }
                    }
                    reconnectRunnable = task
                    mainHandler.postDelayed(task, decision.delayMs)
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val services = JSONArray()
            if (status == BluetoothGatt.GATT_SUCCESS) {
                for (svc in g.services) {
                    val chars = JSONArray()
                    for (ch in svc.characteristics) {
                        chars.put(ch.uuid.toString())
                    }
                    services.put(JSONObject().apply {
                        put("uuid", svc.uuid.toString())
                        put("characteristics", chars)
                    })
                }
                // Re-subscribe any active notifications after an auto-reconnect (even if backgrounded)
                for ((svcUuid, charUuid) in subscribedNotifications.toList()) {
                    try {
                        startNotificationsInternal(svcUuid, charUuid)
                    } catch (_: Exception) {
                    }
                }
            }
            emitDiag("info", "native-services", "discovered ${services.length()} services (status=$status)")
            emit(JSONObject().apply {
                put("type", "servicesDiscovered")
                put("status", status)
                put("services", services)
            })
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            emitCharacteristicEvent("read", characteristic, value, status)
            completeGattOp()
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            @Suppress("DEPRECATION")
            emitCharacteristicEvent("read", characteristic, characteristic.value ?: ByteArray(0), status)
            completeGattOp()
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            emitCharacteristicEvent("notification", characteristic, value, BluetoothGatt.GATT_SUCCESS)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            emitCharacteristicEvent("notification", characteristic, characteristic.value ?: ByteArray(0), BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            emitDiag(if (status == BluetoothGatt.GATT_SUCCESS) "info" else "warn", "native-write", "${characteristic.uuid} status=$status")
            emit(JSONObject().apply {
                put("type", "write")
                put("serviceUuid", characteristic.service.uuid.toString())
                put("charUuid", characteristic.uuid.toString())
                put("status", status)
            })
            completeGattOp()
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            emit(JSONObject().apply {
                put("type", "descriptorWrite")
                put("serviceUuid", descriptor.characteristic.service.uuid.toString())
                put("charUuid", descriptor.characteristic.uuid.toString())
                put("status", status)
            })
            completeGattOp()
        }
    }

    private fun emitCharacteristicEvent(
        type: String,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int
    ) {
        emit(JSONObject().apply {
            put("type", type)
            put("serviceUuid", characteristic.service.uuid.toString())
            put("charUuid", characteristic.uuid.toString())
            put("status", status)
            put("value", Base64.encodeToString(value, Base64.NO_WRAP))
        })
    }

    private fun emitError(message: String) {
        emit(JSONObject().apply {
            put("type", "error")
            put("message", message)
        })
    }

    private fun emit(event: JSONObject, requireTrustedOrigin: Boolean = false) {
        val payload = event.toString()
        mainHandler.post {
            if (requireTrustedOrigin && !isTrustedUrl(currentUrlProvider())) {
                Log.w("RustRecipesBridge", "Blocked sensitive event delivery to untrusted origin")
                return@post
            }
            webView.evaluateJavascript(
                "window.__rrNativeBleEvent && window.__rrNativeBleEvent($payload);",
                null
            )
        }
    }

    companion object {
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
