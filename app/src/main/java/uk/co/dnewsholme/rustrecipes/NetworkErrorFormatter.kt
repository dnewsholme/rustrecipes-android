package uk.co.dnewsholme.rustrecipes

import androidx.core.net.toUri
import android.webkit.WebViewClient

data class FormattedNetworkError(
    val title: String,
    val detail: String,
    val hint: String,
    val codeLabel: String
)

object NetworkErrorFormatter {

    fun format(errorCode: Int?, rawDescription: String?, isOnline: Boolean): FormattedNetworkError {
        val desc = rawDescription?.trim().orEmpty()
        val upperDesc = desc.uppercase()

        if (!isOnline ||
            upperDesc.contains("ERR_INTERNET_DISCONNECTED") ||
            upperDesc.contains("ERR_NETWORK_CHANGED")
        ) {
            return FormattedNetworkError(
                title = "You're offline",
                detail = "No active internet connection is available right now.",
                hint = "You can still browse cached recipes or open your offline shopping list.",
                codeLabel = desc.ifBlank { "OFFLINE" }
            )
        }

        return when {
            errorCode == WebViewClient.ERROR_HOST_LOOKUP ||
                upperDesc.contains("ERR_NAME_NOT_RESOLVED") -> FormattedNetworkError(
                title = "Server address not found",
                detail = "DNS couldn't resolve your RustRecipes server hostname.",
                hint = "Check your Wi-Fi / VPN connection or verify the server URL.",
                codeLabel = desc.ifBlank { "ERROR_HOST_LOOKUP" }
            )

            errorCode == WebViewClient.ERROR_TIMEOUT ||
                upperDesc.contains("ERR_CONNECTION_TIMED_OUT") ||
                upperDesc.contains("ERR_TIMED_OUT") -> FormattedNetworkError(
                title = "Server timed out",
                detail = "Your RustRecipes server took too long to respond.",
                hint = "Retry in a moment, check if the server is online, or open cached recipes offline.",
                codeLabel = desc.ifBlank { "ERROR_TIMEOUT" }
            )

            errorCode == WebViewClient.ERROR_CONNECT ||
                upperDesc.contains("ERR_CONNECTION_REFUSED") ||
                upperDesc.contains("ERR_CONNECTION_RESET") ||
                upperDesc.contains("ERR_ADDRESS_UNREACHABLE") -> FormattedNetworkError(
                title = "Can't connect to server",
                detail = "The connection to your RustRecipes server was refused or unreachable.",
                hint = "Make sure the server is running and reachable from this network.",
                codeLabel = desc.ifBlank { "ERROR_CONNECT" }
            )

            errorCode == WebViewClient.ERROR_FAILED_SSL_HANDSHAKE ||
                upperDesc.contains("ERR_SSL") ||
                upperDesc.contains("ERR_CERT") -> FormattedNetworkError(
                title = "Secure connection failed",
                detail = "The server's TLS certificate could not be verified.",
                hint = "Check that your server's HTTPS certificate is valid and up to date.",
                codeLabel = desc.ifBlank { "ERROR_SSL" }
            )

            else -> FormattedNetworkError(
                title = "Can't reach your server",
                detail = "RustRecipes couldn't load the page from your server.",
                hint = "Retry, open your offline cache, or check App Health diagnostics.",
                codeLabel = desc.ifBlank { errorCode?.let { "ERROR_$it" } ?: "UNREACHABLE" }
            )
        }
    }

    fun extractHostLabel(serverUrl: String?): String {
        val raw = serverUrl?.trim().orEmpty()
        if (raw.isEmpty()) return "No server configured"
        return try {
            val uri = raw.toUri()
            val host = uri.host
            if (!host.isNullOrBlank()) {
                if (uri.port > 0) "$host:${uri.port}" else host
            } else {
                raw
            }
        } catch (_: Exception) {
            raw
        }
    }
}
