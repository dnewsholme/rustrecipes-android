package uk.co.dnewsholme.rustrecipes

import org.json.JSONObject
import java.net.URI

/**
 * Pure helpers for parsing release metadata and comparing semantic versions.
 */
object UpdateVersionComparator {

    data class ReleaseAsset(
        val version: String,
        val apkUrl: String,
        val sha256Url: String? = null
    )

    private val GITHUB_ALLOWLISTED_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    fun allowedDownloadHosts(releaseApiUrl: String = BuildConfig.UPDATE_RELEASE_API_URL): Set<String> {
        val hosts = LinkedHashSet<String>(GITHUB_ALLOWLISTED_HOSTS)
        try {
            val apiHost = URI(releaseApiUrl.trim()).host?.lowercase()
            if (!apiHost.isNullOrBlank()) {
                hosts.add(apiHost)
            }
        } catch (_: Exception) {
        }
        return hosts
    }

    fun isAllowlistedHttpsUrl(url: String, releaseApiUrl: String = BuildConfig.UPDATE_RELEASE_API_URL): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it.code < 0x20 || it.code == 0x7F }) return false
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        val host = uri.host?.lowercase() ?: return false
        return host in allowedDownloadHosts(releaseApiUrl)
    }

    fun isRemoteNewer(remote: String, local: String): Boolean {
        val r = normalize(remote)
        val l = normalize(local)
        if (r.isEmpty()) return false
        val maxLen = maxOf(r.size, l.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    fun parseLatestRelease(
        jsonBody: String,
        releaseApiUrl: String = BuildConfig.UPDATE_RELEASE_API_URL
    ): ReleaseAsset? {
        val json = JSONObject(jsonBody)
        val tag = json.optString("tag_name").removePrefix("v").trim()
        if (tag.isEmpty()) return null
        val assets = json.optJSONArray("assets") ?: return null
        var apkName: String? = null
        var apkUrl: String? = null
        var exactSha256Url: String? = null
        var fallbackSha256Url: String? = null

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").trim()
            val url = asset.optString("browser_download_url").trim()
            if (!isAllowlistedHttpsUrl(url, releaseApiUrl)) continue

            if (apkUrl == null && name.endsWith(".apk", ignoreCase = true)) {
                apkName = name
                apkUrl = url
            } else if (name.endsWith(".sha256", ignoreCase = true)) {
                if (apkName != null && name.equals("$apkName.sha256", ignoreCase = true)) {
                    exactSha256Url = url
                } else if (fallbackSha256Url == null) {
                    fallbackSha256Url = url
                }
            }
        }
        val finalApkUrl = apkUrl ?: return null
        val chosenSha256 = exactSha256Url ?: fallbackSha256Url
        return ReleaseAsset(version = tag, apkUrl = finalApkUrl, sha256Url = chosenSha256)
    }

    fun extractExpectedSha256(checksumText: String): String? {
        val firstToken = checksumText.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        return firstToken.lowercase().takeIf { Regex("^[0-9a-f]{64}$").matches(it) }
    }

    private fun normalize(version: String): List<Int> {
        return version.trim()
            .removePrefix("v")
            .substringBefore("-")
            .substringBefore("+")
            .split(".")
            .mapNotNull { it.toIntOrNull() }
    }
}
