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

    private val RECIPE_SLUG_REGEX = Regex("^[A-Za-z0-9_-]+$")
    private val ALLOWED_EXTERNAL_SCHEMES = setOf("mailto", "tel")
    private val SENSITIVE_PATH_SEGMENTS = listOf("/login", "/settings", "/security")

    private fun hasControlChars(value: String): Boolean =
        value.any { it.code < 0x20 || it.code == 0x7F }

    private fun hasUnsafePathChars(path: String): Boolean {
        if (hasControlChars(path) || path.contains('\\') || path.contains("//")) return true
        val pathOnly = path.substringBefore('?').substringBefore('#')
        val decoded = try {
            URLDecoder.decode(pathOnly, Charsets.UTF_8.name())
        } catch (_: Exception) {
            return true
        }
        if (hasControlChars(decoded) || decoded.contains('\\') || decoded.contains("//")) return true
        val segments = decoded.split('/')
        return segments.any { it == ".." }
    }

    private fun effectiveHttpsPort(uri: URI): Int = if (uri.port == -1) 443 else uri.port

    fun normalizeHttpsUrl(raw: String): String? {
        if (hasControlChars(raw)) return null
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty() || trimmed.contains('\\')) return null
        if (trimmed.contains(' ')) return null
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return null
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        if (uri.userInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        val port = uri.port
        if (port != -1 && (port <= 0 || port > 65535)) return null
        val path = (uri.rawPath ?: "").trimEnd('/')
        if (path.isNotEmpty() && hasUnsafePathChars(path)) return null
        val portPart = if (port == -1 || port == 443) "" else ":$port"
        return "https://$host$portPart$path"
    }

    /**
     * Returns true if [targetUrl] uses HTTPS with the exact same host, normalized port (443 default),
     * and stays within the normalized base path boundary of [serverUrl]
     * (e.g., `/recipes` matches `/recipes` and `/recipes/...`, NOT `/recipes-other` or `/other`).
     */
    fun isSameOriginAndBasePath(serverUrl: String, targetUrl: String?): Boolean {
        val normalizedBase = normalizeHttpsUrl(serverUrl) ?: return false
        if (targetUrl != null && hasControlChars(targetUrl)) return false
        val rawTarget = targetUrl?.trim().orEmpty()
        if (rawTarget.isEmpty() || rawTarget.contains('\\')) return false
        val serverUri = try { URI(normalizedBase) } catch (_: Exception) { return false }
        val targetUri = try { URI(rawTarget) } catch (_: Exception) { return false }
        if (!targetUri.scheme.equals("https", ignoreCase = true)) return false
        if (targetUri.userInfo != null) return false
        val serverHost = serverUri.host ?: return false
        val targetHost = targetUri.host ?: return false
        if (!serverHost.equals(targetHost, ignoreCase = true)) return false
        if (effectiveHttpsPort(serverUri) != effectiveHttpsPort(targetUri)) return false

        val basePath = (serverUri.rawPath ?: "").trimEnd('/')
        val targetRawPath = targetUri.rawPath ?: ""
        if (targetRawPath.isNotEmpty() && hasUnsafePathChars(targetRawPath)) return false
        val targetNormalizedPath = targetUri.normalize().rawPath ?: ""
        if (basePath.isEmpty()) {
            return targetNormalizedPath.isEmpty() || targetNormalizedPath.startsWith("/")
        }
        return targetNormalizedPath == basePath || targetNormalizedPath.startsWith("$basePath/")
    }

    fun buildRouteUrl(serverUrl: String, path: String?): String? {
        val base = normalizeHttpsUrl(serverUrl) ?: return null
        if (path != null && hasControlChars(path)) return null
        val clean = path?.trim().orEmpty()
        if (clean.isEmpty() || clean == "/") return base
        if (hasUnsafePathChars(clean)) return null
        val normalized = if (clean.startsWith("/")) clean else "/$clean"
        val candidate = "$base$normalized"
        return if (isSameOriginAndBasePath(base, candidate)) candidate else null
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

    fun isAllowedExternalScheme(scheme: String?): Boolean =
        scheme?.lowercase()?.let { it in ALLOWED_EXTERNAL_SCHEMES } == true

    fun isValidNfcWriteUri(serverUrl: String?, uri: String): Boolean {
        val clean = uri.trim()
        if (clean.isEmpty() || hasControlChars(clean)) return false
        if (clean.startsWith("rustrecipes://", ignoreCase = true)) {
            val parsed = try { URI(clean) } catch (_: Exception) { return false }
            val host = parsed.host?.lowercase().orEmpty()
            return host.isNotEmpty() && host != "auth"
        }
        return !serverUrl.isNullOrBlank() && isSameOriginAndBasePath(serverUrl, clean)
    }

    fun isSensitiveRoute(url: String?): Boolean {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val path = try {
            URI(raw).rawPath?.lowercase().orEmpty()
        } catch (_: Exception) {
            return false
        }
        return SENSITIVE_PATH_SEGMENTS.any { seg ->
            path == seg || path.endsWith(seg) || path.contains("$seg/")
        }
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
        if (text.startsWith("https://", ignoreCase = true) && isSameOriginAndBasePath(serverUrl, text)) {
            return text
        }
        return buildShareTargetUrl(serverUrl, text)
    }

    fun resolveDeepLink(serverUrl: String, uriString: String?): DeepLinkResult? {
        if (uriString != null && hasControlChars(uriString)) return null
        val raw = uriString?.trim().orEmpty()
        if (raw.isEmpty() || raw.contains('\\')) return null
        val uri = try {
            URI(raw)
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "https") {
            if (uri.rawPath?.isNotEmpty() == true && hasUnsafePathChars(uri.rawPath)) return null
            return if (isSameOriginAndBasePath(serverUrl, raw)) DeepLinkResult.Route(raw) else null
        }
        if (scheme != "rustrecipes") return null

        val host = uri.host?.lowercase().orEmpty()
        if (host == "auth") return null

        val params = parseQueryParams(uri.rawQuery)
        return when (host) {
            "recipe" -> {
                val slug = uri.path?.trim()?.trimStart('/').orEmpty()
                if (slug.isEmpty() || !RECIPE_SLUG_REGEX.matches(slug)) return null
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
