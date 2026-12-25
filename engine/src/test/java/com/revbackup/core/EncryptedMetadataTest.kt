package com.revbackup.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.revbackup.core.api.EngineEnvironment
import com.revbackup.core.archive.RevFolderIncrementalEngine
import com.revbackup.core.crypto.RevSealedMetadata
import com.revbackup.core.crypto.RevVaultCrypto
import com.revbackup.core.engine.backup.BackupHealthScanner
import com.revbackup.core.engine.vault.RevVaultBrowserEngine
import com.revbackup.core.engine.vault.RevVaultStore
import com.revbackup.core.sba.LocalMetadata
import com.revbackup.core.sba.SbaContainerFormat
import com.revbackup.core.sba.SbaLayoutManager
import com.revbackup.core.sba.SbaPartMetadata
import com.revbackup.core.sba.SbaPermissionState
import com.revbackup.core.store.BackupKind
import com.revbackup.core.store.BackupRetentionStrategy
import com.revbackup.core.store.PartStatus
import com.revbackup.core.store.UnifiedAppMeta
import com.revbackup.core.store.UnifiedBackupPart
import com.revbackup.core.store.UnifiedManifest
import com.revbackup.core.store.UnifiedManifestCodec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EncryptedMetadataTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newStore(name: String): RevVaultStore {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val stateDir = tempFolder.newFolder("${name}_state")
        val backupsRoot = tempFolder.newFolder("${name}_backups")
        return RevVaultStore(
            EngineEnvironment(
                appContext = ctx,
                stateDir = stateDir,
                defaultBackupRoot = backupsRoot
            )
        )
    }

    private fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    @Test
    fun passwordRoundTrip_encryptsSbaMetadataManifestAndFileIndexWithZeroPlaintext() = runBlocking {
        val store = newStore("pass_rt")
        val pass = "VaultPass!Strong#2026"

        // 1. SBA metadata.json with password
        val sbaDir = SbaLayoutManager.allocateBackupDir(File(store.backupsRoot, "apps"), "com.private.chat")
        File(sbaDir, SbaContainerFormat.partFileName("com.private.chat", SbaContainerFormat.PART_APP))
            .writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x01, 0x02))
        val sbaMeta = LocalMetadata(
            packageName = "com.private.chat",
            name = "Private Chat Secret Label",
            versionCode = 42L,
            versionName = "4.2.0",
            ssaid = "feedface01234567",
            note = "My confidential backup note",
            permissions = listOf(SbaPermissionState("android.permission.READ_CONTACTS", true)),
            parts = mapOf(
                SbaContainerFormat.PART_APP to SbaPartMetadata(
                    backupDate = 1_765_000_000_000L,
                    backupSize = 6L,
                    isEncrypted = true,
                    encryptionMethod = SbaContainerFormat.ENC_AEGIS_256
                )
            )
        )
        val metaFile = SbaLayoutManager.writeMetadataAtomic(sbaDir, sbaMeta, passphrase = pass)
        assertTrue(RevSealedMetadata.isEncryptedMetadataFile(metaFile))
        assertTrue(RevSealedMetadata.isPasswordEncryptedMetadataFile(metaFile))
        val metaDiskText = String(metaFile.readBytes(), Charsets.ISO_8859_1)
        for (secret in listOf(
            "Private Chat Secret Label", "feedface01234567", "My confidential backup note",
            "READ_CONTACTS", "com.private.chat", pass
        )) {
            assertFalse("SBA metadata.json must not contain plaintext '$secret'", metaDiskText.contains(secret))
        }
        val readBackSba = SbaLayoutManager.readMetadata(sbaDir, passphrase = pass)
        assertEquals("Private Chat Secret Label", readBackSba.name)
        assertEquals("feedface01234567", readBackSba.ssaid)
        assertEquals("My confidential backup note", readBackSba.note)

        // 2. Unified manifest.json + note editing with password (no note.json or meta.rvb2)
        val uniDir = store.unifiedStore.allocateBackupDir(BackupKind.APP, "com.private.wallet")
        val arc = File(uniDir, "apk.zip.rvb2").apply { writeBytes(byteArrayOf(0x52, 0x56, 0x42, 0x32, 0x01)) }
        val nowMs = System.currentTimeMillis()
        store.unifiedStore.commitBackup(
            dir = uniDir,
            manifest = UnifiedManifest(
                backupId = uniDir.name,
                ref = uniDir.absolutePath,
                kind = BackupKind.APP,
                scopeId = "com.private.wallet",
                title = "Secret Hardware Wallet",
                createdAt = UnifiedManifestCodec.formatMsToIso(nowMs),
                createdAtMs = nowMs,
                encrypted = true,
                sizeBytes = arc.length(),
                parts = listOf(UnifiedBackupPart("apk", arc.name, "", arc.length(), PartStatus.SUCCESS)),
                note = "Initial secret note",
                appMeta = UnifiedAppMeta(packageName = "com.private.wallet", versionName = "9.0", versionCode = 90L)
            ),
            passphrase = pass
        )
        val mfFile = File(uniDir, "manifest.json")
        assertTrue(RevSealedMetadata.isPasswordEncryptedMetadataFile(mfFile))
        assertFalse(File(uniDir, "meta.rvb2").exists())
        assertFalse(File(uniDir, "note.json").exists())
        assertFalse(String(mfFile.readBytes(), Charsets.ISO_8859_1).contains("Secret Hardware Wallet"))

        assertTrue(store.unifiedStore.setNoteAndTags(uniDir.absolutePath, "Updated private note", listOf("finance"), explicitPassphrase = pass))
        assertFalse("note.json must never be written", File(uniDir, "note.json").exists())
        assertFalse(String(mfFile.readBytes(), Charsets.ISO_8859_1).contains("Updated private note"))
        val reloadedUni = store.unifiedStore.inspectBackup(uniDir.absolutePath, pass)
        assertNotNull(reloadedUni)
        assertTrue(reloadedUni!!.metadataUnlocked)
        assertTrue(reloadedUni.encrypted)
        assertEquals("Updated private note", reloadedUni.note)
        assertEquals(listOf("finance"), reloadedUni.tags)

        // 3. Incremental folder manifest.json + file_index.json encrypted with password
        val srcFolder = tempFolder.newFolder("secret_docs").apply {
            File(this, "tax_return_2026.pdf").writeText("top-secret-tax-content")
        }
        val incRes = RevFolderIncrementalEngine.createUnifiedIncrementalBackup(
            sourceDir = srcFolder,
            unifiedStore = store.unifiedStore,
            passphrase = pass,
            compression = "gzip"
        )
        val incManifestFile = File(incRes.outDir, "manifest.json")
        val incIndexFile = File(incRes.outDir, "file_index.json")
        assertTrue(RevSealedMetadata.isPasswordEncryptedMetadataFile(incManifestFile))
        assertTrue(RevSealedMetadata.isPasswordEncryptedMetadataFile(incIndexFile))
        assertFalse(String(incManifestFile.readBytes(), Charsets.ISO_8859_1).contains("tax_return_2026.pdf"))
        assertFalse(String(incIndexFile.readBytes(), Charsets.ISO_8859_1).contains("tax_return_2026.pdf"))

        val restoreTarget = tempFolder.newFolder("restored_docs")
        val restoredCount = RevFolderIncrementalEngine.restoreIncrementalChain(
            ref = incRes.outDir.absolutePath,
            targetDir = restoreTarget,
            passphrase = pass
        )
        assertTrue(restoredCount >= 1)
        assertEquals("top-secret-tax-content", File(restoreTarget, "tax_return_2026.pdf").readText())
    }

    @Test
    fun noPasswordRoundTrip_obfuscatesOnDiskAndNeverLabelsAsEncrypted() = runBlocking {
        val store = newStore("nopass_rt")

        // 1. SBA no-password backup
        val sbaDir = SbaLayoutManager.allocateBackupDir(File(store.backupsRoot, "apps"), "com.open.notes")
        File(sbaDir, SbaContainerFormat.partFileName("com.open.notes", SbaContainerFormat.PART_APP))
            .writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x01, 0x02))
        val meta = LocalMetadata(
            packageName = "com.open.notes",
            name = "Open Notes App",
            versionCode = 7L,
            versionName = "1.7",
            note = "Plain backup note",
            parts = mapOf(
                SbaContainerFormat.PART_APP to SbaPartMetadata(
                    backupDate = 1_765_000_000_000L,
                    backupSize = 6L,
                    isEncrypted = false
                )
            )
        )
        val metaFile = SbaLayoutManager.writeMetadataAtomic(sbaDir, meta, passphrase = "")
        assertTrue(RevSealedMetadata.isEncryptedMetadataFile(metaFile))
        assertFalse("No-password metadata must NOT be marked password-encrypted", RevSealedMetadata.isPasswordEncryptedMetadataFile(metaFile))
        assertFalse(String(metaFile.readBytes(), Charsets.ISO_8859_1).contains("Open Notes App"))

        val dec = SbaLayoutManager.readMetadataResultOrNull(sbaDir)
        assertNotNull(dec)
        assertTrue(dec!!.second.usedAppObfuscationKey)
        assertEquals("Open Notes App", dec.first.name)

        val listed = store.unifiedStore.listAppBackups("com.open.notes")
        assertEquals(1, listed.size)
        assertFalse("No-password backup MUST NOT be labeled encrypted", listed.single().encrypted)
        assertTrue(listed.single().metadataUnlocked)
        assertEquals("Open Notes App", listed.single().label)

        // 2. Unified no-password backup
        val uniDir = store.unifiedStore.allocateBackupDir(BackupKind.APP, "com.open.calc")
        val arc = File(uniDir, "apk.zip").apply { writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04)) }
        val nowMs = System.currentTimeMillis()
        store.unifiedStore.commitBackup(
            dir = uniDir,
            manifest = UnifiedManifest(
                backupId = uniDir.name,
                ref = uniDir.absolutePath,
                kind = BackupKind.APP,
                scopeId = "com.open.calc",
                title = "Open Calculator",
                createdAt = UnifiedManifestCodec.formatMsToIso(nowMs),
                createdAtMs = nowMs,
                encrypted = false,
                sizeBytes = arc.length(),
                parts = listOf(UnifiedBackupPart("apk", arc.name, "", arc.length(), PartStatus.SUCCESS)),
                appMeta = UnifiedAppMeta(packageName = "com.open.calc", versionName = "2.0", versionCode = 2L)
            ),
            passphrase = ""
        )
        val mfFile = File(uniDir, "manifest.json")
        assertTrue(RevSealedMetadata.isEncryptedMetadataFile(mfFile))
        assertFalse(String(mfFile.readBytes(), Charsets.ISO_8859_1).contains("Open Calculator"))
        val calcRec = store.unifiedStore.listAppBackups("com.open.calc").single()
        assertFalse("No-password unified backup MUST NOT be labeled encrypted", calcRec.encrypted)
        assertTrue(calcRec.metadataUnlocked)
        assertEquals("Open Calculator", calcRec.label)
    }

    @Test
    fun wrongPasswordAndPlaintextRejected_noFallback() {
        val dir = tempFolder.newFolder("reject_test")
        val mfFile = File(dir, "manifest.json")
        RevSealedMetadata.writeJsonAtomic(mfFile, org.json.JSONObject().put("label", "Secret"), "RightPass#1")

        assertNull(RevSealedMetadata.readJsonFileOrNull(mfFile, listOf("WrongPass#2")))
        try {
            RevSealedMetadata.readJsonFileStrict(mfFile, listOf("WrongPass#2"))
            fail("Expected ERR_WRONG_PASSWORD")
        } catch (e: SecurityException) {
            assertTrue(e.message.orEmpty().contains("ERR_WRONG_PASSWORD"))
        }

        // Plain-text JSON file MUST be rejected (no plain-text fallback reader)
        val plainDir = tempFolder.newFolder("plain_dir")
        val plainMf = File(plainDir, "manifest.json").apply {
            writeText("""{"package":"com.plain","label":"Plain"}""")
        }
        assertNull(UnifiedManifestCodec.fromDirectory(plainDir))
        assertNull(RevSealedMetadata.readJsonFileOrNull(plainMf, listOf("RightPass#1")))
        try {
            RevSealedMetadata.readJsonFileStrict(plainMf, listOf("RightPass#1"))
            fail("Expected plain-text rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun lockedEntryListing_showsBackupWithoutPasswordAndCleanupRetentionHealthScanDoNotDeleteIt() = runBlocking {
        val store = newStore("locked_list")
        val browser = RevVaultBrowserEngine(store)
        val foreignPass = "ImportedFromOldPhone!2026"

        // Create password-encrypted SBA backup + password-encrypted Unified backup
        // WITHOUT storing foreignPass in RevVaultStore (simulates reinstall / phone import)
        val sbaDir = File(store.backupsRoot, "apps/com.imported.sba/20261115-083000-AB").apply { mkdirs() }
        File(sbaDir, SbaContainerFormat.partFileName("com.imported.sba", SbaContainerFormat.PART_APP))
            .writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x01, 0x02))
        SbaLayoutManager.writeMetadataAtomic(
            sbaDir,
            LocalMetadata(
                packageName = "com.imported.sba",
                name = "Imported SBA App",
                versionCode = 11L,
                versionName = "1.1",
                parts = mapOf(
                    SbaContainerFormat.PART_APP to SbaPartMetadata(
                        backupDate = 1_763_195_400_000L,
                        backupSize = 6L,
                        isEncrypted = true,
                        encryptionMethod = SbaContainerFormat.ENC_AEGIS_256
                    )
                )
            ),
            passphrase = foreignPass
        )

        val uniDir = File(store.backupsRoot, "apps/com.imported.uni/20261116_094500").apply { mkdirs() }
        File(uniDir, "apk.zip.rvb2").writeBytes(byteArrayOf(0x52, 0x56, 0x42, 0x32, 0x04, 0x01))
        RevSealedMetadata.writeJsonAtomic(
            File(uniDir, "manifest.json"),
            org.json.JSONObject()
                .put("kind", "APP")
                .put("package", "com.imported.uni")
                .put("label", "Imported Unified App")
                .put("created_at", "2026-11-16T09:45:00Z")
                .put("encrypted", true)
                .put("archive_file", "apk.zip.rvb2"),
            foreignPass
        )

        // 1. Listing MUST include both locked entries with package name from folder & date
        val listed = store.unifiedStore.listAppBackups()
        val sbaRec = listed.firstOrNull { it.packageName == "com.imported.sba" }
        val uniRec = listed.firstOrNull { it.packageName == "com.imported.uni" }
        assertNotNull("Locked SBA backup must be listed", sbaRec)
        assertNotNull("Locked Unified backup must be listed", uniRec)
        assertTrue(sbaRec!!.encrypted)
        assertFalse(sbaRec.metadataUnlocked)
        assertTrue("Date should be parsed from SBA folder name", sbaRec.createdAt.startsWith("2026-11-15T08:30:00Z"))
        assertTrue(uniRec!!.encrypted)
        assertFalse(uniRec.metadataUnlocked)
        assertTrue("Date should be parsed from Unified folder name", uniRec.createdAt.startsWith("2026-11-16T09:45:00Z"))

        // 2. Detail info without password -> unlocked=false; wrong password -> throws; right password -> unlocked=true
        val lockedInfo = browser.getLocalBackupDetailInfo(sbaDir.absolutePath, "")
        assertNotNull(lockedInfo)
        assertFalse(lockedInfo!!.unlocked)
        assertEquals("com.imported.sba", lockedInfo.packageName)

        try {
            browser.getLocalBackupDetailInfo(sbaDir.absolutePath, "BadPassword!")
            fail("Expected ERR_WRONG_PASSWORD when unlocking detail with wrong password")
        } catch (e: SecurityException) {
            assertTrue(e.message.orEmpty().contains("ERR_WRONG_PASSWORD"))
        }

        val unlockedInfo = browser.getLocalBackupDetailInfo(sbaDir.absolutePath, foreignPass)
        assertNotNull(unlockedInfo)
        assertTrue(unlockedInfo!!.unlocked)
        assertEquals("Imported SBA App", unlockedInfo.label)

        // 3. Cleanup, SbaLayoutManager.cleanupIfInvalid, Retention, and BackupHealthScanner MUST NOT delete or flag locked backups!
        assertEquals(0, store.unifiedStore.cleanupIncompleteBackups())
        assertFalse("cleanupIfInvalid must NOT delete locked SBA backup", SbaLayoutManager.cleanupIfInvalid(sbaDir))
        assertTrue(sbaDir.exists())
        assertTrue(uniDir.exists())

        // Even with aggressive Single / Dated retention, locked backups are preserved
        val prunedSba = store.unifiedStore.applyRetention(
            BackupKind.APP,
            "com.imported.sba",
            BackupRetentionStrategy.Dated(maxAgeDays = 1),
            nowMs = System.currentTimeMillis() + 365L * 86_400_000L
        )
        val prunedUni = store.unifiedStore.applyRetention(
            BackupKind.APP,
            "com.imported.uni",
            BackupRetentionStrategy.Dated(maxAgeDays = 1),
            nowMs = System.currentTimeMillis() + 365L * 86_400_000L
        )
        assertEquals(0, prunedSba)
        assertEquals(0, prunedUni)
        assertTrue("Locked SBA backup must survive retention", sbaDir.exists())
        assertTrue("Locked Unified backup must survive retention", uniDir.exists())

        val incomplete = BackupHealthScanner.detectIncompleteBackupFolders(store)
        assertTrue(
            "Locked backups must NEVER be flagged incomplete: $incomplete",
            incomplete.none { it.contains("com.imported.sba") || it.contains("com.imported.uni") }
        )
    }

    @Test
    fun noPasswordDerivedValueInAnyFileOrDecryptedMetadata() {
        val dir = tempFolder.newFolder("no_pass_hash")
        val pass = "UniqueSecretPassphrase#8842"
        val rawSha = sha256Hex(pass)
        val oldTaggedSha = sha256Hex("SBA-PASS-HASH-v1:$pass")

        val meta = LocalMetadata(
            packageName = "com.zero.leak",
            name = "Zero Leak",
            versionCode = 1L,
            versionName = "1.0",
            parts = mapOf(
                SbaContainerFormat.PART_DAT to SbaPartMetadata(
                    backupDate = 1_765_000_000_000L,
                    backupSize = 512L,
                    isEncrypted = true,
                    encryptionMethod = SbaContainerFormat.ENC_AEGIS_256
                )
            )
        )
        val plainJson = String(meta.toJsonBytes(), Charsets.UTF_8)
        assertFalse(plainJson.contains("passwordHash"))
        assertFalse(plainJson.contains(rawSha, ignoreCase = true))
        assertFalse(plainJson.contains(oldTaggedSha, ignoreCase = true))
        assertFalse(plainJson.contains(pass))

        val metaFile = SbaLayoutManager.writeMetadataAtomic(dir, meta, passphrase = pass)
        val diskHex = metaFile.readBytes().joinToString("") { "%02x".format(it) }
        val diskAscii = String(metaFile.readBytes(), Charsets.ISO_8859_1)
        assertFalse(diskAscii.contains("passwordHash"))
        assertFalse(diskAscii.contains(rawSha, ignoreCase = true))
        assertFalse(diskAscii.contains(oldTaggedSha, ignoreCase = true))
        assertFalse(diskHex.contains(rawSha, ignoreCase = true))
        assertFalse(diskHex.contains(oldTaggedSha, ignoreCase = true))
    }

    @Test
    fun sba100KiBLimitEnforcedAgainstEncryptedSize() {
        val dir = tempFolder.newFolder("limit_100kib")

        // Build metadata whose plaintext is just below 100 KiB (102,380 bytes) so encrypted size
        // (plain + 63 bytes RVB2 framing) would exceed 102,400 bytes -> must be rejected.
        val base = LocalMetadata(
            packageName = "com.limit.test",
            name = "Limit",
            versionCode = 1L,
            versionName = "1.0",
            note = ""
        )
        val overhead = base.toJsonBytes().size
        val tooLargeNoteLen = SbaContainerFormat.MAX_LOCAL_METADATA_BYTES - overhead - 20
        val tooLargeMeta = base.copy(note = "a".repeat(tooLargeNoteLen))
        try {
            SbaLayoutManager.writeMetadataAtomic(dir, tooLargeMeta, passphrase = "LimitPass!1")
            fail("Expected metadata whose encrypted size > 100 KiB to be rejected")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("100 KiB"))
        }

        // Exact max plain bytes fits inside 100 KiB encrypted!
        val fittingNoteLen = SbaLayoutManager.MAX_LOCAL_METADATA_PLAIN_BYTES - overhead
        val fittingMeta = base.copy(note = "b".repeat(fittingNoteLen))
        val written = SbaLayoutManager.writeMetadataAtomic(dir, fittingMeta, passphrase = "LimitPass!1")
        assertTrue(
            "Encrypted metadata.json (${written.length()} B) must be <= ${SbaContainerFormat.MAX_LOCAL_METADATA_BYTES} B",
            written.length() <= SbaContainerFormat.MAX_LOCAL_METADATA_BYTES.toLong()
        )
        val parsed = SbaLayoutManager.readMetadata(dir, passphrase = "LimitPass!1")
        assertEquals(fittingNoteLen, parsed.note.length)
    }

    @Test
    fun listingManyBackupsReusesSessionAndKdfCacheWithoutRunningArgon2PerBackup() {
        val prevDeriver = RevVaultCrypto.argon2idDeriver
        val argonCalls = AtomicInteger(0)
        RevVaultCrypto.clearSessionCache()
        RevVaultCrypto.argon2idDeriver = { pass, salt ->
            argonCalls.incrementAndGet()
            val md = MessageDigest.getInstance("SHA-256")
            md.update(String(pass).toByteArray(Charsets.UTF_8))
            md.update(salt)
            md.digest().copyOf(32)
        }
        try {
            val count = 25
            val pass = "FastBatchListingPass#42"
            val encDirs = (1..count).map { i ->
                tempFolder.newFolder("batch_enc_$i").also { d ->
                    RevSealedMetadata.writeJsonAtomic(
                        File(d, "manifest.json"),
                        org.json.JSONObject().put("package", "com.batch.enc$i").put("label", "App $i"),
                        pass
                    )
                }
            }
            val plainDirs = (1..count).map { i ->
                tempFolder.newFolder("batch_nopass_$i").also { d ->
                    RevSealedMetadata.writeJsonAtomic(
                        File(d, "manifest.json"),
                        org.json.JSONObject().put("package", "com.batch.plain$i").put("label", "Plain $i"),
                        ""
                    )
                }
            }

            // All 25 password-encrypted + 25 no-password writes should have called Argon2id at most twice (1 per key)!
            assertTrue("Expected <= 2 Argon2id derivations across 50 writes, got ${argonCalls.get()}", argonCalls.get() <= 2)

            val beforeReadCalls = argonCalls.get()
            encDirs.forEach { d ->
                val dec = RevSealedMetadata.readJsonFileStrict(File(d, "manifest.json"), listOf(pass))
                assertTrue(dec.json.optString("label").startsWith("App "))
            }
            plainDirs.forEach { d ->
                val dec = RevSealedMetadata.readJsonFileStrict(File(d, "manifest.json"), emptyList())
                assertTrue(dec.usedAppObfuscationKey)
                assertTrue(dec.json.optString("label").startsWith("Plain "))
            }
            val readDerivations = argonCalls.get() - beforeReadCalls
            assertTrue(
                "Reading 50 backups must reuse cached keys (expected <= 1 Argon2id call, got $readDerivations)",
                readDerivations <= 1
            )
        } finally {
            RevVaultCrypto.argon2idDeriver = prevDeriver
            RevVaultCrypto.clearSessionCache()
        }
    }
}
