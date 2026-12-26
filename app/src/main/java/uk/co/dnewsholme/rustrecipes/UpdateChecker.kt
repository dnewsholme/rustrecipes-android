package uk.co.dnewsholme.rustrecipes

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

/**
 * Lightweight self-updater checking GitHub/Forgejo `/releases/latest` for a newer APK asset,
 * verifying allowlisted HTTPS downloads, optional `.sha256` checksum, package metadata, and
 * signing certificate match before launching Android's package installer via FileProvider.
 */
object UpdateChecker {

    private const val UPDATES_SUBDIR = "updates"
    private const val APK_FILE_NAME = "rustrecipes-update.apk"
    private const val MAX_REDIRECT_HOPS = 5
    private const val MAX_APK_BYTES = 100L * 1024L * 1024L
    private const val MAX_METADATA_BYTES = 1024L * 1024L

    fun check(context: Context, silentIfUpToDate: Boolean) {
        val apiUrl = BuildConfig.UPDATE_RELEASE_API_URL
        if (apiUrl.isBlank() || !UpdateVersionComparator.isAllowlistedHttpsUrl(apiUrl, apiUrl)) return

        thread {
            try {
                val body = openValidatedConnection(apiUrl, apiUrl, "application/json")?.use { conn ->
                    readBoundedText(conn, MAX_METADATA_BYTES)
                } ?: return@thread
                val release = UpdateVersionComparator.parseLatestRelease(body, apiUrl) ?: return@thread
                val isNewer = UpdateVersionComparator.isRemoteNewer(release.version, BuildConfig.VERSION_NAME)
                Handler(Looper.getMainLooper()).post {
                    if (isNewer) {
                        AlertDialog.Builder(context)
                            .setTitle("Update available (v${release.version})")
                            .setMessage("A newer RustRecipes Android APK is available. Download and install now?")
                            .setPositiveButton("Update") { _, _ -> downloadAndInstall(context, release) }
                            .setNegativeButton("Later", null)
                            .show()
                    } else if (!silentIfUpToDate) {
                        Toast.makeText(context, "Up to date (v${BuildConfig.VERSION_NAME})", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {
                if (!silentIfUpToDate) {
                    postToast(context, "Update check failed")
                }
            }
        }
    }

    private fun downloadAndInstall(context: Context, release: UpdateVersionComparator.ReleaseAsset) {
        val appContext = context.applicationContext
        val apiUrl = BuildConfig.UPDATE_RELEASE_API_URL
        val updatesDir = File(appContext.cacheDir, UPDATES_SUBDIR).apply { mkdirs() }
        val destFile = File(updatesDir, APK_FILE_NAME)

        thread {
            try {
                if (destFile.exists()) destFile.delete()

                val expectedSha256 = release.sha256Url?.let { shaUrl ->
                    val text = openValidatedConnection(shaUrl, apiUrl, "text/plain")?.use { conn ->
                        readBoundedText(conn, MAX_METADATA_BYTES)
                    } ?: throw SecurityException("Failed to download checksum file")
                    UpdateVersionComparator.extractExpectedSha256(text)
                        ?: throw SecurityException("Invalid SHA-256 checksum asset format")
                }

                val conn = openValidatedConnection(release.apkUrl, apiUrl, "application/vnd.android.package-archive")
                    ?: throw SecurityException("Update download URL rejected or unreachable")
                val actualSha256 = conn.use { activeConn ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    var totalBytes = 0L
                    val buffer = ByteArray(16 * 1024)
                    activeConn.inputStream.use { input ->
                        FileOutputStream(destFile).use { output ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                totalBytes += read
                                if (totalBytes > MAX_APK_BYTES) {
                                    throw SecurityException("Update APK exceeds maximum allowed size")
                                }
                                digest.update(buffer, 0, read)
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    digest.digest().joinToString("") { "%02x".format(it) }
                }

                if (expectedSha256 != null && !actualSha256.equals(expectedSha256, ignoreCase = true)) {
                    throw SecurityException("Update APK SHA-256 checksum mismatch")
                }

                if (!verifyDownloadedApk(appContext, destFile)) {
                    throw SecurityException("Update APK failed package/signature verification")
                }

                Handler(Looper.getMainLooper()).post {
                    try {
                        val apkUri = FileProvider.getUriForFile(
                            appContext,
                            "${appContext.packageName}.fileprovider",
                            destFile
                        )
                        val installIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(apkUri, "application/vnd.android.package-archive")
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
                        }
                        appContext.startActivity(installIntent)
                    } catch (_: Exception) {
                        destFile.delete()
                        postToast(context, "Unable to launch update installer")
                    }
                }
            } catch (e: Exception) {
                destFile.delete()
                postToast(context, e.message?.takeIf { it.isNotBlank() } ?: "Update download failed")
            }
        }
    }

    private fun verifyDownloadedApk(context: Context, apkFile: File): Boolean {
        val pm = context.packageManager
        val archiveInfo = getArchivePackageInfo(pm, apkFile) ?: return false
        if (archiveInfo.packageName != context.packageName) return false

        val archiveVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archiveInfo.versionCode.toLong()
        }
        if (archiveVersionCode <= BuildConfig.VERSION_CODE.toLong()) return false

        val installedInfo = getInstalledPackageInfo(pm, context.packageName) ?: return false
        val installedSigners = extractSignerDigests(installedInfo)
        val archiveSigners = extractSignerDigests(archiveInfo)
        if (installedSigners.isEmpty() || archiveSigners.isEmpty()) return false
        return installedSigners == archiveSigners
    }

    private fun getArchivePackageInfo(pm: PackageManager, apkFile: File): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
        }
    }

    private fun getInstalledPackageInfo(pm: PackageManager, pkg: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                pkg,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
        }
    }

    private fun extractSignerDigests(info: PackageInfo): Set<String> {
        val digests = HashSet<String>()
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return emptySet()

        val md = MessageDigest.getInstance("SHA-256")
        for (sig in signatures) {
            val hash = md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
            digests.add(hash)
            md.reset()
        }
        return digests
    }

    private class CloseableConnection(val conn: HttpsURLConnection) : AutoCloseable {
        val inputStream get() = conn.inputStream
        override fun close() {
            conn.disconnect()
        }
    }

    private fun openValidatedConnection(
        startUrl: String,
        releaseApiUrl: String,
        accept: String
    ): CloseableConnection? {
        var currentUrl = startUrl
        for (hop in 0..MAX_REDIRECT_HOPS) {
            if (!UpdateVersionComparator.isAllowlistedHttpsUrl(currentUrl, releaseApiUrl)) {
                throw SecurityException("Update URL host is not allowlisted")
            }
            val conn = (URL(currentUrl).openConnection() as? HttpsURLConnection)
                ?: throw SecurityException("Update URL must use HTTPS")
            conn.apply {
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 30_000
                setRequestProperty("Accept", accept)
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank() || hop == MAX_REDIRECT_HOPS) return null
                currentUrl = URI(currentUrl).resolve(location).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                return null
            }
            return CloseableConnection(conn)
        }
        return null
    }

    private fun readBoundedText(conn: CloseableConnection, maxBytes: Long): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0L
        conn.inputStream.use { input ->
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw SecurityException("Response exceeds maximum allowed size")
                }
                out.write(buf, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun postToast(context: Context, message: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}
