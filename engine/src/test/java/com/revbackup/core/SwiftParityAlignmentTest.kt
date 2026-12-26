package com.revbackup.core

import com.revbackup.core.daemon.InstallSourceVerifier
import com.revbackup.core.daemon.RevDaemonInstallerProxyHelper
import com.revbackup.core.daemon.computeBinderInstallFlags
import com.revbackup.core.installer.ApkRestoreDiagnostics
import com.revbackup.core.model.AppEngineConfig
import com.revbackup.core.sba.LocalMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SwiftParityAlignmentTest {

    @Test
    fun localMetadata_oldJsonWithoutNewFields_parsesCleanly() {
        val oldJson = """{"packageName":"com.example.old","name":"Old App","versionCode":42,"versionName":"1.0"}"""
        val meta = LocalMetadata.parse(oldJson.toByteArray(Charsets.UTF_8))
        assertEquals("com.example.old", meta.packageName)
        assertEquals(42L, meta.versionCode)
        assertNull(meta.netpolicyRestrictBackground)
        assertNull(meta.netpolicyWhitelist)
        assertNull(meta.netpolicyUidMask)
        assertTrue(meta.magiskDenyList.isEmpty())
    }

    @Test
    fun localMetadata_newNetpolicyAndDenyList_roundTrips() {
        val original = LocalMetadata(
            packageName = "com.example.app",
            name = "Example",
            versionCode = 100L,
            versionName = "2.0",
            netpolicyRestrictBackground = true,
            netpolicyWhitelist = false,
            netpolicyUidMask = 1,
            magiskDenyList = listOf("com.example.app", "com.example.app:remote")
        )
        val parsed = LocalMetadata.parse(original.toJsonBytes())
        assertEquals(true, parsed.netpolicyRestrictBackground)
        assertEquals(false, parsed.netpolicyWhitelist)
        assertEquals(1, parsed.netpolicyUidMask)
        assertEquals(listOf("com.example.app", "com.example.app:remote"), parsed.magiskDenyList)
    }

    @Test
    fun installSourceVerifier_evaluatesAllCases() {
        assertNull(
            InstallSourceVerifier.evaluateSourceMatch(
                expectedInstaller = "com.android.vending",
                initiatingPackage = "com.android.vending",
                installingPackage = "com.android.vending",
                legacyInstaller = "com.android.vending"
            )
        )
        val initMismatch = InstallSourceVerifier.evaluateSourceMatch(
            expectedInstaller = "com.android.vending",
            initiatingPackage = "com.android.shell",
            installingPackage = "com.android.vending",
            legacyInstaller = "com.android.vending"
        )
        assertNotNull(initMismatch)
        assertTrue(initMismatch!!.contains("initiating=com.android.shell"))

        val legacyMismatch = InstallSourceVerifier.evaluateSourceMatch(
            expectedInstaller = "com.android.vending",
            initiatingPackage = null,
            installingPackage = null,
            legacyInstaller = "com.android.shell"
        )
        assertNotNull(legacyMismatch)
        assertTrue(legacyMismatch!!.contains("installer=com.android.shell"))
    }

    @Test
    fun filterMismatchedVersionSplits_excludesOnlyMismatch() {
        val splits = listOf(
            "split_config.arm64_v8a.apk" to File("a.apk"),
            "split_config.en.apk" to File("b.apk"),
            "split_config.xxhdpi.apk" to File("c.apk")
        )
        val versions = mapOf("a.apk" to 10L, "b.apk" to 9L, "c.apk" to null)
        val (kept, warnings) = ApkRestoreDiagnostics.filterMismatchedVersionSplits(
            baseVersionCode = 10L,
            splitEntries = splits,
            readVersionCode = { versions[it.name] }
        )
        assertEquals(listOf("split_config.arm64_v8a.apk", "split_config.xxhdpi.apk"), kept.map { it.first })
        assertEquals(1, warnings.size)
        assertTrue(warnings[0].contains("split_config.en.apk"))
    }

    @Test
    fun extractFailingSplitName_ignoresBaseAndFindsSplit() {
        val splits = listOf("split_config.arm64_v8a.apk", "split_config.en.apk")
        assertEquals(
            "split_config.en.apk",
            ApkRestoreDiagnostics.extractFailingSplitName(
                "INSTALL_PARSE_FAILED_NOT_APK: Failed to parse split_config.en.apk",
                splits
            )
        )
        assertNull(
            ApkRestoreDiagnostics.extractFailingSplitName(
                "INSTALL_FAILED_NO_MATCHING_ABIS: base.apk",
                splits
            )
        )
    }

    @Test
    fun abiDiagnostic_readsZipLibEntries() {
        val tmp = File.createTempFile("abi_test_", ".apk")
        try {
            ZipOutputStream(FileOutputStream(tmp)).use { zos ->
                zos.putNextEntry(ZipEntry("lib/armeabi-v7a/libnative.so"))
                zos.write(byteArrayOf(1, 2, 3))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("lib/arm64-v8a/libnative.so"))
                zos.write(byteArrayOf(1, 2, 3))
                zos.closeEntry()
            }
            val msg = ApkRestoreDiagnostics.formatAbiMismatchDetail(listOf(tmp), listOf("x86_64"))
            assertNotNull(msg)
            assertTrue(msg!!.contains("arm64-v8a"))
            assertTrue(msg.contains("armeabi-v7a"))
            assertTrue(msg.contains("x86_64"))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun resolveTargetInstaller_respectsPriority() {
        val forceCfg = AppEngineConfig(forcePlayStoreInstaller = true, spoofInstallerDefault = false)
        assertEquals("com.android.vending", forceCfg.resolveTargetInstaller(false, "org.fdroid.fdroid"))

        val defaultOff = AppEngineConfig(forcePlayStoreInstaller = false, spoofInstallerDefault = false)
        assertEquals("org.fdroid.fdroid", defaultOff.resolveTargetInstaller(false, "org.fdroid.fdroid"))
        assertEquals("com.android.vending", defaultOff.resolveTargetInstaller(true, "org.fdroid.fdroid"))
    }

    @Test
    fun appEngineConfig_swiftAlignedDefaults() {
        val cfg = AppEngineConfig()
        assertEquals(true, cfg.restoreSpecialDataDefault)
        assertEquals(true, cfg.includeMagiskDenyList)
        assertEquals(false, cfg.forcePlayStoreInstaller)
        assertEquals(false, cfg.includeSsaidDefault)
        assertEquals(false, cfg.allowBatchApkDowngrades)
        assertEquals(false, cfg.inPlaceApkDowngrades)
    }

    @Test
    fun computeBinderInstallFlags_strictInstallerOmitsPrivilegedFlags() {
        val strict = computeBinderInstallFlags(
            baseFlags = 0,
            allowDowngrade = true,
            grantRuntimePermissions = true,
            sdkInt = 35,
            strictInstallerCaller = true
        )
        assertEquals(0x00000002, strict) // ONLY INSTALL_REPLACE_EXISTING

        val privileged = computeBinderInstallFlags(
            baseFlags = 0,
            allowDowngrade = true,
            grantRuntimePermissions = true,
            sdkInt = 35,
            strictInstallerCaller = false
        )
        assertTrue((privileged and 0x00000002) != 0) // INSTALL_REPLACE_EXISTING
        assertTrue((privileged and 0x00000004) != 0) // INSTALL_ALLOW_TEST
        assertTrue((privileged and 0x00000080) != 0) // INSTALL_ALLOW_DOWNGRADE
        assertTrue((privileged and 0x00100000) != 0) // INSTALL_REQUEST_DOWNGRADE
        assertTrue((privileged and 0x00000100) != 0) // INSTALL_GRANT_ALL_REQUESTED_PERMISSIONS
        assertTrue((privileged and 0x01000000) != 0) // INSTALL_BYPASS_LOW_TARGET_SDK_BLOCK
    }

    @Test
    fun proxyHelper_extractsApkPathsFromArtClassLoaderAndPmPath() {
        val dump = """dalvik.system.PathClassLoader[DexPathList[[zip file "/data/app/~~abc123/com.revbackup.app-xyz==/base.apk", zip file "/data/app/~~abc123/com.revbackup.app-xyz==/split_config.arm64_v8a.apk"],nativeLibraryDirectories=[/data/app/~~abc123/com.revbackup.app-xyz==/lib/arm64]]]"""
        assertEquals(
            listOf(
                "/data/app/~~abc123/com.revbackup.app-xyz==/base.apk",
                "/data/app/~~abc123/com.revbackup.app-xyz==/split_config.arm64_v8a.apk"
            ),
            RevDaemonInstallerProxyHelper.extractApkPathsFromClassLoaderDump(dump)
        )

        val pmOut = "package:/data/app/~~abc/com.revbackup.app/base.apk\npackage:/data/app/~~abc/com.revbackup.app/split.apk\n"
        assertEquals(
            listOf(
                "/data/app/~~abc/com.revbackup.app/base.apk",
                "/data/app/~~abc/com.revbackup.app/split.apk"
            ),
            RevDaemonInstallerProxyHelper.parsePmPathOutput(pmOut)
        )

        val tmpApk = File.createTempFile("rev_host_", ".apk")
        try {
            assertEquals(
                tmpApk.absolutePath,
                RevDaemonInstallerProxyHelper.resolveHostClasspath(tmpApk.absolutePath)
            )
        } finally {
            tmpApk.delete()
        }
    }

    @Test
    fun resolveDatRestoreTargets_includesBothCeAndDeWhenDataSelectedAndDePresent() {
        val targets = com.revbackup.core.sba.resolveDatRestoreTargets(
            wantedKeys = setOf("apk", "data"),
            archivedEntries = setOf(
                com.revbackup.core.sba.SbaContainerFormat.DAT_ENTRY_CE,
                com.revbackup.core.sba.SbaContainerFormat.DAT_ENTRY_DE
            ),
            targetUserId = 0,
            pkg = "com.enflick.android.TextNow"
        )
        assertEquals(
            listOf(
                com.revbackup.core.sba.SbaContainerFormat.DAT_ENTRY_CE to "/data/user/0/com.enflick.android.TextNow",
                com.revbackup.core.sba.SbaContainerFormat.DAT_ENTRY_DE to "/data/user_de/0/com.enflick.android.TextNow"
            ),
            targets
        )
    }

    @Test
    fun resolveDatRestoreTargets_skipsDeForLegacyCeOnlyArchives() {
        val targets = com.revbackup.core.sba.resolveDatRestoreTargets(
            wantedKeys = setOf("apk", "data"),
            archivedEntries = setOf(com.revbackup.core.sba.SbaContainerFormat.DAT_ENTRY_CE),
            targetUserId = 0,
            pkg = "com.enflick.android.TextNow"
        )
        assertEquals(
            listOf(com.revbackup.core.sba.SbaContainerFormat.DAT_ENTRY_CE to "/data/user/0/com.enflick.android.TextNow"),
            targets
        )
    }
}
