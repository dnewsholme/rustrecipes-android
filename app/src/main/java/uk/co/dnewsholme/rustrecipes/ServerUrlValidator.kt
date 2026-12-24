package uk.co.dnewsholme.rustrecipes

import java.net.URLEncoder

/**
 * Pure helpers for validating user-entered server URLs and building share-target URLs.
 */
object ServerUrlValidator {

    fun normalizeHttpsUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (!trimmed.startsWith("https://", ignoreCase = true)) return null
        val withoutScheme = trimmed.substring(8)
        if (withoutScheme.isBlank() || withoutScheme.contains(" ")) return null
        return "https://$withoutScheme"
    }

    fun buildShareTargetUrl(serverUrl: String, sharedText: String): String? {
        val base = normalizeHttpsUrl(serverUrl) ?: return null
        val text = sharedText.trim()
        if (text.isEmpty()) return null
        val encoded = URLEncoder.encode(text, Charsets.UTF_8.name())
        return "$base/?share_url=$encoded"
    }
}
