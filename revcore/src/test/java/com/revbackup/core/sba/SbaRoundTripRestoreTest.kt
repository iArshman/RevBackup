package com.revbackup.core.sba

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import com.revbackup.core.api.EngineEnvironment
import com.revbackup.core.engine.RevVaultStore
import com.revbackup.core.installer.LocalPackageInstaller
import com.revbackup.core.model.BackupItemType
import com.revbackup.core.model.OperationRunStatus
import com.revbackup.core.model.PartOutcomeStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SbaRoundTripRestoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var env: EngineEnvironment
    private lateinit var store: RevVaultStore

    @Before
    fun setUp() {
        SbaTestCryptoBackend.install()
        context = ApplicationProvider.getApplicationContext()
        env = EngineEnvironment(appContext = context, stateDir = tmp.newFolder("state"))
        store = RevVaultStore(env)
        val extRoot = Environment.getExternalStorageDirectory()
        extRoot.mkdirs()
        ShadowStatFs.registerStats(extRoot.absolutePath, 100_000, 100_000, 100_000)
        val dataDir = Environment.getDataDirectory()
        dataDir.mkdirs()
        ShadowStatFs.registerStats(dataDir.absolutePath, 100_000, 100_000, 100_000)
    }

    @After
    fun tearDown() {
        SbaTestCryptoBackend.clear()
    }

    private fun sha256Hex(value: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun buildTarPayload(sourceDir: File): ByteArray {
        val out = ByteArrayOutputStream()
        SbaTarStream.writeDirectoryToStream(out, sourceDir, excludeCache = false)
        return out.toByteArray()
    }

    private fun createSampleTree(name: String, includeLongName: Boolean = false): File {
        val root = tmp.newFolder("src_$name")
        File(root, "files").mkdirs()
        File(root, "files/config.json").writeText("""{"mode":"$name","ok":true}""")
        File(root, "files/blob.bin").writeBytes(ByteArray(4096) { (it * 31 + name.hashCode()).toByte() })
        if (includeLongName) {
            val longName = "a".repeat(235) + ".dat"
            File(root, "files/$longName").writeText("long-filename-ok")
        }
        return root
    }

    private fun assertTreesEqual(expected: File, actual: File) {
        val expFiles = expected.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(expected).path }
        val actFiles = actual.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(actual).path }
        assertEquals("File set mismatch", expFiles.keys, actFiles.keys)
        for ((rel, ef) in expFiles) {
            assertArrayEquals("Content mismatch for $rel", ef.readBytes(), actFiles.getValue(rel).readBytes())
        }
    }

    @Test
    fun roundTripPlainZstdDefaultKeyAndUserPassword() {
        val modes = listOf(
            Triple("plain", 0, null),
            Triple("zstd", 1, null),
            Triple("default_key", 1, RevVaultStore.STANDARD_PORTABLE_VAULT_KEY),
            Triple("user_password", 1, "user-secret-1234")
        )
        for ((label, zstdLevel, pass) in modes) {
            val src = createSampleTree(label, includeLongName = (label == "plain"))
            val tarBytes = buildTarPayload(src)
            val archive = File(tmp.root, "$label.dat")
            SbaContainerWriter.write(
                outputFile = archive,
                entries = listOf(
                    SbaEntryInput(
                        name = SbaContainerFormat.DAT_ENTRY_CE,
                        data = tarBytes,
                        totalCount = 3L,
                        dirCount = 1L,
                        fileCount = 2L
                    )
                ),
                zstdLevel = zstdLevel,
                passphrase = pass
            )
            val dst = tmp.newFolder("dst_$label")
            SbaContainerReader.streamEntry(archive, SbaContainerFormat.DAT_ENTRY_CE, pass) { _, tarStream ->
                SbaTarStream.extractStreamToDirectory(tarStream, dst)
            }
            assertTreesEqual(src, dst)
        }
    }

    @Test
    fun sameVersionInstalledSkipsApkAndRestoresMediaAcrossModes() = runBlocking {
        val pkg = "deltazero.amarok.test"
        val fakeBaseApk = File(tmp.root, "installed_base.apk").apply {
            writeBytes("FAKE-APK-BYTES-123456".toByteArray())
        }
        val pi = PackageInfo().apply {
            packageName = pkg
            versionName = "1.2.4"
            @Suppress("DEPRECATION")
            versionCode = 124
            longVersionCode = 124L
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                sourceDir = fakeBaseApk.absolutePath
                publicSourceDir = fakeBaseApk.absolutePath
            }
        }
        shadowOf(context.packageManager).installPackage(pi)

        val modes = listOf(
            Triple("plain", 0, ""),
            Triple("zstd", 1, ""),
            Triple("default_key", 1, RevVaultStore.STANDARD_PORTABLE_VAULT_KEY),
            Triple("user_pass", 1, "pw-amarok-999")
        )
        val extRoot = Environment.getExternalStorageDirectory()
        val mediaTarget = File(extRoot, "Android/media/$pkg")
        val installer = LocalPackageInstaller(env)

        for ((label, zstdLevel, pass) in modes) {
            mediaTarget.deleteRecursively()
            val backupDir = tmp.newFolder("bkp_$label")
            val apkEntryBytes = fakeBaseApk.readBytes()
            val appArchive = File(backupDir, "$pkg.${SbaContainerFormat.PART_APP}")
            SbaContainerWriter.write(
                outputFile = appArchive,
                entries = listOf(
                    SbaEntryInput(name = "base.apk", data = apkEntryBytes, totalCount = 1L, fileCount = 1L)
                ),
                zstdLevel = 0,
                passphrase = null
            )

            val srcMedia = createSampleTree("med_$label")
            val medTar = buildTarPayload(srcMedia)
            val medArchive = File(backupDir, "$pkg.${SbaContainerFormat.PART_MED}")
            SbaContainerWriter.write(
                outputFile = medArchive,
                entries = listOf(
                    SbaEntryInput(name = SbaContainerFormat.PART_MED, data = medTar, totalCount = 3L, dirCount = 1L, fileCount = 2L)
                ),
                zstdLevel = zstdLevel,
                passphrase = pass.ifEmpty { null }
            )

            val meta = LocalMetadata(
                packageName = pkg,
                name = "Amarok Test",
                versionCode = 124L,
                versionName = "1.2.4",
                parts = mapOf(
                    SbaContainerFormat.PART_APP to SbaPartMetadata(
                        backupDate = 1000L,
                        backupSize = appArchive.length(),
                        sizeMirrored = apkEntryBytes.size.toLong(),
                        requiredMinAppVersion = 124L,
                        isEncrypted = false,
                        encryptionMethod = SbaContainerFormat.ENC_NONE
                    ),
                    SbaContainerFormat.PART_MED to SbaPartMetadata(
                        backupDate = 1000L,
                        backupSize = medArchive.length(),
                        sizeMirrored = medTar.size.toLong(),
                        requiredMinAppVersion = 124L,
                        isEncrypted = pass.isNotEmpty(),
                        encryptionMethod = if (pass.isNotEmpty()) SbaContainerFormat.ENC_AEGIS_256 else SbaContainerFormat.ENC_NONE,
                        passwordHash = if (pass.isNotEmpty()) sha256Hex(pass) else ""
                    )
                )
            )
            SbaLayoutManager.writeMetadataAtomic(backupDir, meta)

            val outcome = SbaLiveEngine.restoreAppLocalSba(
                store = store,
                dir = backupDir,
                passphrase = pass,
                selectedItems = setOf(BackupItemType.APK, BackupItemType.MEDIA),
                installer = installer,
                onProgress = { _, _, _ -> }
            ).getOrThrow()

            assertEquals("Expected SUCCESS for mode=$label, got summary=${outcome.summary}", OperationRunStatus.SUCCESS, outcome.runStatus)
            assertTrue("Expected APK skip message in summary=${outcome.summary}", outcome.summary.contains("Skipped APK install"))
            assertTreesEqual(srcMedia, mediaTarget)
        }
    }

    @Test
    fun failedDataPartSurfacesErrorCodeAndMessageInSummary() = runBlocking {
        val pkg = "deltazero.amarok.failtest"
        val backupDir = tmp.newFolder("bkp_fail")
        val srcMedia = createSampleTree("med_fail")
        val medTar = buildTarPayload(srcMedia)
        val medArchive = File(backupDir, "$pkg.${SbaContainerFormat.PART_MED}")
        SbaContainerWriter.write(
            outputFile = medArchive,
            entries = listOf(
                SbaEntryInput(name = SbaContainerFormat.PART_MED, data = medTar, totalCount = 3L, dirCount = 1L, fileCount = 2L)
            ),
            zstdLevel = 1,
            passphrase = "correct-password-xyz"
        )
        val meta = LocalMetadata(
            packageName = pkg,
            name = "Amarok Fail Test",
            versionCode = 124L,
            versionName = "1.2.4",
            parts = mapOf(
                SbaContainerFormat.PART_MED to SbaPartMetadata(
                    backupDate = 1000L,
                    backupSize = medArchive.length(),
                    sizeMirrored = medTar.size.toLong(),
                    requiredMinAppVersion = 124L,
                    isEncrypted = true,
                    encryptionMethod = SbaContainerFormat.ENC_AEGIS_256,
                    passwordHash = sha256Hex("correct-password-xyz")
                )
            )
        )
        SbaLayoutManager.writeMetadataAtomic(backupDir, meta)

        val outcome = SbaLiveEngine.restoreAppLocalSba(
            store = store,
            dir = backupDir,
            passphrase = "wrong-password-000",
            selectedItems = setOf(BackupItemType.MEDIA),
            installer = LocalPackageInstaller(env),
            onProgress = { _, _, _ -> }
        ).getOrThrow()

        assertEquals(OperationRunStatus.FAILED, outcome.runStatus)
        val failed = outcome.partResults.first { it.status == PartOutcomeStatus.FAILED }
        assertTrue("Summary must contain error code (${failed.errorCode}): ${outcome.summary}", outcome.summary.contains(failed.errorCode))
        assertTrue("Summary must contain MED label: ${outcome.summary}", outcome.summary.contains("MED:"))
    }
}
