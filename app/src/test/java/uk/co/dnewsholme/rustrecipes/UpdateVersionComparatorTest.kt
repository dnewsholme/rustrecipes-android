package uk.co.dnewsholme.rustrecipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVersionComparatorTest {

    @Test
    fun isRemoteNewer_comparesSemverProperly() {
        assertTrue(UpdateVersionComparator.isRemoteNewer("0.2.0", "0.1.9"))
        assertTrue(UpdateVersionComparator.isRemoteNewer("v1.0.0", "0.9.9"))
        assertTrue(UpdateVersionComparator.isRemoteNewer("0.1.10", "0.1.2"))
        assertTrue(UpdateVersionComparator.isRemoteNewer("1.0", "0.9.9"))
        assertFalse(UpdateVersionComparator.isRemoteNewer("0.1.0", "0.1.0"))
        assertFalse(UpdateVersionComparator.isRemoteNewer("0.1.0", "0.1.0-debug"))
        assertFalse(UpdateVersionComparator.isRemoteNewer("0.1.0-abc1234", "0.2.0"))
        assertFalse(UpdateVersionComparator.isRemoteNewer("", "0.1.0"))
    }

    @Test
    fun parseLatestRelease_picksHttpsApkAsset() {
        val json = """
            {
              "tag_name": "v0.2.0",
              "assets": [
                {
                  "name": "app-release.apk.sha256",
                  "browser_download_url": "https://github.com/dnewsholme/rustrecipes-android/releases/download/v0.2.0/app-release.apk.sha256"
                },
                {
                  "name": "app-release.apk",
                  "browser_download_url": "https://github.com/dnewsholme/rustrecipes-android/releases/download/v0.2.0/app-release.apk"
                }
              ]
            }
        """.trimIndent()

        val release = UpdateVersionComparator.parseLatestRelease(json)
        assertNotNull(release)
        assertEquals("0.2.0", release!!.version)
        assertEquals(
            "https://github.com/dnewsholme/rustrecipes-android/releases/download/v0.2.0/app-release.apk",
            release.apkUrl
        )
        assertEquals(
            "https://github.com/dnewsholme/rustrecipes-android/releases/download/v0.2.0/app-release.apk.sha256",
            release.sha256Url
        )
    }

    @Test
    fun parseLatestRelease_rejectsInsecureUntrustedOrMissingApk() {
        val httpOnly = """
            {
              "tag_name": "v0.2.0",
              "assets": [
                { "name": "app.apk", "browser_download_url": "http://github.com/dnewsholme/app.apk" }
              ]
            }
        """.trimIndent()
        assertNull(UpdateVersionComparator.parseLatestRelease(httpOnly))

        val untrustedHost = """
            {
              "tag_name": "v0.2.0",
              "assets": [
                { "name": "app.apk", "browser_download_url": "https://evil.example.com/app.apk" }
              ]
            }
        """.trimIndent()
        assertNull(UpdateVersionComparator.parseLatestRelease(untrustedHost))

        val noApk = """
            {
              "tag_name": "v0.2.0",
              "assets": []
            }
        """.trimIndent()
        assertNull(UpdateVersionComparator.parseLatestRelease(noApk))
    }

    @Test
    fun isAllowlistedHttpsUrl_andExtractExpectedSha256() {
        val customApi = "https://git.internal.example/api/v1/repos/owner/app/releases/latest"
        assertTrue(UpdateVersionComparator.isAllowlistedHttpsUrl("https://github.com/a/b.apk", customApi))
        assertTrue(UpdateVersionComparator.isAllowlistedHttpsUrl("https://objects.githubusercontent.com/a", customApi))
        assertTrue(UpdateVersionComparator.isAllowlistedHttpsUrl("https://release-assets.githubusercontent.com/a", customApi))
        assertTrue(UpdateVersionComparator.isAllowlistedHttpsUrl("https://git.internal.example/a/b.apk", customApi))
        assertFalse(UpdateVersionComparator.isAllowlistedHttpsUrl("https://attacker.example/a/b.apk", customApi))
        assertFalse(UpdateVersionComparator.isAllowlistedHttpsUrl("http://github.com/a/b.apk", customApi))

        val validHash = "a".repeat(64)
        assertEquals(validHash, UpdateVersionComparator.extractExpectedSha256("${validHash.uppercase()}  app-release.apk\n"))
        assertNull(UpdateVersionComparator.extractExpectedSha256("not-a-valid-hash"))
    }
}
