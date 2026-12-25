package uk.co.dnewsholme.rustrecipes

import android.webkit.WebViewClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkErrorFormatterTest {

    @Test
    fun offlineDeviceProducesFriendlyOfflineMessage() {
        val result = NetworkErrorFormatter.format(
            errorCode = WebViewClient.ERROR_HOST_LOOKUP,
            rawDescription = "net::ERR_INTERNET_DISCONNECTED",
            isOnline = false
        )
        assertEquals("You're offline", result.title)
        assertTrue(result.hint.contains("shopping list", ignoreCase = true))
        assertEquals("net::ERR_INTERNET_DISCONNECTED", result.codeLabel)
    }

    @Test
    fun dnsLookupFailureProducesHostMessage() {
        val result = NetworkErrorFormatter.format(
            errorCode = WebViewClient.ERROR_HOST_LOOKUP,
            rawDescription = "net::ERR_NAME_NOT_RESOLVED",
            isOnline = true
        )
        assertEquals("Server address not found", result.title)
        assertTrue(result.detail.contains("DNS"))
    }

    @Test
    fun timeoutProducesTimeoutMessage() {
        val result = NetworkErrorFormatter.format(
            errorCode = WebViewClient.ERROR_TIMEOUT,
            rawDescription = "net::ERR_CONNECTION_TIMED_OUT",
            isOnline = true
        )
        assertEquals("Server timed out", result.title)
    }

    @Test
    fun connectionRefusedProducesConnectMessage() {
        val result = NetworkErrorFormatter.format(
            errorCode = WebViewClient.ERROR_CONNECT,
            rawDescription = "net::ERR_CONNECTION_REFUSED",
            isOnline = true
        )
        assertEquals("Can't connect to server", result.title)
    }

    @Test
    fun sslFailureProducesCertificateMessage() {
        val result = NetworkErrorFormatter.format(
            errorCode = WebViewClient.ERROR_FAILED_SSL_HANDSHAKE,
            rawDescription = "net::ERR_CERT_AUTHORITY_INVALID",
            isOnline = true
        )
        assertEquals("Secure connection failed", result.title)
        assertTrue(result.detail.contains("TLS"))
    }

    @Test
    fun genericUnknownErrorFallsBackCleanly() {
        val result = NetworkErrorFormatter.format(
            errorCode = null,
            rawDescription = null,
            isOnline = true
        )
        assertEquals("Can't reach your server", result.title)
        assertEquals("UNREACHABLE", result.codeLabel)
    }

    @Test
    fun extractHostLabelParsesHostAndPortOrFallback() {
        assertEquals("recipes.example.com", NetworkErrorFormatter.extractHostLabel("https://recipes.example.com/recipes"))
        assertEquals("recipes.example.com:8443", NetworkErrorFormatter.extractHostLabel("https://recipes.example.com:8443/app"))
        assertEquals("No server configured", NetworkErrorFormatter.extractHostLabel("   "))
        assertEquals("No server configured", NetworkErrorFormatter.extractHostLabel(null))
    }
}
