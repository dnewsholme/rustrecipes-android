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
    fun buildRouteUrl_appendsPathsSafely() {
        assertEquals(
            "https://recipes.example.com/combustion",
            ServerUrlValidator.buildRouteUrl("https://recipes.example.com/", "/combustion")
        )
        assertEquals(
            "https://recipes.example.com/shopping-list",
            ServerUrlValidator.buildRouteUrl("https://recipes.example.com", "shopping-list")
        )
        assertEquals(
            "https://recipes.example.com",
            ServerUrlValidator.buildRouteUrl("https://recipes.example.com/", "/")
        )
        assertNull(ServerUrlValidator.buildRouteUrl("http://insecure.example", "/combustion"))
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

    @Test
    fun classifyShareMime_detectsUrlCsvAndImage() {
        assertEquals(ServerUrlValidator.ShareKind.URL, ServerUrlValidator.classifyShareMime("text/plain"))
        assertEquals(ServerUrlValidator.ShareKind.CSV, ServerUrlValidator.classifyShareMime("text/csv"))
        assertEquals(ServerUrlValidator.ShareKind.CSV, ServerUrlValidator.classifyShareMime("application/csv"))
        assertEquals(ServerUrlValidator.ShareKind.IMAGE, ServerUrlValidator.classifyShareMime("image/jpeg"))
        assertEquals(ServerUrlValidator.ShareKind.UNKNOWN, ServerUrlValidator.classifyShareMime("application/pdf"))
    }

    @Test
    fun isSameHost_distinguishesInternalAndExternalUrls() {
        assertEquals(
            true,
            ServerUrlValidator.isSameHost(
                "https://recipes.example.com/app",
                "https://recipes.example.com/combustion"
            )
        )
        assertEquals(
            true,
            ServerUrlValidator.isSameHost(
                "https://recipes.example.com",
                "HTTPS://RECIPES.EXAMPLE.COM/settings"
            )
        )
        assertEquals(
            false,
            ServerUrlValidator.isSameHost(
                "https://recipes.example.com",
                "https://www.youtube.com/watch?v=123"
            )
        )
        assertEquals(false, ServerUrlValidator.isSameHost("https://recipes.example.com", "not a url"))
    }

    @Test
    fun shouldUseCacheFallback_prefersCacheWhenOfflineOrForced() {
        assertEquals(false, ServerUrlValidator.shouldUseCacheFallback(isOnline = true, forceOffline = false))
        assertEquals(true, ServerUrlValidator.shouldUseCacheFallback(isOnline = false, forceOffline = false))
        assertEquals(true, ServerUrlValidator.shouldUseCacheFallback(isOnline = true, forceOffline = true))
        assertEquals(true, ServerUrlValidator.shouldUseCacheFallback(isOnline = false, forceOffline = true))
    }

    @Test
    fun resolveDeepLink_handlesAppSchemesAndSameHostUrls() {
        val base = "https://recipes.example.com"
        assertEquals(
            ServerUrlValidator.DeepLinkResult.Route("https://recipes.example.com/recipe/curry"),
            ServerUrlValidator.resolveDeepLink(base, "rustrecipes://recipe/curry")
        )
        assertEquals(
            ServerUrlValidator.DeepLinkResult.Route("https://recipes.example.com/meal-plan"),
            ServerUrlValidator.resolveDeepLink(base, "rustrecipes://open?path=%2Fmeal-plan")
        )
        assertEquals(
            ServerUrlValidator.DeepLinkResult.Route("https://recipes.example.com/shopping-list"),
            ServerUrlValidator.resolveDeepLink(base, "rustrecipes://shopping")
        )
        assertEquals(
            ServerUrlValidator.DeepLinkResult.Route("https://recipes.example.com/meal-plan"),
            ServerUrlValidator.resolveDeepLink(base, "rustrecipes://plan")
        )
        assertEquals(
            ServerUrlValidator.DeepLinkResult.Route("https://recipes.example.com/combustion"),
            ServerUrlValidator.resolveDeepLink(base, "rustrecipes://combustion")
        )
        assertEquals(
            ServerUrlValidator.DeepLinkResult.StartTimer(180L, "Tea"),
            ServerUrlValidator.resolveDeepLink(base, "rustrecipes://timer?seconds=180&label=Tea")
        )
        assertEquals(
            ServerUrlValidator.DeepLinkResult.StartTimer(300L, "Pasta"),
            ServerUrlValidator.resolveDeepLink(base, "rustrecipes://timer?minutes=5&label=Pasta")
        )
        assertEquals(
            ServerUrlValidator.DeepLinkResult.Route("https://recipes.example.com/recipe/pasta"),
            ServerUrlValidator.resolveDeepLink(base, "https://recipes.example.com/recipe/pasta")
        )
        assertNull(ServerUrlValidator.resolveDeepLink(base, "https://other.example.com/recipe/pasta"))
        assertNull(ServerUrlValidator.resolveDeepLink(base, "rustrecipes://auth/callback?code=123"))
    }

    @Test
    fun resolveSharedTextTarget_opensSameHostDirectlyAndImportsExternal() {
        val base = "https://recipes.example.com"
        assertEquals(
            "https://recipes.example.com/recipe/sourdough",
            ServerUrlValidator.resolveSharedTextTarget(base, "https://recipes.example.com/recipe/sourdough")
        )
        assertEquals(
            "https://recipes.example.com/?share_url=https%3A%2F%2Fblog.example.com%2Fpie",
            ServerUrlValidator.resolveSharedTextTarget(base, "https://blog.example.com/pie")
        )
    }

    @Test
    fun shouldAutoFallbackToCache_onlyOnceForMainFrame() {
        org.junit.Assert.assertTrue(ServerUrlValidator.shouldAutoFallbackToCache(alreadyRetriedWithCache = false, isForMainFrame = true))
        org.junit.Assert.assertFalse(ServerUrlValidator.shouldAutoFallbackToCache(alreadyRetriedWithCache = true, isForMainFrame = true))
        org.junit.Assert.assertFalse(ServerUrlValidator.shouldAutoFallbackToCache(alreadyRetriedWithCache = false, isForMainFrame = false))
    }

    @Test
    fun normalizeHttpsUrl_rejectsUserInfoQueryFragmentBackslashAndControlChars() {
        assertNull(ServerUrlValidator.normalizeHttpsUrl("https://user:pass@recipes.example.com"))
        assertNull(ServerUrlValidator.normalizeHttpsUrl("https://recipes.example.com?foo=bar"))
        assertNull(ServerUrlValidator.normalizeHttpsUrl("https://recipes.example.com#frag"))
        assertNull(ServerUrlValidator.normalizeHttpsUrl("https://recipes.example.com\\path"))
        assertNull(ServerUrlValidator.normalizeHttpsUrl("https://recipes.example.com\n"))
        assertEquals(
            "https://recipes.example.com",
            ServerUrlValidator.normalizeHttpsUrl("HTTPS://RECIPES.EXAMPLE.COM:443/")
        )
        assertEquals(
            "https://recipes.example.com:8443/recipes",
            ServerUrlValidator.normalizeHttpsUrl("https://recipes.example.com:8443/recipes/")
        )
    }

    @Test
    fun isSameOriginAndBasePath_enforcesOriginPortAndPathBoundary() {
        val base = "https://recipes.example.com/recipes"
        org.junit.Assert.assertTrue(ServerUrlValidator.isSameOriginAndBasePath(base, "https://recipes.example.com/recipes"))
        org.junit.Assert.assertTrue(ServerUrlValidator.isSameOriginAndBasePath(base, "https://RECIPES.EXAMPLE.COM:443/recipes/pasta"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isSameOriginAndBasePath(base, "https://recipes.example.com/recipes-other"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isSameOriginAndBasePath(base, "https://recipes.example.com/other"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isSameOriginAndBasePath(base, "http://recipes.example.com/recipes"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isSameOriginAndBasePath(base, "https://recipes.example.com:8443/recipes"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isSameOriginAndBasePath(base, "https://evil@recipes.example.com/recipes"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isSameOriginAndBasePath(base, "https://recipes.example.com/recipes/../other"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isSameOriginAndBasePath(base, null))
    }

    @Test
    fun buildRouteUrl_andDeepLinks_rejectTraversalAndBadSlugs() {
        val base = "https://recipes.example.com/recipes"
        assertNull(ServerUrlValidator.buildRouteUrl(base, "/../admin"))
        assertNull(ServerUrlValidator.buildRouteUrl(base, "/%2e%2e/admin"))
        assertNull(ServerUrlValidator.buildRouteUrl(base, "//evil.example.com"))
        assertNull(ServerUrlValidator.buildRouteUrl(base, "\\evil"))
        assertNull(ServerUrlValidator.resolveDeepLink(base, "rustrecipes://recipe/bad/slug"))
        assertNull(ServerUrlValidator.resolveDeepLink(base, "rustrecipes://recipe/.."))
        assertNull(ServerUrlValidator.resolveDeepLink(base, "rustrecipes://recipe/bad%20slug"))
        assertNull(ServerUrlValidator.resolveDeepLink(base, "https://recipes.example.com/other/1"))
        assertEquals(
            ServerUrlValidator.DeepLinkResult.Route("https://recipes.example.com/recipes/recipe/pasta_1-a"),
            ServerUrlValidator.resolveDeepLink(base, "rustrecipes://recipe/pasta_1-a")
        )
    }

    @Test
    fun helpers_externalScheme_nfcUri_andSensitiveRoute() {
        org.junit.Assert.assertTrue(ServerUrlValidator.isAllowedExternalScheme("mailto"))
        org.junit.Assert.assertTrue(ServerUrlValidator.isAllowedExternalScheme("TEL"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isAllowedExternalScheme("intent"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isAllowedExternalScheme("javascript"))

        val base = "https://recipes.example.com/recipes"
        org.junit.Assert.assertTrue(ServerUrlValidator.isValidNfcWriteUri(base, "rustrecipes://recipe/pasta"))
        org.junit.Assert.assertTrue(ServerUrlValidator.isValidNfcWriteUri(base, "https://recipes.example.com/recipes/recipe/pasta"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isValidNfcWriteUri(base, "rustrecipes://auth/callback?code=1"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isValidNfcWriteUri(base, "https://evil.example.com/recipes"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isValidNfcWriteUri(base, "javascript:alert(1)"))

        org.junit.Assert.assertTrue(ServerUrlValidator.isSensitiveRoute("https://recipes.example.com/login"))
        org.junit.Assert.assertTrue(ServerUrlValidator.isSensitiveRoute("https://recipes.example.com/recipes/settings"))
        org.junit.Assert.assertTrue(ServerUrlValidator.isSensitiveRoute("https://recipes.example.com/security/tokens"))
        org.junit.Assert.assertFalse(ServerUrlValidator.isSensitiveRoute("https://recipes.example.com/recipes/recipe/pasta"))
    }
}
