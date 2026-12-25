package uk.co.dnewsholme.rustrecipes

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.net.toUri
import android.os.Build
import android.os.PowerManager
import androidx.biometric.BiometricManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

enum class AppLinkState {
    VERIFIED,
    SELECTED,
    NONE,
    UNREGISTERED
}

data class AppHealthCheck(
    val id: String,
    val label: String,
    val status: String, // "ok", "warn", "off", "unsupported"
    val detail: String,
    val action: String? = null,
    val actionLabel: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("label", label)
        put("status", status)
        put("detail", detail)
        if (!action.isNullOrBlank()) put("action", action)
        if (!actionLabel.isNullOrBlank()) put("actionLabel", actionLabel)
    }
}

data class AppHealthReport(
    val appVersion: String,
    val versionCode: Int,
    val androidSdk: Int,
    val serverHost: String,
    val online: Boolean,
    val lastSyncAt: Long,
    val checks: List<AppHealthCheck>
) {
    val issueCount: Int get() = checks.count { it.status == "warn" }
    val summaryStatus: String get() = if (issueCount == 0) "ok" else "warn"

    fun toJsonString(): String {
        val arr = JSONArray()
        checks.forEach { arr.put(it.toJson()) }
        return JSONObject().apply {
            put("appVersion", appVersion)
            put("versionCode", versionCode)
            put("androidSdk", androidSdk)
            put("serverHost", serverHost)
            put("online", online)
            put("lastSyncAt", lastSyncAt)
            put("summaryStatus", summaryStatus)
            put("issueCount", issueCount)
            put("checks", arr)
        }.toString()
    }

    fun formatPlainTextReport(): String {
        val sb = StringBuilder()
        sb.appendLine("App: v$appVersion ($versionCode) • Android API $androidSdk")
        sb.appendLine("Server: $serverHost")
        sb.appendLine("Network: ${if (online) "Online" else "Offline"}")
        sb.appendLine()
        checks.forEach { check ->
            val icon = when (check.status) {
                "ok" -> "✓"
                "warn" -> "!"
                else -> "•"
            }
            sb.appendLine("$icon ${check.label}: ${check.detail}")
        }
        return sb.toString().trimEnd()
    }
}

object AppHealthInspector {

    fun inspect(context: Context): AppHealthReport {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val serverUrl = prefs.getString(MainActivity.KEY_SERVER_URL, null)
        val serverHost = NetworkErrorFormatter.extractHostLabel(serverUrl)
        val lastSyncAt = prefs.getLong(BackgroundSyncWorker.KEY_LAST_BG_SYNC_AT, 0L)
        val online = isOnline(context)

        val checks = listOf(
            checkNotifications(context),
            checkExactAlarms(context),
            checkBatteryOptimization(context),
            checkBluetooth(context),
            checkAppLinks(context, serverUrl),
            checkBiometric(context, prefs.getBoolean(MainActivity.KEY_BIOMETRIC_LOCK, false))
        )

        return AppHealthReport(
            appVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            androidSdk = Build.VERSION.SDK_INT,
            serverHost = serverHost,
            online = online,
            lastSyncAt = lastSyncAt,
            checks = checks
        )
    }

    internal fun evaluateNotifications(
        notificationsEnabled: Boolean,
        postPermissionGranted: Boolean
    ): AppHealthCheck {
        return when {
            !postPermissionGranted -> AppHealthCheck(
                id = "notifications",
                label = "Notifications",
                status = "warn",
                detail = "Notification permission denied — cooking timers and probe alerts won't appear.",
                action = "notifications",
                actionLabel = "Enable"
            )
            !notificationsEnabled -> AppHealthCheck(
                id = "notifications",
                label = "Notifications",
                status = "warn",
                detail = "Notifications are blocked in Android system settings.",
                action = "notifications",
                actionLabel = "Open Settings"
            )
            else -> AppHealthCheck(
                id = "notifications",
                label = "Notifications",
                status = "ok",
                detail = "Allowed for timers and live probe tracking.",
                action = "notifications",
                actionLabel = "Settings"
            )
        }
    }

    internal fun evaluateExactAlarms(allowed: Boolean): AppHealthCheck {
        return if (allowed) {
            AppHealthCheck(
                id = "exactAlarm",
                label = "Exact Timer Alarms",
                status = "ok",
                detail = "Timers fire on time even in battery-saving Doze mode."
            )
        } else {
            AppHealthCheck(
                id = "exactAlarm",
                label = "Exact Timer Alarms",
                status = "warn",
                detail = "Permission needed so cooking timers aren't delayed while screen is off.",
                action = "exactAlarm",
                actionLabel = "Allow"
            )
        }
    }

    internal fun evaluateBattery(ignoringOptimizations: Boolean): AppHealthCheck {
        return if (ignoringOptimizations) {
            AppHealthCheck(
                id = "battery",
                label = "Battery Optimization",
                status = "ok",
                detail = "Unrestricted — long probe cooks & background sync stay reliable."
            )
        } else {
            AppHealthCheck(
                id = "battery",
                label = "Battery Optimization",
                status = "warn",
                detail = "Optimized — Android may throttle long probe sessions or background sync.",
                action = "battery",
                actionLabel = "Allow Unrestricted"
            )
        }
    }

