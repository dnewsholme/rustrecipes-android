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
                  "name": "SHA256SUMS.txt",
                  "browser_download_url": "https://example.com/SHA256SUMS.txt"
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
    }

    @Test
    fun parseLatestRelease_rejectsInsecureOrMissingApk() {
        val httpOnly = """
            {
              "tag_name": "v0.2.0",
              "assets": [
                { "name": "app.apk", "browser_download_url": "http://insecure.example/app.apk" }
              ]
            }
        """.trimIndent()
        assertNull(UpdateVersionComparator.parseLatestRelease(httpOnly))

        val noApk = """
            {
              "tag_name": "v0.2.0",
              "assets": []
            }
        """.trimIndent()
        assertNull(UpdateVersionComparator.parseLatestRelease(noApk))
    }
}
