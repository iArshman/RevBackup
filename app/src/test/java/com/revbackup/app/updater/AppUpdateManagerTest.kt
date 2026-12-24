package com.revbackup.app.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppUpdateManagerTest {

    @Test
    fun compareVersionsHandlesSemverCorrectly() {
        assertEquals(0, AppUpdateManager.compareVersions("v1.0", "1.0"))
        assertEquals(0, AppUpdateManager.compareVersions("1.0.0", "1.0"))
        assertTrue(AppUpdateManager.compareVersions("v1.1", "1.0") > 0)
        assertTrue(AppUpdateManager.compareVersions("1.0.1", "1.0") > 0)
        assertTrue(AppUpdateManager.compareVersions("1.10", "1.2") > 0)
        assertTrue(AppUpdateManager.compareVersions("2.0", "1.9.9") > 0)
        assertTrue(AppUpdateManager.compareVersions("1.0", "1.0.1") < 0)
        assertTrue(AppUpdateManager.compareVersions("1.1", "1.1-beta1") > 0)
    }

    @Test
    fun parseReleaseJsonSelectsCleanApkAsset() {
        val sampleJson = """
            {
              "tag_name": "v1.1",
              "name": "RevBackup v1.1",
              "body": "Bug fixes and improvements",
              "html_url": "https://github.com/iArshman/RevBackup/releases/tag/v1.1",
              "published_at": "2026-12-22T12:00:00Z",
              "assets": [
                {
                  "name": "RevBackup-v1.1.apk.sha256",
                  "browser_download_url": "https://example.com/RevBackup-v1.1.apk.sha256",
                  "size": 90
                },
                {
                  "name": "RevBackup-v1.1.apk",
                  "browser_download_url": "https://example.com/RevBackup-v1.1.apk",
                  "size": 12345678
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateManager.parseReleaseJson(sampleJson, preferCloudAsset = false)
        assertNotNull(release)
        assertEquals("1.1", release!!.versionName)
        assertEquals("RevBackup-v1.1.apk", release.apkName)
        assertEquals("https://example.com/RevBackup-v1.1.apk", release.apkDownloadUrl)
        assertEquals("https://example.com/RevBackup-v1.1.apk.sha256", release.sha256DownloadUrl)
        assertEquals(12345678L, release.apkSizeBytes)
    }

    @Test
    fun parseSha256TextExtractsValidDigestOnly() {
        val digest = "a".repeat(64)
        assertEquals(digest, AppUpdateManager.parseSha256Text("$digest  RevBackup-v1.1.apk\n"))
        assertEquals(null, AppUpdateManager.parseSha256Text("not-a-sha256-digest"))
    }

    @Test
    fun validateHttpsUrlRejectsInsecureSchemes() {
        val ok = AppUpdateManager.validateHttpsUrl("https://github.com/iArshman/RevBackup/releases/latest")
        assertEquals("https", ok.protocol)

        val rejected = listOf(
            "http://github.com/iArshman/RevBackup/releases/latest.apk",
            "file:///data/local/tmp/evil.apk",
            "javascript:alert(1)"
        )
        rejected.forEach { bad ->
            var threw = false
            try {
                AppUpdateManager.validateHttpsUrl(bad)
            } catch (_: SecurityException) {
                threw = true
            }
            assertTrue("Expected SecurityException for $bad", threw)
        }
    }
}
