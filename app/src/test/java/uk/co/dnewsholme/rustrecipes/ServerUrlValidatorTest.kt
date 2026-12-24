package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerUrlValidatorTest {

    @Test
    fun normalizeHttpsUrl_acceptsAndNormalizesValidUrls() {
        assertEquals(
            "https://recipes.example.com",
            ServerUrlValidator.normalizeHttpsUrl("  https://recipes.example.com/  ")
        )
        assertEquals(
            "https://example.com",
            ServerUrlValidator.normalizeHttpsUrl("HTTPS://example.com///")
        )
    }

    @Test
    fun normalizeHttpsUrl_rejectsInvalidOrHttpUrls() {
        assertNull(ServerUrlValidator.normalizeHttpsUrl("http://recipes.example.com"))
        assertNull(ServerUrlValidator.normalizeHttpsUrl("https://"))
        assertNull(ServerUrlValidator.normalizeHttpsUrl("https://bad url.com"))
        assertNull(ServerUrlValidator.normalizeHttpsUrl(""))
    }

    @Test
    fun buildShareTargetUrl_encodesSharedText() {
        assertEquals(
            "https://recipes.example.com/?share_url=https%3A%2F%2Fexample.com%2Frecipe%3Fa%3D1%26b%3D2",
            ServerUrlValidator.buildShareTargetUrl(
                "https://recipes.example.com/",
                "https://example.com/recipe?a=1&b=2"
            )
        )
        assertNull(ServerUrlValidator.buildShareTargetUrl("http://bad.example", "https://example.com"))
        assertNull(ServerUrlValidator.buildShareTargetUrl("https://recipes.example.com", "   "))
    }
}
