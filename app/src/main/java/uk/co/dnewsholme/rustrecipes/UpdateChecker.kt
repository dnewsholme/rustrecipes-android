package uk.co.dnewsholme.rustrecipes

import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Lightweight self-updater checking GitHub/Forgejo `/releases/latest` for a newer APK asset
 * and launching Android's package installer via FileProvider.
 */
object UpdateChecker {

    private const val APK_FILE_NAME = "rustrecipes-update.apk"

    fun check(context: Context, silentIfUpToDate: Boolean) {
        val apiUrl = BuildConfig.UPDATE_RELEASE_API_URL
        if (apiUrl.isBlank()) return

        thread {
            try {
                val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/json")
                }
                if (conn.responseCode !in 200..299) return@thread
                val body = conn.inputStream.bufferedReader().readText()
                val release = UpdateVersionComparator.parseLatestRelease(body) ?: return@thread
                val isNewer = UpdateVersionComparator.isRemoteNewer(release.version, BuildConfig.VERSION_NAME)
                Handler(Looper.getMainLooper()).post {
                    if (isNewer) {
                        AlertDialog.Builder(context)
                            .setTitle("Update available (v${release.version})")
                            .setMessage("A newer RustRecipes Android APK is available. Download and install now?")
                            .setPositiveButton("Update") { _, _ -> downloadAndInstall(context, release.apkUrl) }
                            .setNegativeButton("Later", null)
                            .show()
                    } else if (!silentIfUpToDate) {
                        Toast.makeText(context, "Up to date (v${BuildConfig.VERSION_NAME})", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {
                if (!silentIfUpToDate) {
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(context, "Update check failed", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun downloadAndInstall(context: Context, url: String) {
        val outDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return
        val destFile = File(outDir, APK_FILE_NAME)
        if (destFile.exists()) destFile.delete()

        val dm = context.getSystemService(DownloadManager::class.java)
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle("RustRecipes Update")
            .setDescription("Downloading update APK…")
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, APK_FILE_NAME)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
        val downloadId = dm.enqueue(req)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != downloadId) return
                try {
                    ctx.unregisterReceiver(this)
                } catch (_: Exception) {
                }
                val apkUri = FileProvider.getUriForFile(
                    ctx,
                    "${ctx.packageName}.fileprovider",
                    destFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
                }
                ctx.startActivity(installIntent)
            }
        }
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
    }
}
