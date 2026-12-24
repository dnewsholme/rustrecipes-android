package uk.co.dnewsholme.rustrecipes

import java.net.URLEncoder

/**
 * Pure helpers for validating user-entered server URLs, routes, and share-target payloads.
 */
object ServerUrlValidator {

    enum class ShareKind { URL, CSV, IMAGE, UNKNOWN }

    fun normalizeHttpsUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (!trimmed.startsWith("https://", ignoreCase = true)) return null
        val withoutScheme = trimmed.substring(8)
        if (withoutScheme.isBlank() || withoutScheme.contains(" ")) return null
        return "https://$withoutScheme"
    }

    fun buildRouteUrl(serverUrl: String, path: String?): String? {
        val base = normalizeHttpsUrl(serverUrl) ?: return null
        val clean = path?.trim().orEmpty()
        if (clean.isEmpty() || clean == "/") return base
        val normalized = if (clean.startsWith("/")) clean else "/$clean"
        return "$base$normalized"
    }

    fun buildShareTargetUrl(serverUrl: String, sharedText: String): String? {
        val base = normalizeHttpsUrl(serverUrl) ?: return null
        val text = sharedText.trim()
        if (text.isEmpty()) return null
        val encoded = URLEncoder.encode(text, Charsets.UTF_8.name())
        return "$base/?share_url=$encoded"
    }

    fun classifyShareMime(mimeType: String?): ShareKind {
        val mime = mimeType?.lowercase()?.trim().orEmpty()
        return when {
            mime == "text/plain" -> ShareKind.URL
            mime.contains("csv") -> ShareKind.CSV
            mime.startsWith("image/") -> ShareKind.IMAGE
            else -> ShareKind.UNKNOWN
        }
    }

    /**
     * Returns true if targetUrl shares the same host as serverUrl (case-insensitive),
     * so third-party links (recipe blogs, YouTube, docs) can open in a Chrome Custom Tab.
     */
    fun isSameHost(serverUrl: String, targetUrl: String): Boolean {
        val serverHost = extractHost(serverUrl) ?: return false
        val targetHost = extractHost(targetUrl) ?: return false
        return serverHost.equals(targetHost, ignoreCase = true)
    }

    /**
     * Returns true when WebView should prefer cached responses (offline or manual Open Offline).
     */
    fun shouldUseCacheFallback(isOnline: Boolean, forceOffline: Boolean = false): Boolean {
        return forceOffline || !isOnline
    }

    private fun extractHost(url: String): String? {
        return try {
            val uri = java.net.URI(url.trim())
            uri.host?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
