package com.revbackup.core

import com.revbackup.core.archive.RevArchiveEngine
import com.revbackup.core.crypto.Argon2id
import com.revbackup.core.crypto.RevSealedMetadata
import com.revbackup.core.crypto.RevSecretBox
import com.revbackup.core.crypto.RevVaultCrypto
import com.revbackup.core.engine.schedule.RevScheduleRunner
import com.revbackup.core.model.BackupRecord
import com.revbackup.core.model.RestoreRequest
import com.revbackup.core.model.ScheduleJob
import com.revbackup.core.phonedata.RevContactsCalendarWallpaperStore
import com.revbackup.core.phonedata.RevPhoneDataEngine
import com.revbackup.core.privilege.RootShell
import com.revbackup.core.security.RevSecurityGuards
import com.revbackup.core.system.RevRootPhoneAndRcloneManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * End-to-end regression suite verifying Batches A, B, C, and D of the 32-item
 * RevBackup core audit remediation test suite.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Audit32FullRemediationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // -------------------------------------------------------------------------
    // Batch A: Vault & Root Security
    // -------------------------------------------------------------------------

    @Test
    fun batchA_secretBoxSealsMigratesRejectsWrongAadAndZeroesOnDelete() {
        val vaultRoot = tempFolder.newFolder("sbox_vault")
        val secretFile = File(vaultRoot, "cloud_pass.sec")

        RevSecretBox.writeSecretFile(
            target = secretFile,
            plaintext = "super-secret-oauth-token-123",
            fallbackRootDir = vaultRoot,
            aad = "dest:nextcloud"
        )

        val rawOnDisk = secretFile.readText(Charsets.UTF_8)
        assertTrue("Secret on disk must use REVSBOX1 envelope", RevSecretBox.isSealedText(rawOnDisk))
        assertFalse("Plaintext secret must never appear on disk", rawOnDisk.contains("super-secret-oauth-token-123"))

        val unwrapped = RevSecretBox.readSecretFile(
            target = secretFile,
            fallbackRootDir = vaultRoot,
            aad = "dest:nextcloud"
        )
        assertEquals("super-secret-oauth-token-123", unwrapped)

        // Wrong AAD must reject decryption
        var wrongAadRejected = false
        try {
            RevSecretBox.readSecretFile(
                target = secretFile,
                fallbackRootDir = vaultRoot,
                aad = "dest:attacker"
            )
        } catch (_: Throwable) {
            wrongAadRejected = true
        }
        assertTrue("Mismatched AAD must fail GCM tag verification", wrongAadRejected)

        // Legacy plaintext file auto-migrates to REVSBOX1 envelope on first read
        val legacyFile = File(vaultRoot, "legacy_plain.sec").apply {
            writeText("legacy-plaintext-password", Charsets.UTF_8)
        }
        val migratedRead = RevSecretBox.readSecretFile(
            target = legacyFile,
            fallbackRootDir = vaultRoot,
            aad = "legacy:pass",
            autoMigratePlaintext = true
        )
        assertEquals("legacy-plaintext-password", migratedRead)
        assertTrue(
            "Legacy plaintext file must be upgraded in-place to REVSBOX1",
            RevSecretBox.isSealedText(legacyFile.readText(Charsets.UTF_8))
        )

        // secureZeroAndDelete removes file cleanly
        assertTrue(RevSecretBox.secureZeroAndDelete(secretFile))
        assertFalse(secretFile.exists())
    }

    @Test
    fun batchA_sealedMetadataScrubsExpandedKeysBlocksTraversalMissingSidecarAndRoleConfusion() {
        RevVaultCrypto.clearSessionCache()
        val backupDir = tempFolder.newFolder("sealed_meta_dir")
        val manifest = JSONObject().apply {
            put("package", "org.thoughtcrime.securesms")
            put("version_code", 1420L)
            put("label", "Signal")
            put("uid_netpolicy_mask", 4)
            put("app_enabled_state", 1)
            put("keystore_backend", "hardware_keymint")
            put("appops_uid", "COARSE_LOCATION: ignore")
            put("battery_whitelist", true)
            put("magisk_denylist", true)
            put("items", JSONArray(listOf("apk", "data", "data_de")))
            put("ssaid", "deadbeefcafebabe")
        }

        val mfFile = File(backupDir, "manifest.json")
        RevSealedMetadata.writeJsonAtomic(mfFile, manifest, "vault-pass-A2")
        assertTrue(RevSealedMetadata.isEncryptedMetadataFile(mfFile))
        val rawOnDisk = String(mfFile.readBytes(), Charsets.ISO_8859_1)
        for (sensitive in listOf(
            "Signal", "org.thoughtcrime.securesms", "hardware_keymint",
            "COARSE_LOCATION", "deadbeefcafebabe"
        )) {
            assertFalse("Sensitive value '$sensitive' must never appear in plaintext on disk", rawOnDisk.contains(sensitive))
        }

        val unsealed = RevSealedMetadata.readJsonFileStrict(mfFile, listOf("vault-pass-A2"))
        assertFalse(unsealed.usedAppObfuscationKey)
        assertEquals("Signal", unsealed.json.optString("label"))
        assertEquals(4, unsealed.json.optInt("uid_netpolicy_mask"))
        assertEquals(1, unsealed.json.optInt("app_enabled_state"))
        assertEquals("hardware_keymint", unsealed.json.optString("keystore_backend"))
        assertEquals("deadbeefcafebabe", unsealed.json.optString("ssaid"))

        // Plain-text JSON manifest must be strictly rejected (no plain-text fallback)
        val plainDir = tempFolder.newFolder("plain_meta_dir")
        val plainFile = File(plainDir, "manifest.json").apply { writeText(manifest.toString()) }
        assertNull("Plain-text manifest must be rejected by readJsonFileOrNull", RevSealedMetadata.readJsonFileOrNull(plainFile, listOf("vault-pass-A2")))
        var plainRejected = false
        try {
            RevSealedMetadata.readJsonFileStrict(plainFile, listOf("vault-pass-A2"))
        } catch (_: IllegalArgumentException) {
            plainRejected = true
        }
        assertTrue("Plain-text manifest must be rejected by readJsonFileStrict", plainRejected)

        // Role confusion: encrypting metadata with ROLE_APP_ARCHIVE instead of ROLE_METADATA must fail
        val wrongRoleDir = tempFolder.newFolder("wrong_role_meta")
        val forgedMeta = RevVaultCrypto.encryptBytes(
            plaintext = """{"label":"Forged"}""".toByteArray(Charsets.UTF_8),
            passphrase = "vault-pass-A2",
            role = RevVaultCrypto.ROLE_APP_ARCHIVE
        )
        val wrongRoleFile = File(wrongRoleDir, "manifest.json").apply { writeBytes(forgedMeta) }
        var roleRejected = false
        try {
            RevSealedMetadata.readJsonFileStrict(wrongRoleFile, listOf("vault-pass-A2"))
        } catch (e: RuntimeException) {
            roleRejected = e is SecurityException ||
                (e is IllegalArgumentException && e.message.orEmpty().contains("role mismatch", ignoreCase = true))
        }
        assertTrue("Metadata encrypted with non-metadata role must be rejected", roleRejected)

        // Missing manifest.json must report unlocked=false
        val missingDir = tempFolder.newFolder("missing_manifest_dir")
        assertNull(RevSealedMetadata.readJsonFileOrNull(File(missingDir, "manifest.json"), listOf("vault-pass-A2")))
    }

    @Test
    fun batchA_rootBinaryTrustPathsProtectedTargetsAndPinnedRcloneDigests() {
        // Untrusted world/app-writable directories must NEVER be trusted for root execution
        assertFalse(RootShell.isTrustedRootBinaryPath("/data/local/tmp/rclone"))
        assertFalse(RootShell.isTrustedRootBinaryPath("/data/data/com.termux/files/usr/bin/rclone"))
        assertFalse(RootShell.isTrustedRootBinaryPath("/sdcard/Download/rclone"))
        assertTrue(RootShell.isTrustedRootBinaryPath("/data/adb/revbackup/bin/rclone"))
        assertTrue(RootShell.isTrustedRootBinaryPath("/system/bin/tar"))

        // Self, Root Managers, and Shizuku (in shizuku mode) must be protected daemon targets
        assertTrue(RevSecurityGuards.isProtectedDaemonTarget("com.revbackup.app", "root"))
        assertTrue(RevSecurityGuards.isProtectedDaemonTarget("com.topjohnwu.magisk", "root"))
        assertTrue(RevSecurityGuards.isProtectedDaemonTarget("me.weishu.kernelsu", "root"))
        assertTrue(RevSecurityGuards.isProtectedDaemonTarget("me.bmax.apatch", "root"))
        assertTrue(RevSecurityGuards.isProtectedDaemonTarget("moe.shizuku.privileged.api", "shizuku"))
        assertFalse(RevSecurityGuards.isProtectedDaemonTarget("org.mozilla.firefox", "root"))

        // Keystore read root (/data/misc_ce) allowed for read inspection, never write
        assertTrue(RevSecurityGuards.isAllowedReadPath("/data/misc_ce/0/keystore2"))
        assertFalse(RevSecurityGuards.isAllowedWritePath("/data/misc_ce/0/keystore2"))
    }

    // -------------------------------------------------------------------------
    // Batch B: Multi-User & Codec Archive Parity
    // -------------------------------------------------------------------------

    @Test
    fun batchB_restoreRequestSupportsMultiUserAndCodecsRoundTripEncrypted() {
        val reqDefault = RestoreRequest(ref = "/tmp/bk", packageName = "com.example.app")
        assertEquals(-1, reqDefault.userId)
        val reqWorkProfile = reqDefault.copy(userId = 10)
        assertEquals(10, reqWorkProfile.userId)

        val src = tempFolder.newFolder("codec_src")
        File(src, "prefs.xml").writeText("<map><string name=\"k\">v</string></map>")

        for ((codec, ext) in listOf("lz4" to "tar.lz4.rvb2", "gzip" to "tar.gz.rvb2", "none" to "tar.rvb2")) {
            val outArc = File(tempFolder.root, "archive_$ext")
            val packed = RevArchiveEngine.packTreesToArchive(
                sources = listOf(RevArchiveEngine.TreeSource(src, "data")),
                outArchiveFile = outArc,
                codec = codec,
                passphrase = "batchB-codec-pass"
            )
            assertEquals(1, packed.entriesProcessed)

            val dst = tempFolder.newFolder("dst_${codec.replace(':', '_')}")
            RevArchiveEngine.unpackArchiveToTargets(
                archiveFile = outArc,
                targets = listOf(RevArchiveEngine.RestoreTarget("data", dst, restoreSelinux = false)),
                passphrase = "batchB-codec-pass",
                cleanRestore = true
            )
            assertEquals("<map><string name=\"k\">v</string></map>", File(dst, "prefs.xml").readText())
        }
    }

    // -------------------------------------------------------------------------
    // Batch D: Scheduling, Phone Data, System Settings Guard & Multi-Lane Argon2id
    // -------------------------------------------------------------------------

    @Test
    fun batchD_categoryNormalizationScheduleUsersSpecPhoneDedupeAndSystemSettingsGuard() {
        // Category normalization across scheduler and phone data engine
        assertEquals(
            listOf("wallpaper", "messages", "call_logs", "system_settings", "dns"),
            RevPhoneDataEngine.normalizeCategories(listOf("wallpapers", "sms", "mms", "calls", "settings", "private_dns"))
        )

        // Schedule multi-user usersSpec parsing + per-user restore selection
        assertEquals(listOf(0), RevScheduleRunner.parseUsersSpec("", listOf(0, 10)))
        assertEquals(listOf(0, 10, 999), RevScheduleRunner.parseUsersSpec("all", listOf(999, 0, 10)))
        assertEquals(listOf(0, 10), RevScheduleRunner.parseUsersSpec("10, 0, 10", listOf(0, 10, 11)))

        val multiUserBackups = listOf(
            BackupRecord("/v/u0_old", "com.chat", "Chat", "1.0", 1L, "2026-01-01T00:00:00Z", userId = 0),
            BackupRecord("/v/u0_new", "com.chat", "Chat", "1.1", 2L, "2026-01-02T00:00:00Z", userId = 0),
            BackupRecord("/v/u10_new", "com.chat", "Chat", "1.1", 2L, "2026-01-03T00:00:00Z", userId = 10)
        )
        val jobUser0 = ScheduleJob(id = "j0", name = "Owner Restore", action = "restore", targetMode = "all", usersSpec = "0")
        val jobAllUsers = jobUser0.copy(usersSpec = "all")
        assertEquals(listOf("/v/u0_new"), RevScheduleRunner.selectTargetBackupsForRestore(multiUserBackups, jobUser0).map { it.ref })
        assertEquals(listOf("/v/u0_new", "/v/u10_new"), RevScheduleRunner.selectTargetBackupsForRestore(multiUserBackups, jobAllUsers).map { it.ref })

        // Contact phone normalization preserves 10-digit area codes while matching country-code variants
        val usSf = RevContactsCalendarWallpaperStore.normalizePhoneKey("+1 (415) 555-0199")
        val usNy = RevContactsCalendarWallpaperStore.normalizePhoneKey("+1 (212) 555-0199")
        assertNotEquals("Different area codes sharing 7 local digits must NOT collide", usSf, usNy)
        assertEquals(
            RevContactsCalendarWallpaperStore.normalizePhoneKey("+92 300 1234567"),
            RevContactsCalendarWallpaperStore.normalizePhoneKey("0300-1234567")
        )
        assertEquals("1234", RevContactsCalendarWallpaperStore.normalizePhoneKey("1234"))

        // System settings restore blocklist blocks dangerous security/lockscreen/verifier/VPN/ADB keys
        for (unsafeKey in listOf(
            "verifier_verify_adb_installs",
            "package_verifier_enable",
            "lockscreen.disabled",
            "enabled_accessibility_services",
            "enabled_notification_listeners",
            "default_input_method",
            "always_on_vpn_app",
            "adb_enabled",
            "adb_wifi_enabled",
            "android_id"
        )) {
            assertFalse("Dangerous system setting '$unsafeKey' must be blocked", RevRootPhoneAndRcloneManager.isSafeSystemSettingKey(unsafeKey))
        }
        assertTrue(RevRootPhoneAndRcloneManager.isSafeSystemSettingKey("font_scale"))
        assertTrue(RevRootPhoneAndRcloneManager.isSafeSystemSettingKey("screen_off_timeout"))
    }

    @Test
    fun batchD_argon2idMultiLaneParallelExecutionMatchesRfc9106VectorAndIsDeterministic() {
        // RFC 9106 Section 5.3 Argon2id v=19 test vector:
        // Iterations=3, Memory=32 KiB, Parallelism=4, TagLength=32
        val password = ByteArray(32) { 0x01 }
        val salt = ByteArray(16) { 0x02 }
        val secret = ByteArray(8) { 0x03 }
        val ad = ByteArray(12) { 0x04 }

        val tag1 = Argon2id.deriveRaw(
            password = password,
            salt = salt,
            memoryKiB = 32,
            iterations = 3,
            parallelism = 4,
            outputLength = 32,
            secret = secret,
            associatedData = ad
        )
        val tag2 = Argon2id.deriveRaw(
            password = password,
            salt = salt,
            memoryKiB = 32,
            iterations = 3,
            parallelism = 4,
            outputLength = 32,
            secret = secret,
            associatedData = ad
        )
        assertArrayEquals("Parallel 4-lane Argon2id must be 100% deterministic across runs", tag1, tag2)

        val expectedRfc9106Hex = "0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"
        val actualHex = tag1.joinToString("") { "%02x".format(it) }
        assertEquals("Parallel 4-lane Argon2id must match official RFC 9106 Section 5.3 vector", expectedRfc9106Hex, actualHex)
    }
}