    internal fun evaluateBluetooth(
        hasAdapter: Boolean,
        adapterEnabled: Boolean,
        permissionsGranted: Boolean
    ): AppHealthCheck {
        return when {
            !hasAdapter -> AppHealthCheck(
                id = "bluetooth",
                label = "Bluetooth (Probe)",
                status = "unsupported",
                detail = "Bluetooth LE hardware is not available on this device."
            )
            !permissionsGranted -> AppHealthCheck(
                id = "bluetooth",
                label = "Bluetooth (Probe)",
                status = "warn",
                detail = "Nearby devices permission needed for Combustion probe scanning.",
                action = "bluetooth",
                actionLabel = "Grant"
            )
            !adapterEnabled -> AppHealthCheck(
                id = "bluetooth",
                label = "Bluetooth (Probe)",
                status = "off",
                detail = "Permissions granted, but Bluetooth is currently turned off.",
                action = "bluetooth",
                actionLabel = "Open Bluetooth"
            )
            else -> AppHealthCheck(
                id = "bluetooth",
                label = "Bluetooth (Probe)",
                status = "ok",
                detail = "Ready for Combustion Predictive Thermometer."
            )
        }
    }

    internal fun evaluateAppLinks(
        host: String?,
        sdkInt: Int,
        domainState: AppLinkState?
    ): AppHealthCheck {
        if (host.isNullOrBlank()) {
            return AppHealthCheck(
                id = "appLinks",
                label = "Open Links in App",
                status = "off",
                detail = "No server host configured yet."
            )
        }
        if (sdkInt < Build.VERSION_CODES.S) {
            return AppHealthCheck(
                id = "appLinks",
                label = "Open Links in App",
                status = "ok",
                detail = "Recipe links for $host can open directly in RustRecipes.",
                action = "appLinks",
                actionLabel = "Check"
            )
        }
        return when (domainState) {
            AppLinkState.VERIFIED -> AppHealthCheck(
                id = "appLinks",
                label = "Open Links in App",
                status = "ok",
                detail = "Verified for $host — recipe links open directly in the app."
            )
            AppLinkState.SELECTED -> AppHealthCheck(
                id = "appLinks",
                label = "Open Links in App",
                status = "ok",
                detail = "Enabled for $host in Open by default."
            )
            AppLinkState.NONE -> AppHealthCheck(
                id = "appLinks",
                label = "Open Links in App",
                status = "warn",
                detail = "Not yet verified for $host — enable in Open by default settings.",
                action = "appLinks",
                actionLabel = "Open Settings"
            )
            AppLinkState.UNREGISTERED, null -> AppHealthCheck(
                id = "appLinks",
                label = "Open Links in App",
                status = "off",
                detail = "Links for $host are not registered in this APK build.",
                action = "appLinks",
                actionLabel = "Open Settings"
            )
        }
    }

    internal fun evaluateBiometric(hardwareAvailable: Boolean, enabled: Boolean): AppHealthCheck {
        return when {
            !hardwareAvailable -> AppHealthCheck(
                id = "biometric",
                label = "Biometric Sign-In",
                status = "unsupported",
                detail = "Strong biometrics are not enrolled on this device."
            )
            enabled -> AppHealthCheck(
                id = "biometric",
                label = "Biometric Sign-In",
                status = "ok",
                detail = "Enabled (hardware-backed KeyStore)."
            )
            else -> AppHealthCheck(
                id = "biometric",
                label = "Biometric Sign-In",
                status = "off",
                detail = "Available — enable in Security settings for fast sign-in."
            )
        }
    }

    private fun isOnline(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun checkNotifications(context: Context): AppHealthCheck {
        val postPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val enabled = try {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        } catch (_: Exception) {
            true
        }
        return evaluateNotifications(enabled, postPerm)
    }

    private fun checkExactAlarms(context: Context): AppHealthCheck {
        val allowed = try {
            TimerAlarmScheduler.canScheduleExactAlarms(context)
        } catch (_: Exception) {
            true
        }
        return evaluateExactAlarms(allowed)
    }

    private fun checkBatteryOptimization(context: Context): AppHealthCheck {
        val ignoring = try {
            context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) == true
        } catch (_: Exception) {
            false
        }
        return evaluateBattery(ignoring)
    }

    private fun checkBluetooth(context: Context): AppHealthCheck {
        val adapter = try {
            context.getSystemService(BluetoothManager::class.java)?.adapter
        } catch (_: Exception) {
            null
        }
        val permsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
        val enabled = try {
            adapter?.isEnabled == true
        } catch (_: Exception) {
            false
        }
        return evaluateBluetooth(adapter != null, enabled, permsGranted)
    }

    private fun checkAppLinks(context: Context, serverUrl: String?): AppHealthCheck {
        val host = try {
            serverUrl?.let { it.toUri().host }
        } catch (_: Exception) {
            null
        }
        val domainState: AppLinkState? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !host.isNullOrBlank()) {
            try {
                val dvm = context.getSystemService(DomainVerificationManager::class.java)
                val userState = dvm?.getDomainVerificationUserState(context.packageName)
                when (userState?.hostToStateMap?.get(host)) {
                    DomainVerificationUserState.DOMAIN_STATE_VERIFIED -> AppLinkState.VERIFIED
                    DomainVerificationUserState.DOMAIN_STATE_SELECTED -> AppLinkState.SELECTED
                    DomainVerificationUserState.DOMAIN_STATE_NONE -> AppLinkState.NONE
                    else -> AppLinkState.UNREGISTERED
                }
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        return evaluateAppLinks(host, Build.VERSION.SDK_INT, domainState)
    }

    private fun checkBiometric(context: Context, enabled: Boolean): AppHealthCheck {
        val hardwareAvailable = try {
            BiometricManager.from(context)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Exception) {
            false
        }
        return evaluateBiometric(hardwareAvailable, enabled)
    }
}
