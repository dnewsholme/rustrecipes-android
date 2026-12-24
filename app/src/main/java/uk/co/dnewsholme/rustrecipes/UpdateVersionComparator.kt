package uk.co.dnewsholme.rustrecipes

import org.json.JSONObject

/**
 * Pure helpers for parsing release metadata and comparing semantic versions.
 */
object UpdateVersionComparator {

    data class ReleaseAsset(val version: String, val apkUrl: String)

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

    fun parseLatestRelease(jsonBody: String): ReleaseAsset? {
        val json = JSONObject(jsonBody)
        val tag = json.optString("tag_name").removePrefix("v").trim()
        if (tag.isEmpty()) return null
        val assets = json.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            if (name.endsWith(".apk", ignoreCase = true)) {
                val url = asset.optString("browser_download_url")
                if (url.startsWith("https://")) {
                    return ReleaseAsset(version = tag, apkUrl = url)
                }
            }
        }
        return null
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
