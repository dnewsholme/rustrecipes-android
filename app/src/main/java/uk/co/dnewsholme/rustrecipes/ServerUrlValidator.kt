package uk.co.dnewsholme.rustrecipes

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Pure helpers for validating user-entered server URLs, routes, deep-links, and share-target payloads.
 */
object ServerUrlValidator {

    enum class ShareKind { URL, CSV, IMAGE, UNKNOWN }

    sealed class DeepLinkResult {
        data class Route(val url: String) : DeepLinkResult()
        data class StartTimer(val seconds: Long, val label: String) : DeepLinkResult()
    }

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

    fun resolveSharedTextTarget(serverUrl: String, sharedText: String): String? {
        val text = sharedText.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("https://", ignoreCase = true) && isSameHost(serverUrl, text)) {
            return text
        }
        return buildShareTargetUrl(serverUrl, text)
    }

    fun resolveDeepLink(serverUrl: String, uriString: String?): DeepLinkResult? {
        val raw = uriString?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val uri = try {
            URI(raw)
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "https") {
            return if (isSameHost(serverUrl, raw)) DeepLinkResult.Route(raw) else null
        }
        if (scheme != "rustrecipes") return null

        val host = uri.host?.lowercase().orEmpty()
        if (host == "auth") return null

        val params = parseQueryParams(uri.rawQuery)
        return when (host) {
            "recipe" -> {
                val slug = uri.path?.trim()?.trimStart('/').orEmpty()
                if (slug.isEmpty()) return null
                val url = buildRouteUrl(serverUrl, "/recipe/$slug") ?: return null
                DeepLinkResult.Route(url)
            }
            "open" -> {
                val path = params["path"]?.takeIf { it.isNotBlank() } ?: "/"
                val url = buildRouteUrl(serverUrl, path) ?: return null
                DeepLinkResult.Route(url)
            }
            "shopping" -> {
                val url = buildRouteUrl(serverUrl, "/shopping-list") ?: return null
                DeepLinkResult.Route(url)
            }
            "plan" -> {
                val url = buildRouteUrl(serverUrl, "/meal-plan") ?: return null
                DeepLinkResult.Route(url)
            }
            "combustion" -> {
                val url = buildRouteUrl(serverUrl, "/combustion") ?: return null
                DeepLinkResult.Route(url)
            }
            "timer" -> {
                val secs = params["seconds"]?.toLongOrNull()
                    ?: params["minutes"]?.toDoubleOrNull()?.let { Math.round(it * 60.0) }
                    ?: return null
                if (secs <= 0L) return null
                val label = TimerAlarmHelper.formatCountdownLabel(params["label"].orEmpty())
                DeepLinkResult.StartTimer(TimerAlarmHelper.clampDurationSeconds(secs), label)
            }
            else -> null
        }
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            val key = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
            val value = if (eqIdx >= 0) pair.substring(eqIdx + 1) else ""
            try {
                val decodedKey = URLDecoder.decode(key, Charsets.UTF_8.name())
                val decodedVal = URLDecoder.decode(value, Charsets.UTF_8.name())
                result[decodedKey] = decodedVal
            } catch (_: Exception) {
                result[key] = value
            }
        }
        return result
    }

    fun shouldAutoFallbackToCache(alreadyRetriedWithCache: Boolean, isForMainFrame: Boolean): Boolean =
        isForMainFrame && !alreadyRetriedWithCache

    private fun extractHost(url: String): String? {
        return try {
            val uri = URI(url.trim())
            uri.host?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
