package uk.co.dnewsholme.rustrecipes

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.core.view.isVisible
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    internal lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var errorOverlay: View
    private lateinit var errorStatusBadge: TextView
    private lateinit var errorTitleText: TextView
    private lateinit var errorDetailText: TextView
    private lateinit var errorHintText: TextView
    private lateinit var errorCodeText: TextView
    private lateinit var bleBridge: NativeBleBridge
    private lateinit var webViewBackCallback: OnBackPressedCallback
    private lateinit var cookVoiceController: CookVoiceController
    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }
    private val biometricVault by lazy { BiometricTokenVault() }
    private val mainFrameTimeoutHandler = Handler(Looper.getMainLooper())
    private val mainFrameTimeoutRunnable = Runnable {
        if (!pageLoadedOnce && ServerUrlValidator.shouldAutoFallbackToCache(autoCacheFallbackAttempted, true)) {
            autoCacheFallbackAttempted = true
            updateWebViewCacheMode(forceOffline = true)
            val savedUrl = prefs.getString(KEY_SERVER_URL, null)
            val target = webView.url?.takeIf { it.isNotBlank() && !it.startsWith("data:") } ?: savedUrl
            if (!target.isNullOrBlank()) {
                webView.stopLoading()
                webView.loadUrl(target)
            }
        }
    }
    private var volumeNavEnabled = false
    private var pullToRefreshEnabled = true
    private var biometricPromptInFlight = false
    private var pageLoadedOnce = false
    private var autoCacheFallbackAttempted = false
    private var pendingSharedFilePayload: org.json.JSONObject? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraUri: Uri? = null
    private var networkCallbackRegistered = false
    private var pendingNfcWriteUri: String? = null
    private var nfcWriteDialog: AlertDialog? = null
    internal var pendingAuthState: String?
        get() = prefs.getString(KEY_PENDING_AUTH_STATE, null)
        set(value) {
            prefs.edit {
                if (value == null) remove(KEY_PENDING_AUTH_STATE)
                else putString(KEY_PENDING_AUTH_STATE, value)
            }
        }
    internal var pendingAuthStateCreatedAtMs: Long
        get() = prefs.getLong(KEY_PENDING_AUTH_STATE_CREATED_AT, 0L)
        set(value) {
            prefs.edit {
                if (value <= 0L) remove(KEY_PENDING_AUTH_STATE_CREATED_AT)
                else putLong(KEY_PENDING_AUTH_STATE_CREATED_AT, value)
            }
        }
    private var flushCookiesOnNextPageFinish = false
    private var manualScreenSecureOverride: Boolean? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            runOnUiThread {
                updateWebViewCacheMode(forceOffline = false)
                webView.evaluateJavascript("window.dispatchEvent(new Event('online'));", null)
            }
        }

        override fun onLost(network: Network) {
            runOnUiThread {
                updateWebViewCacheMode(forceOffline = false)
                webView.evaluateJavascript("window.dispatchEvent(new Event('offline'));", null)
            }
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback ?: return@registerForActivityResult
        filePathCallback = null
        val capturedUri = pendingCameraUri
        pendingCameraUri = null
        if (result.resultCode != RESULT_OK) {
            callback.onReceiveValue(null)
            cleanupStaleCameraCaptures()
            return@registerForActivityResult
        }
        val data = result.data
        val uris: Array<Uri>? = when {
            data?.clipData != null && data.clipData!!.itemCount > 0 -> {
                Array(data.clipData!!.itemCount) { idx -> data.clipData!!.getItemAt(idx).uri }
            }
            data?.data != null -> arrayOf(data.data!!)
            capturedUri != null -> arrayOf(capturedUri)
            else -> null
        }
        callback.onReceiveValue(uris)
        if (capturedUri != null) {
            // Allow the WebView brief time to read the captured image before cleanup
            mainFrameTimeoutHandler.postDelayed({ cleanupStaleCameraCaptures() }, CAMERA_CLEANUP_DELAY_MS)
        }
    }

    private val cookActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.getStringExtra(CookTrackingService.EXTRA_UI_ACTION) ?: return
            if (action.startsWith("timerCancel:")) {
                val id = org.json.JSONObject.quote(action.removePrefix("timerCancel:"))
                webView.evaluateJavascript(
                    "window.dispatchEvent(new CustomEvent('rr-timer-cancel',{detail:{id:$id}}));",
                    null
                )
                return
            }
            if (action.startsWith("timerExtend:")) {
                val parts = action.removePrefix("timerExtend:").split(':')
                if (parts.size >= 2) {
                    val id = org.json.JSONObject.quote(parts[0])
                    val deltaSeconds = parts[1].toLongOrNull() ?: TimerAlarmHelper.ADD_MINUTE_SECONDS
                    webView.evaluateJavascript(
                        "window.dispatchEvent(new CustomEvent('rr-timer-extend',{detail:{id:$id,deltaSeconds:$deltaSeconds}}));",
                        null
                    )
                }
                return
            }
            bleBridge.emitUiAction(action)
        }
    }

    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            cookVoiceController.startListening()
        } else {
            bleBridge.emitVoiceState(false, "Microphone permission denied.")
        }
    }

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* Permissions granted/denied handled lazily by BLE calls */ }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor("#0F1115".toColorInt())
        }
        val root = rootContainer
        webView = WebView(this).apply {
            setBackgroundColor("#0F1115".toColorInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        swipeRefresh = SwipeRefreshLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setColorSchemeColors("#F59E0B".toColorInt())
            setProgressBackgroundColorSchemeColor("#161920".toColorInt())
            setOnChildScrollUpCallback { _, _ ->
                !pullToRefreshEnabled || errorOverlay.isVisible || webView.scrollY > 0
            }
            setOnRefreshListener {
                performHaptic(18L)
                setErrorOverlayVisible(false)
                autoCacheFallbackAttempted = false
                updateWebViewCacheMode(forceOffline = false)
                webView.reload()
            }
            addView(webView)
        }
        root.addView(swipeRefresh)
        errorOverlay = buildErrorOverlay()
        root.addView(errorOverlay)
        setContentView(root)

        // Android 15/16+ enforces edge-to-edge: pad WebView away from status bar, nav bar, cutout & keyboard
        WindowInsetsControllerCompat(window, root).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        if (prefs.getInt(KEY_LAST_VERSION_CODE, 0) != BuildConfig.VERSION_CODE) {
            webView.clearCache(true)
            // Purge any stray root-path (Path=/) admin_session cookie left by older versions
            val saved = prefs.getString(KEY_SERVER_URL, null)
            if (!saved.isNullOrBlank()) {
                purgeStaleRootSessionCookie(saved)
            }
            prefs.edit { putInt(KEY_LAST_VERSION_CODE, BuildConfig.VERSION_CODE) }
        }
        cleanupStaleCameraCaptures()
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = "$userAgentString RustRecipesAndroid/${BuildConfig.VERSION_NAME}"
        }
        updateWebViewCacheMode(forceOffline = false)
        registerNetworkCallback()
        try {
            biometricVault.migrateLegacyPlaintextIfNeeded(prefs)
        } catch (_: Exception) {
        }
        DynamicShortcutManager.ensureDefaultsIfEmpty(this)
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, false)
        }

        cookVoiceController = CookVoiceController(
            context = this,
            onCommand = { cmd, transcript ->
                when (cmd) {
                    VoiceCommandParser.VoiceCommand.NextStep ->
                        bleBridge.emitVoiceCommand("next", transcript)
                    VoiceCommandParser.VoiceCommand.PrevStep ->
                        bleBridge.emitVoiceCommand("previous", transcript)
                    VoiceCommandParser.VoiceCommand.RepeatStep ->
                        bleBridge.emitVoiceCommand("repeat", transcript)
                    is VoiceCommandParser.VoiceCommand.StartTimer ->
                        bleBridge.emitVoiceCommand("timer", transcript, cmd.minutes)
                    VoiceCommandParser.VoiceCommand.None -> Unit
                }
            },
            onListeningChanged = { listening, error ->
                bleBridge.emitVoiceState(listening, error)
            }
        )

        bleBridge = NativeBleBridge(
            context = this,
            webView = webView,
            requestPermissions = ::requestBleAndNotificationPermissions,
            onChangeServerRequested = { showServerUrlDialog(canCancel = true) },
            onCheckUpdateRequested = { UpdateChecker.check(this, silentIfUpToDate = false) },
            onKeepScreenOnChanged = { enabled ->
                if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            },
            onBatteryExemptionRequested = ::requestBatteryOptimizationExemption,
            onVibrateRequested = ::performHaptic,
            onVolumeNavChanged = { enabled -> volumeNavEnabled = enabled },
            onPrintRequested = ::printWebView,
            onPrintHtmlRequested = ::printHtmlDocument,
            onSystemBarThemeChanged = ::applySystemBarTheme,
            onCanUseBiometric = ::canUseBiometric,
            onIsBiometricLockEnabled = { prefs.getBoolean(KEY_BIOMETRIC_LOCK, false) },
            onSetBiometricLockEnabled = ::setBiometricLoginEnabled,
            onHasSavedBiometricLogin = ::hasSavedBiometricLogin,
            onPromptBiometricLogin = ::promptBiometricLogin,
            onSetBiometricToken = ::setBiometricToken,
            onGetBiometricTokenId = { prefs.getString(BiometricTokenVault.KEY_BIOMETRIC_TOKEN_ID, "").orEmpty() },
            onCanScheduleExactAlarms = { TimerAlarmScheduler.canScheduleExactAlarms(this) },
            onRequestExactAlarmPermission = ::requestExactAlarmPermission,
            onIsNativeVoiceAvailable = { cookVoiceController.isAvailable() },
            onStartVoiceCommands = ::startVoiceCommands,
            onStopVoiceCommands = { cookVoiceController.stopListening() },
            onSpeakText = { text -> cookVoiceController.speak(text) },
            onStopSpeaking = { cookVoiceController.stopSpeaking() },
            onCanWriteNfc = ::canWriteNfc,
            onWriteNfcUri = ::beginNfcWrite,
            onShareText = ::shareViaAndroidSheet,
            onUpdateDynamicShortcuts = { json -> DynamicShortcutManager.updateFromJson(this, json) },
            onPullToRefreshEnabledChanged = ::updatePullToRefreshEnabled,
            onGetAppHealthJson = { AppHealthInspector.inspect(this).toJsonString() },
            onOpenAppHealthAction = ::openAppHealthAction,
            onSetScreenSecureChanged = { enabled ->
                manualScreenSecureOverride = enabled
                applyScreenSecure(enabled)
            },
            currentServerUrlProvider = { prefs.getString(KEY_SERVER_URL, null) }
        )
        ContextCompat.registerReceiver(
            this,
            cookActionReceiver,
            IntentFilter(CookTrackingService.BROADCAST_COOK_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        webView.addJavascriptInterface(bleBridge, "RustRecipesNativeBle")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                pendingCameraUri = null

                val isCapture = params?.isCaptureEnabled == true
                if (isCapture) {
                    val cameraDir = File(cacheDir, "camera").apply { mkdirs() }
                    val photoFile = File.createTempFile("capture_", ".jpg", cameraDir)
                    val uri = FileProvider.getUriForFile(
                        this@MainActivity,
                        "${packageName}.fileprovider",
                        photoFile
                    )
                    pendingCameraUri = uri
                    val camIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                        putExtra(MediaStore.EXTRA_OUTPUT, uri)
                        addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    }
                    return try {
                        fileChooserLauncher.launch(camIntent)
                        true
                    } catch (_: Exception) {
                        pendingCameraUri = null
                        filePathCallback?.onReceiveValue(null)
                        filePathCallback = null
                        false
                    }
                }

                val intent = try {
                    params?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                } catch (_: Exception) {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = null
                    return false
                }
                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = null
                    false
                }
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                updateScreenSecureForUrl(url)
                if (::webViewBackCallback.isInitialized) {
                    webViewBackCallback.isEnabled = webView.canGoBack()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                swipeRefresh.isRefreshing = false
                mainFrameTimeoutHandler.removeCallbacks(mainFrameTimeoutRunnable)
                updateScreenSecureForUrl(url)
                if (url != null && !url.startsWith("data:")) {
                    pageLoadedOnce = true
                    if (flushCookiesOnNextPageFinish) {
                        flushCookiesOnNextPageFinish = false
                        CookieManager.getInstance().flush()
                    }
                    if (errorOverlay.isVisible) {
                        setErrorOverlayVisible(false)
                    }
                    deliverPendingSharedFile()
                }
                if (::webViewBackCallback.isInitialized) {
                    webViewBackCallback.isEnabled = webView.canGoBack()
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    mainFrameTimeoutHandler.removeCallbacks(mainFrameTimeoutRunnable)
                    swipeRefresh.isRefreshing = false
                    if (ServerUrlValidator.shouldAutoFallbackToCache(autoCacheFallbackAttempted, true)) {
                        autoCacheFallbackAttempted = true
                        updateWebViewCacheMode(forceOffline = true)
                        val failingUrl = request.url?.toString()
                        if (!failingUrl.isNullOrBlank()) {
                            webView.loadUrl(failingUrl)
                            return
                        }
                    }
                    showErrorOverlay(error?.errorCode, error?.description?.toString())
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url ?: return false
                val scheme = url.scheme?.lowercase() ?: return false
                if (scheme == "http" || scheme == "https") {
                    val path = url.path ?: ""
                    if (path.endsWith("/login/oidc") || path.endsWith("/login/google")) {
                        val state = issuePendingAuthState()
                        val mobileUri = url.buildUpon()
                            .appendQueryParameter("mobile", "1")
                            .appendQueryParameter("mobile_state", state)
                            .build()
                        CustomTabsIntent.Builder().build().launchUrl(this@MainActivity, mobileUri)
                        return true
                    }
                    val savedUrl = prefs.getString(KEY_SERVER_URL, null)
                    if (!savedUrl.isNullOrBlank() &&
                        !ServerUrlValidator.isSameOriginAndBasePath(savedUrl, url.toString())
                    ) {
                        CustomTabsIntent.Builder().build().launchUrl(this@MainActivity, url)
                        return true
                    }
                    return false
                }
                if (scheme == "rustrecipes" && url.host == "auth") {
                    if (request.isForMainFrame) {
                        val savedUrl = prefs.getString(KEY_SERVER_URL, null)
                        if (!savedUrl.isNullOrBlank()) {
                            handleAuthCallbackUri(savedUrl, url)
                        }
                    }
                    return true
                }
                if (!ServerUrlValidator.isAllowedExternalScheme(scheme) || !request.hasGesture()) {
                    return true
                }
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, url))
                    true
                } catch (_: Exception) {
                    true
                }
            }
        }

        webViewBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                    isEnabled = webView.canGoBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, webViewBackCallback)

        requestBleAndNotificationPermissions()

        val savedUrl = prefs.getString(KEY_SERVER_URL, null)
        if (savedUrl.isNullOrBlank()) {
            showServerUrlDialog(canCancel = false)
        } else {
            loadInitialUrl(savedUrl, intent)
            UpdateChecker.check(this, silentIfUpToDate = true)
            val syncHours = prefs.getLong(
                BackgroundSyncWorker.KEY_BG_SYNC_INTERVAL_HOURS,
                BackgroundSyncWorker.DEFAULT_INTERVAL_HOURS
            )
            BackgroundSyncScheduler.schedule(this, syncHours)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (handlePendingNfcWrite(intent)) return
        val savedUrl = prefs.getString(KEY_SERVER_URL, null) ?: return
        if (!handleAuthCallbackIntent(savedUrl, intent) &&
            !handleDeepLinkIntent(savedUrl, intent) &&
            !handleOpenPathIntent(savedUrl, intent)
        ) {
            handleShareIntent(savedUrl, intent)
        }
    }

    override fun onPause() {
        super.onPause()
        if (::cookVoiceController.isInitialized) {
            cookVoiceController.stopListening()
        }
        if (pendingNfcWriteUri != null) {
            disableNfcForegroundDispatch()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeNavEnabled) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    bleBridge.emitVolumeKey("up")
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    bleBridge.emitVolumeKey("down")
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun performHaptic(durationMs: Long) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            vibrator?.vibrate(
                VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        } catch (_: Exception) {
        }
    }

    private fun updatePullToRefreshEnabled(enabled: Boolean) {
        pullToRefreshEnabled = enabled
        if (::swipeRefresh.isInitialized) {
            swipeRefresh.isEnabled = enabled && (!::errorOverlay.isInitialized || !errorOverlay.isVisible)
            if (!enabled) {
                swipeRefresh.isRefreshing = false
            }
        }
    }

    private fun setErrorOverlayVisible(visible: Boolean) {
        errorOverlay.isVisible = visible
        if (::swipeRefresh.isInitialized) {
            swipeRefresh.isEnabled = pullToRefreshEnabled && !visible
            if (visible) swipeRefresh.isRefreshing = false
        }
    }

    private fun buildErrorOverlay(): View {
        val overlay = layoutInflater.inflate(R.layout.view_error_overlay, rootContainer, false)
        errorStatusBadge = overlay.findViewById(R.id.error_status_badge)
        errorTitleText = overlay.findViewById(R.id.error_title)
        errorDetailText = overlay.findViewById(R.id.error_detail)
        errorHintText = overlay.findViewById(R.id.error_hint)
        errorCodeText = overlay.findViewById(R.id.error_code)

        overlay.findViewById<View>(R.id.btn_error_retry).setOnClickListener {
            setErrorOverlayVisible(false)
            autoCacheFallbackAttempted = false
            updateWebViewCacheMode(forceOffline = false)
            val savedUrl = prefs.getString(KEY_SERVER_URL, null)
            if (!savedUrl.isNullOrBlank()) loadUrlWithWatchdog(savedUrl)
            else webView.reload()
        }
        overlay.findViewById<View>(R.id.btn_error_open_offline).setOnClickListener {
            setErrorOverlayVisible(false)
            updateWebViewCacheMode(forceOffline = true)
            val savedUrl = prefs.getString(KEY_SERVER_URL, null)
            if (!savedUrl.isNullOrBlank()) webView.loadUrl(savedUrl)
            else webView.reload()
        }
        overlay.findViewById<View>(R.id.btn_error_open_shopping).setOnClickListener {
            setErrorOverlayVisible(false)
            updateWebViewCacheMode(forceOffline = true)
            val savedUrl = prefs.getString(KEY_SERVER_URL, null)
            val shoppingUrl = savedUrl?.let { ServerUrlValidator.buildRouteUrl(it, "/shopping-list") }
            if (!shoppingUrl.isNullOrBlank()) webView.loadUrl(shoppingUrl)
            else webView.reload()
        }
        overlay.findViewById<View>(R.id.btn_error_change_server).setOnClickListener {
            showServerUrlDialog(canCancel = true)
        }
        overlay.findViewById<View>(R.id.btn_error_app_health).setOnClickListener {
            showAppHealthDialog()
        }
        return overlay
    }

    private fun showErrorOverlay(errorCode: Int?, rawDescription: String?) {
        val online = isNetworkAvailable()
        val formatted = NetworkErrorFormatter.format(errorCode, rawDescription, online)
        val hostLabel = NetworkErrorFormatter.extractHostLabel(prefs.getString(KEY_SERVER_URL, null))
        val statusPrefix = getString(if (online) R.string.status_online else R.string.status_offline)
        errorStatusBadge.text = getString(R.string.offline_status_badge_format, statusPrefix, hostLabel)
        errorTitleText.text = formatted.title
        errorDetailText.text = formatted.detail
        errorHintText.text = formatted.hint
        errorCodeText.text = formatted.codeLabel
        errorCodeText.isVisible = formatted.codeLabel.isNotBlank()
        setErrorOverlayVisible(true)
    }

    private fun showAppHealthDialog() {
        val report = AppHealthInspector.inspect(this)
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_app_health_title)
            .setMessage(report.formatPlainTextReport())
            .setPositiveButton(R.string.action_close, null)
            .setNeutralButton(R.string.action_fix_permissions) { _, _ ->
                openAppDetailsSettings()
            }
            .show()
    }

    private fun openAppDetailsSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = "package:$packageName".toUri()
                }
            )
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open Android app settings", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openAppHealthAction(action: String) {
        when (action) {
            "notifications" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                    return
                }
                try {
                    startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                        }
                    )
                } catch (_: Exception) {
                    openAppDetailsSettings()
                }
            }
            "exactAlarm" -> requestExactAlarmPermission()
            "battery" -> requestBatteryOptimizationExemption()
            "bluetooth" -> {
                val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                } else {
                    listOf(Manifest.permission.ACCESS_FINE_LOCATION)
                }
                val missing = needed.filter {
                    ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
                }
                if (missing.isNotEmpty()) {
                    permLauncher.launch(missing.toTypedArray())
                } else {
                    try {
                        startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    } catch (_: Exception) {
                        openAppDetailsSettings()
                    }
                }
            }
            "appLinks" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    try {
                        startActivity(
                            Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS).apply {
                                data = "package:$packageName".toUri()
                            }
                        )
                        return
                    } catch (_: Exception) {
                        // Fall through to app details
                    }
                }
                openAppDetailsSettings()
            }
            "permissions" -> requestBleAndNotificationPermissions()
            else -> openAppDetailsSettings()
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun updateWebViewCacheMode(forceOffline: Boolean) {
        val useCache = ServerUrlValidator.shouldUseCacheFallback(
            isOnline = isNetworkAvailable(),
            forceOffline = forceOffline
        )
        webView.settings.cacheMode = if (useCache) {
            WebSettings.LOAD_CACHE_ELSE_NETWORK
        } else {
            WebSettings.LOAD_DEFAULT
        }
    }

    private fun registerNetworkCallback() {
        try {
            val cm = getSystemService(ConnectivityManager::class.java) ?: return
            cm.registerDefaultNetworkCallback(networkCallback)
            networkCallbackRegistered = true
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        mainFrameTimeoutHandler.removeCallbacks(mainFrameTimeoutRunnable)
        if (networkCallbackRegistered) {
            try {
                getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(networkCallback)
            } catch (_: Exception) {
            }
        }
        try {
            unregisterReceiver(cookActionReceiver)
        } catch (_: Exception) {
        }
        if (::cookVoiceController.isInitialized) {
            cookVoiceController.destroy()
        }
        nfcWriteDialog?.dismiss()
        nfcWriteDialog = null
        printWebViewRef?.destroy()
        printWebViewRef = null
        bleBridge.cleanup()
        webView.destroy()
        super.onDestroy()
    }

    private fun loadUrlWithWatchdog(url: String) {
        mainFrameTimeoutHandler.removeCallbacks(mainFrameTimeoutRunnable)
        if (webView.settings.cacheMode == WebSettings.LOAD_DEFAULT && !autoCacheFallbackAttempted) {
            mainFrameTimeoutHandler.postDelayed(mainFrameTimeoutRunnable, MAIN_FRAME_TIMEOUT_MS)
        }
        webView.loadUrl(url)
    }

    private fun loadInitialUrl(serverUrl: String, intent: Intent?) {
        if (!handleAuthCallbackIntent(serverUrl, intent) &&
            !handleDeepLinkIntent(serverUrl, intent) &&
            !handleOpenPathIntent(serverUrl, intent) &&
            !handleShareIntent(serverUrl, intent)
        ) {
            loadUrlWithWatchdog(serverUrl)
        }
    }

    private fun handleDeepLinkIntent(serverUrl: String, intent: Intent?): Boolean {
        if (intent == null) return false
        var uriString: String? = intent.data?.toString()
        if (uriString.isNullOrBlank() && intent.action == NfcAdapter.ACTION_NDEF_DISCOVERED) {
            val msgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
                    ?.filterIsInstance<NdefMessage>()
                    ?.toTypedArray()
            }
            val rec = msgs?.firstOrNull()?.records?.firstOrNull()
            uriString = rec?.toUri()?.toString()
        }
        val resolved = ServerUrlValidator.resolveDeepLink(serverUrl, uriString) ?: return false
        return when (resolved) {
            is ServerUrlValidator.DeepLinkResult.Route -> {
                webView.loadUrl(resolved.url)
                true
            }
            is ServerUrlValidator.DeepLinkResult.StartTimer -> {
                AlertDialog.Builder(this)
                    .setTitle("Start Timer?")
                    .setMessage("Start a timer for \"${resolved.label}\" (${resolved.seconds} seconds)?")
                    .setPositiveButton("Start") { _, _ ->
                        val timerId = "deeplink_${System.currentTimeMillis()}"
                        TimerAlarmScheduler.schedule(this, timerId, resolved.label, resolved.seconds)
                        val needsLoad = webView.url.isNullOrBlank()
                        if (needsLoad) {
                            webView.loadUrl(serverUrl)
                        }
                        val delayMs = if (needsLoad) 1500L else 0L
                        val safeLabel = org.json.JSONObject.quote(resolved.label)
                        webView.postDelayed({
                            webView.evaluateJavascript(
                                "window.dispatchEvent(new CustomEvent('rr-deep-link-timer',{detail:{seconds:${resolved.seconds},label:$safeLabel}}));",
                                null
                            )
                        }, delayMs)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
                true
            }
        }
    }

    private fun handleOpenPathIntent(serverUrl: String, intent: Intent?): Boolean {
        val openPath = intent?.getStringExtra(CookTrackingService.EXTRA_OPEN_PATH) ?: return false
        val url = ServerUrlValidator.buildRouteUrl(serverUrl, openPath) ?: return false
        webView.loadUrl(url)
        return true
    }

    private fun purgeStaleRootSessionCookie(serverUrl: String, onDone: (() -> Unit)? = null) {
        val cm = CookieManager.getInstance()
        val origin = try {
            val u = serverUrl.toUri()
            if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) "${u.scheme}://${u.host}" else serverUrl
        } catch (_: Exception) {
            serverUrl
        }
        // Expire any stale admin_session stored at Path=/ or Path=/recipes before setting fresh session
        cm.setCookie(origin, "admin_session=; Path=/; Max-Age=0") {
            cm.setCookie(serverUrl, "admin_session=; Path=/; Max-Age=0") {
                cm.flush()
                onDone?.invoke()
            }
        }
    }

    internal fun issuePendingAuthState(): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val state = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        pendingAuthState = state
        pendingAuthStateCreatedAtMs = System.currentTimeMillis()
        return state
    }

    internal fun handleAuthCallbackIntent(serverUrl: String, intent: Intent?): Boolean {
        return handleAuthCallbackUri(serverUrl, intent?.data)
    }

    internal fun handleAuthCallbackUri(serverUrl: String, data: Uri?): Boolean {
        if (data == null || data.scheme != "rustrecipes" || data.host != "auth") return false
        val path = data.path
        if (!path.isNullOrEmpty() && path != "/callback") return false
        val code = data.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            Log.w("RustRecipesAuth", "Rejected auth callback missing authorization code")
            return false
        }
        val expectedState = pendingAuthState
        val createdAt = pendingAuthStateCreatedAtMs
        pendingAuthState = null
        pendingAuthStateCreatedAtMs = 0L

        if (expectedState.isNullOrBlank() ||
            System.currentTimeMillis() - createdAt > AUTH_STATE_TTL_MS
        ) {
            Log.w("RustRecipesAuth", "Rejected unsolicited or expired auth callback")
            return false
        }
        val providedState = data.getQueryParameter("state")
        if (providedState.isNullOrBlank() ||
            !MessageDigest.isEqual(
                providedState.toByteArray(Charsets.UTF_8),
                expectedState.toByteArray(Charsets.UTF_8)
            )
        ) {
            Log.w("RustRecipesAuth", "Rejected auth callback with invalid state")
            return false
        }
        Log.i("RustRecipesAuth", "callback received verified one-time code, purging stale cookies & exchanging via HTTP")
        val exchangeUrl = ServerUrlValidator.buildRouteUrl(serverUrl, "/login/mobile-exchange?code=${Uri.encode(code)}")
            ?: return false
        flushCookiesOnNextPageFinish = true
        purgeStaleRootSessionCookie(serverUrl) {
            runOnUiThread { webView.loadUrl(exchangeUrl) }
        }
        return true
    }

    private fun deliverPendingSharedFile() {
        val payload = pendingSharedFilePayload ?: return
        val serverUrl = prefs.getString(KEY_SERVER_URL, null)
        if (serverUrl.isNullOrBlank() || !ServerUrlValidator.isSameOriginAndBasePath(serverUrl, webView.url)) {
            Log.w("RustRecipesShare", "Blocked shared file delivery to untrusted origin")
            return
        }
        pendingSharedFilePayload = null
        webView.evaluateJavascript(
            "window.__rrPendingSharedFile = $payload; window.__rrNativeBleEvent && window.__rrNativeBleEvent($payload);",
            null
        )
    }

    private fun shareViaAndroidSheet(title: String, text: String, url: String) {
        val body = SharePayloadFormatter.buildShareBody(text, url)
        if (body.isEmpty()) return
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title.trim())
            putExtra(Intent.EXTRA_TEXT, body)
        }
        try {
            startActivity(Intent.createChooser(sendIntent, SharePayloadFormatter.buildChooserTitle(title)))
        } catch (_: Exception) {
            Toast.makeText(this, "No app available to share", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleShareIntent(serverUrl: String, intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_SEND) return false
        val kind = ServerUrlValidator.classifyShareMime(intent.type)
        if (kind == ServerUrlValidator.ShareKind.URL) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return false
            val target = ServerUrlValidator.resolveSharedTextTarget(serverUrl, sharedText) ?: return false
            webView.loadUrl(target)
            return true
        }
        val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (streamUri != null && (kind == ServerUrlValidator.ShareKind.CSV || kind == ServerUrlValidator.ShareKind.IMAGE)) {
            if (!isAllowedSharedStreamUri(streamUri)) {
                Log.w("RustRecipesShare", "Rejected disallowed share stream URI scheme/authority")
                return false
            }
            val maxBytes = if (kind == ServerUrlValidator.ShareKind.CSV) MAX_SHARE_CSV_BYTES else MAX_SHARE_IMAGE_BYTES
            val rawBytes = try {
                contentResolver.openInputStream(streamUri)?.use { readBoundedBytes(it, maxBytes) }
            } catch (_: Exception) {
                null
            }
            if (rawBytes != null) {
                val rawMime = intent.type ?: if (kind == ServerUrlValidator.ShareKind.CSV) "text/csv" else "image/jpeg"
                val (finalBytes, finalMime) = if (kind == ServerUrlValidator.ShareKind.IMAGE) {
                    SharedImageScaler.prepareForBridge(rawBytes, rawMime)
                } else {
                    rawBytes to rawMime
                }
                val b64 = Base64.encodeToString(finalBytes, Base64.NO_WRAP)
                val dest = if (kind == ServerUrlValidator.ShareKind.CSV) "/combustion" else "/"
                val url = ServerUrlValidator.buildRouteUrl(serverUrl, dest) ?: serverUrl
                val payload = org.json.JSONObject().apply {
                    put("type", "sharedFile")
                    put("kind", kind.name.lowercase())
                    put("mimeType", finalMime)
                    put("dataBase64", b64)
                }
                pendingSharedFilePayload = payload
                if (pageLoadedOnce && kind == ServerUrlValidator.ShareKind.IMAGE && !webView.url.isNullOrBlank()) {
                    deliverPendingSharedFile()
                } else {
                    webView.loadUrl(url)
                    webView.postDelayed({ deliverPendingSharedFile() }, 1500L)
                }
                return true
            }
        }
        return false
    }

    private fun requestExactAlarmPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (TimerAlarmScheduler.canScheduleExactAlarms(this)) {
            Toast.makeText(this, "Exact timer alarms are already allowed", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = "package:$packageName".toUri()
                }
            )
        } catch (_: Exception) {
            Toast.makeText(this, "Open Alarms & Reminders settings to enable exact timers", Toast.LENGTH_LONG).show()
        }
    }

    private fun startVoiceCommands(): Boolean {
        if (!cookVoiceController.isAvailable()) {
            bleBridge.emitVoiceState(false, "Speech recognition is unavailable on this device.")
            return false
        }
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return true
        }
        return cookVoiceController.startListening()
    }

    private fun canWriteNfc(): Boolean {
        return try {
            NfcAdapter.getDefaultAdapter(this)?.isEnabled == true
        } catch (_: Exception) {
            false
        }
    }

    private fun beginNfcWrite(uri: String, label: String) {
        val adapter = NfcAdapter.getDefaultAdapter(this)
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, "Enable NFC on this device first", Toast.LENGTH_SHORT).show()
            return
        }
        val cleanUri = uri.trim()
        val serverUrl = prefs.getString(KEY_SERVER_URL, null)
        if (!ServerUrlValidator.isValidNfcWriteUri(serverUrl, cleanUri)) {
            Toast.makeText(this, "Invalid or disallowed NFC URI", Toast.LENGTH_SHORT).show()
            return
        }
        pendingNfcWriteUri = cleanUri
        enableNfcForegroundDispatch(adapter)
        nfcWriteDialog?.dismiss()
        val displayLabel = label.trim().ifBlank { "recipe" }
        nfcWriteDialog = AlertDialog.Builder(this)
            .setTitle("Write NFC Tag")
            .setMessage("Hold your phone against a writable NFC tag to link \"$displayLabel\".\n\nURI: $cleanUri")
            .setNegativeButton("Cancel") { _, _ ->
                cancelNfcWrite()
            }
            .setOnCancelListener {
                cancelNfcWrite()
            }
            .create()
        nfcWriteDialog?.show()
    }

    private fun cancelNfcWrite() {
        pendingNfcWriteUri = null
        disableNfcForegroundDispatch()
        nfcWriteDialog?.dismiss()
        nfcWriteDialog = null
    }

    private fun enableNfcForegroundDispatch(adapter: NfcAdapter) {
        try {
            val intent = Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getActivity(this, 0, intent, flags)
            adapter.enableForegroundDispatch(this, pendingIntent, null, null)
        } catch (e: Exception) {
            Log.w("RustRecipesNfc", "enableForegroundDispatch failed", e)
        }
    }

    private fun disableNfcForegroundDispatch() {
        try {
            NfcAdapter.getDefaultAdapter(this)?.disableForegroundDispatch(this)
        } catch (_: Exception) {
        }
    }

    private fun handlePendingNfcWrite(intent: Intent): Boolean {
        val uriToWrite = pendingNfcWriteUri ?: return false
        val tag: Tag? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
        }
        if (tag == null) return false

        val message = NdefMessage(arrayOf(NdefRecord.createUri(uriToWrite)))
        val success = try {
            val ndef = Ndef.get(tag)
            if (ndef != null) {
                ndef.connect()
                try {
                    if (!ndef.isWritable) {
                        false
                    } else {
                        ndef.writeNdefMessage(message)
                        true
                    }
                } finally {
                    ndef.close()
                }
            } else {
                val formatable = NdefFormatable.get(tag)
                if (formatable != null) {
                    formatable.connect()
                    try {
                        formatable.format(message)
                        true
                    } finally {
                        formatable.close()
                    }
                } else {
                    false
                }
            }
        } catch (e: Exception) {
            Log.w("RustRecipesNfc", "NFC write failed", e)
            false
        }

        cancelNfcWrite()
        Toast.makeText(
            this,
            if (success) "NFC tag written!" else "Could not write NFC tag",
            Toast.LENGTH_SHORT
        ).show()
        return true
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption() {
        val pm = getSystemService(PowerManager::class.java) ?: return
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Already exempt from battery optimization", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = "package:$packageName".toUri()
                }
            )
        } catch (_: Exception) {
            Toast.makeText(this, "Open battery settings to allow unrestricted background use", Toast.LENGTH_LONG).show()
        }
    }

    private fun showServerUrlDialog(canCancel: Boolean) {
        val input = EditText(this).apply {
            hint = "https://recipes.example.com"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(prefs.getString(KEY_SERVER_URL, ""))
        }
        val container = FrameLayout(this).apply {
            setPadding(56, 24, 56, 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("RustRecipes Server URL")
            .setMessage("Enter the HTTPS URL of your RustRecipes instance:")
            .setView(container)
            .setCancelable(canCancel)
            .setPositiveButton("Connect") { _, _ ->
                val normalized = ServerUrlValidator.normalizeHttpsUrl(input.text.toString())
                if (normalized != null) {
                    prefs.edit { putString(KEY_SERVER_URL, normalized) }
                    val syncHours = prefs.getLong(
                        BackgroundSyncWorker.KEY_BG_SYNC_INTERVAL_HOURS,
                        BackgroundSyncWorker.DEFAULT_INTERVAL_HOURS
                    )
                    BackgroundSyncScheduler.schedule(this, syncHours)
                    webView.loadUrl(normalized)
                } else {
                    Toast.makeText(this, "Please enter a valid https:// URL", Toast.LENGTH_LONG).show()
                    showServerUrlDialog(canCancel)
                }
            }
            .apply {
                if (canCancel) setNegativeButton("Cancel", null)
            }
            .create()
        dialog.show()
    }

    private fun requestBleAndNotificationPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            needed += Manifest.permission.BLUETOOTH_SCAN
            needed += Manifest.permission.BLUETOOTH_CONNECT
        } else {
            needed += Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permLauncher.launch(missing.toTypedArray())
        }
    }

    private fun applySystemBarTheme(bgHex: String, isLight: Boolean) {
        val color = SystemBarTheme.parseHexColor(bgHex) ?: return
        rootContainer.setBackgroundColor(color)
        webView.setBackgroundColor(color)
        val lightBars = SystemBarTheme.isLightColor(color) || isLight
        if (::swipeRefresh.isInitialized) {
            swipeRefresh.setProgressBackgroundColorSchemeColor(
                if (lightBars) "#FFFFFF".toColorInt() else "#161920".toColorInt()
            )
        }
        WindowInsetsControllerCompat(window, rootContainer).apply {
            isAppearanceLightStatusBars = lightBars
            isAppearanceLightNavigationBars = lightBars
        }
    }

    private fun printWebView(jobName: String) {
        try {
            val printManager = getSystemService(PrintManager::class.java) ?: return
            val adapter = webView.createPrintDocumentAdapter(jobName)
            printManager.print(jobName, adapter, PrintAttributes.Builder().build())
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open print dialog", Toast.LENGTH_SHORT).show()
        }
    }

    private var printWebViewRef: WebView? = null

    private fun printHtmlDocument(html: String, jobName: String) {
        try {
            printWebViewRef?.destroy()
            val tempWebView = WebView(this).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
            }
            printWebViewRef = tempWebView
            tempWebView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    val printManager = getSystemService(PrintManager::class.java) ?: return
                    val adapter = tempWebView.createPrintDocumentAdapter(jobName)
                    printManager.print(jobName, adapter, PrintAttributes.Builder().build())
                }
            }
            tempWebView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open print dialog", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isAllowedSharedStreamUri(uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        val authority = uri.authority?.lowercase().orEmpty()
        val pkg = packageName.lowercase()
        if (authority.isEmpty() || authority == "$pkg.fileprovider" || authority.startsWith(pkg)) {
            return false
        }
        return true
    }

    private fun cleanupStaleCameraCaptures() {
        try {
            val cameraDir = File(cacheDir, "camera")
            if (!cameraDir.exists()) return
            cameraDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith("capture_") && file.name.endsWith(".jpg")) {
                    file.delete()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun applyScreenSecure(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun updateScreenSecureForUrl(url: String?) {
        val manual = manualScreenSecureOverride
        if (manual != null) {
            applyScreenSecure(manual)
            return
        }
        applyScreenSecure(ServerUrlValidator.isSensitiveRoute(url))
    }

    private fun canUseBiometric(): Boolean {
        val bm = BiometricManager.from(this)
        return bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    private fun hasSavedBiometricLogin(): Boolean {
        return prefs.getBoolean(KEY_BIOMETRIC_LOCK, false) &&
            (biometricVault.hasEncryptedToken(prefs) || !prefs.getString(KEY_BIOMETRIC_TOKEN, null).isNullOrBlank()) &&
            canUseBiometric()
    }

    private fun setBiometricToken(token: String, tokenId: String): Boolean {
        if (!canUseBiometric() || token.isBlank()) return false
        return biometricVault.storeToken(prefs, token, tokenId)
    }

    private fun setBiometricLoginEnabled(enabled: Boolean): Boolean {
        if (!enabled) {
            biometricVault.clear(prefs)
            return true
        }
        return canUseBiometric()
    }

    private fun promptBiometricLogin() {
        try {
            biometricVault.migrateLegacyPlaintextIfNeeded(prefs)
        } catch (_: Exception) {
        }
        if (!canUseBiometric()) {
            bleBridge.emitBiometricLoginResult(false, "Strong biometrics are unavailable on this device.")
            return
        }
        val cipherResult = biometricVault.createDecryptCipher(prefs)
        val cipher = when (cipherResult) {
            is BiometricTokenVault.DecryptCipherResult.Ready -> cipherResult.cipher
            BiometricTokenVault.DecryptCipherResult.KeyInvalidated -> {
                bleBridge.emitBiometricLoginResult(
                    false,
                    "Biometrics changed on this device. Re-enable Biometric Sign-In in Security settings."
                )
                return
            }
            BiometricTokenVault.DecryptCipherResult.Missing -> {
                bleBridge.emitBiometricLoginResult(
                    false,
                    "No saved biometric token. Enable Biometric Sign-In in Security settings first."
                )
                return
            }
            is BiometricTokenVault.DecryptCipherResult.Error -> {
                bleBridge.emitBiometricLoginResult(false, cipherResult.message)
                return
            }
        }
        if (biometricPromptInFlight) return
        biometricPromptInFlight = true
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    biometricPromptInFlight = false
                    val unlockedCipher = result.cryptoObject?.cipher
                    val decrypted = unlockedCipher?.let { biometricVault.decryptToken(prefs, it) }
                    if (!decrypted.isNullOrBlank()) {
                        bleBridge.emitBiometricLoginResult(true, token = decrypted)
                    } else {
                        bleBridge.emitBiometricLoginResult(
                            false,
                            "Unable to decrypt saved biometric token. Re-enable Biometric Sign-In in Security settings."
                        )
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    biometricPromptInFlight = false
                    bleBridge.emitBiometricLoginResult(false, errString.toString())
                }

                override fun onAuthenticationFailed() {
                    // Prompt stays open so the user can retry
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Sign in to RustRecipes")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    companion object {
        private const val MAIN_FRAME_TIMEOUT_MS = 4_000L
        private const val AUTH_STATE_TTL_MS = 10L * 60L * 1000L
        private const val CAMERA_CLEANUP_DELAY_MS = 30_000L
        internal const val MAX_SHARE_CSV_BYTES = 5 * 1024 * 1024
        internal const val MAX_SHARE_IMAGE_BYTES = 15 * 1024 * 1024
        internal const val PREFS_NAME = "rustrecipes_prefs"
        internal const val KEY_SERVER_URL = "server_url"
        internal const val KEY_BIOMETRIC_LOCK = "biometric_lock_enabled"
        private const val KEY_BIOMETRIC_TOKEN = "biometric_api_token"
        private const val KEY_LAST_VERSION_CODE = "last_version_code"
        private const val KEY_PENDING_AUTH_STATE = "pending_auth_state"
        private const val KEY_PENDING_AUTH_STATE_CREATED_AT = "pending_auth_state_created_at_ms"

        internal fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray? {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                total += read
                if (total > maxBytes) return null
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }
    }
}
