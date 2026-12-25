package com.revbackup.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.revbackup.core.api.EngineEnvironment
import com.revbackup.core.api.SchedulePlannerMath
import com.revbackup.core.crypto.RevSealedMetadata
import com.revbackup.core.engine.vault.RevVaultBrowserEngine
import com.revbackup.core.engine.vault.RevVaultStore
import com.revbackup.core.model.ScheduleJob
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RevV23SealedMetadataTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun encryptedMetadata_hidesAllFieldsOnDiskAndDecryptsWithPassphrase() {
        val dir = tempFolder.newFolder("sealed_snap")
        val full = JSONObject().apply {
            put("package", "com.secret.messenger")
            put("label", "Secret Messenger")
            put("versionName", "3.1.0")
            put("versionCode", 310L)
            put("created_at", "2026-12-12T10:00:00Z")
            put("encrypted", true)
            put("archive_file", "apk.zip.rvb2")
            put("granted_permissions", JSONArray(listOf("android.permission.CAMERA", "android.permission.RECORD_AUDIO")))
            put("ssaid", "deadbeefcafebabe")
            put("accessibility_services", JSONArray(listOf("com.secret.messenger/.AccService")))
            put("notification_listeners", JSONArray(listOf("com.secret.messenger/.NotifListener")))
            put("notification_policy_xml", "<package name=\"com.secret.messenger\"/>")
            put("shared_libs", JSONArray(listOf("/system/framework/org.apache.http.legacy.jar")))
            put("items_meta", JSONArray().put(JSONObject().put("type", "data").put("archive", "data.tar.lz4.rvb2").put("size", 1024L)))
        }

        val pass = "SuperSecretVaultPass#99"
        val mfFile = File(dir, "manifest.json")
        RevSealedMetadata.writeJsonAtomic(mfFile, full, pass)

        assertTrue(mfFile.isFile)
        assertTrue(RevSealedMetadata.isEncryptedMetadataFile(mfFile))
        assertTrue(RevSealedMetadata.isPasswordEncryptedMetadataFile(mfFile))
        assertFalse("Separate meta.rvb2 must not be created", File(dir, "meta.rvb2").exists())

        val onDiskStr = String(mfFile.readBytes(), Charsets.ISO_8859_1)
        for (secret in listOf(
            "com.secret.messenger", "Secret Messenger", "deadbeefcafebabe",
            "RECORD_AUDIO", "AccService", "NotifListener", "org.apache.http.legacy.jar"
        )) {
            assertFalse("Plaintext '$secret' must never appear on disk", onDiskStr.contains(secret))
        }

        // Without password -> locked
        assertNull(RevSealedMetadata.readJsonFileOrNull(mfFile, emptyList()))

        // Wrong password -> null (non-strict) / throws SecurityException (strict)
        assertNull(RevSealedMetadata.readJsonFileOrNull(mfFile, listOf("WrongPass")))
        try {
            RevSealedMetadata.readJsonFileStrict(mfFile, listOf("WrongPass"))
            fail("Expected SecurityException for wrong password in strict mode")
        } catch (e: SecurityException) {
            assertTrue(e.message.orEmpty().contains("ERR_WRONG_PASSWORD"))
        }

        // Correct password -> full metadata restored
        val decrypted = RevSealedMetadata.readJsonFileStrict(mfFile, listOf(pass))
        assertFalse(decrypted.usedAppObfuscationKey)
        assertEquals(pass, decrypted.matchedPassphrase)
        assertEquals("Secret Messenger", decrypted.json.optString("label"))
        assertEquals("deadbeefcafebabe", decrypted.json.optString("ssaid"))
        assertEquals(2, decrypted.json.optJSONArray("granted_permissions")?.length())
        assertEquals(1, decrypted.json.optJSONArray("items_meta")?.length())
    }

    @Test
    fun browserEngine_getLocalBackupDetailInfo_reportsLockedUntilPassphraseProvided() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val root = tempFolder.newFolder("vault_root")
        val env = EngineEnvironment(
            appContext = ctx,
            defaultBackupRoot = root
        )
        val store = RevVaultStore(env)
        val browser = RevVaultBrowserEngine(store)

        val snapDir = File(root, "apps/com.example.sealed/20261212_100000").apply { mkdirs() }
        val pass = "DetailUnlockPass!77"
        val raw = JSONObject().apply {
            put("package", "com.example.sealed")
            put("label", "Sealed Vault App")
            put("versionName", "1.4.2")
            put("versionCode", 142L)
            put("created_at", "2026-12-12T10:00:00Z")
            put("encrypted", true)
            put("archive_file", "apk.zip.rvb2")
            put("granted_permissions", JSONArray(listOf("android.permission.POST_NOTIFICATIONS")))
            put("accessibility_services", JSONArray(listOf("com.example.sealed/.Svc")))
            put("notification_listeners", JSONArray(listOf("com.example.sealed/.Nl")))
            put("notification_policy_xml", "<pkg/>")
            put("shared_libs", JSONArray(listOf("libtest.so")))
            put("items_meta", JSONArray().put(JSONObject().put("type", "data").put("archive", "data.tar.zst.rvb2").put("size", 2048L)))
        }
        RevSealedMetadata.writeJsonAtomic(File(snapDir, "manifest.json"), raw, pass)

        val lockedDetail = browser.getLocalBackupDetailInfo(snapDir.absolutePath, "")
        assertNotNull(lockedDetail)
        assertFalse(lockedDetail!!.unlocked)
        assertEquals("com.example.sealed", lockedDetail.packageName)
        assertEquals(0, lockedDetail.grantedPermsCount)
        assertFalse(lockedDetail.hasAccessibilityService)

        val unlockedDetail = browser.getLocalBackupDetailInfo(snapDir.absolutePath, pass)
        assertNotNull(unlockedDetail)
        assertTrue(unlockedDetail!!.unlocked)
        assertEquals("Sealed Vault App", unlockedDetail.label)
        assertEquals(1, unlockedDetail.grantedPermsCount)
        assertTrue(unlockedDetail.hasAccessibilityService)
        assertTrue(unlockedDetail.hasNotificationListener)
        assertTrue(unlockedDetail.hasNotificationPolicyXml)
        assertEquals(listOf("libtest.so"), unlockedDetail.sharedLibs)
    }

    @Test
    fun schedulePlannerMath_computesNextTriggerForRestoreAction() {
        val restoreJob = ScheduleJob(
            id = "sched-restore-1",
            name = "Nightly Test Restore",
            action = "restore",
            enabled = true,
            cron = "daily",
            atTime = "03:30"
        )
        val now = 1_765_500_000_000L
        val next = SchedulePlannerMath.nextTriggerTimeMillis(restoreJob, now)
        assertNotNull(next)
        assertTrue(next!! > now)
    }
}
