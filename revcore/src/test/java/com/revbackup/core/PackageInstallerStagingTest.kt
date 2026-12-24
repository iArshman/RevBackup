package com.revbackup.core

import android.content.pm.PackageInstaller
import android.system.OsConstants
import com.revbackup.core.daemon.RevDaemonBinderFastOps
import com.revbackup.core.installer.ApkBundleImporter
import com.revbackup.core.installer.PackageInstallerErrorMapper
import com.revbackup.core.privilege.SecurityValidators
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PackageInstallerStagingTest {

    @Test
    fun `raw sba app file is treated as base apk and staged with apk extension`() {
        val rawApp = File("/storage/emulated/0/RevBackup/apps/com.miniclip.eightballpool/20261223-100000-AB/com.miniclip.eightballpool.app")
        val splitArm = File("/tmp/arm64_v8a.apk")
        val splitLang = File("/tmp/split_config.en.apk")

        assertTrue(RevDaemonBinderFastOps.isBaseApkFileName(rawApp.name))
        assertTrue(RevDaemonBinderFastOps.isBaseApkFileName("base.apk"))
        assertTrue(RevDaemonBinderFastOps.isBaseApkFileName("base-master.apk"))
        assertTrue(RevDaemonBinderFastOps.isBaseApkFileName("base_1.apk"))
        assertFalse(RevDaemonBinderFastOps.isBaseApkFileName(splitArm.name))
        assertFalse(RevDaemonBinderFastOps.isBaseApkFileName(splitLang.name))

        val sorted = RevDaemonBinderFastOps.sortApkFilesBaseFirst(listOf(splitLang, splitArm, rawApp))
        assertEquals(listOf(rawApp, splitArm, splitLang), sorted)

        assertEquals("0_base.apk", RevDaemonBinderFastOps.resolveSessionStageName(0, sorted[0]))
        assertEquals("1_arm64_v8a.apk", RevDaemonBinderFastOps.resolveSessionStageName(1, sorted[1]))
        assertEquals("2_split_config.en.apk", RevDaemonBinderFastOps.resolveSessionStageName(2, sorted[2]))
        assertEquals("0_custom_split.apk", RevDaemonBinderFastOps.resolveSessionStageName(0, File("/tmp/custom_split")))
    }

    @Test
    fun `socket fd never falls through to raw auto close output stream`() {
        assertEquals(
            RevDaemonBinderFastOps.OpenWriteDisposition.PLATFORM_SESSION,
            RevDaemonBinderFastOps.classifyOpenWriteDisposition(
                hasPlatformSession = true,
                isSocketFd = true,
                hasFileBridgeStream = false
            )
        )
        assertEquals(
            RevDaemonBinderFastOps.OpenWriteDisposition.FILE_BRIDGE_STREAM,
            RevDaemonBinderFastOps.classifyOpenWriteDisposition(
                hasPlatformSession = false,
                isSocketFd = true,
                hasFileBridgeStream = true
            )
        )
        assertEquals(
            RevDaemonBinderFastOps.OpenWriteDisposition.FALLBACK_TO_SHELL,
            RevDaemonBinderFastOps.classifyOpenWriteDisposition(
                hasPlatformSession = false,
                isSocketFd = true,
                hasFileBridgeStream = false
            )
        )
        assertEquals(
            RevDaemonBinderFastOps.OpenWriteDisposition.RAW_FD_STREAM,
            RevDaemonBinderFastOps.classifyOpenWriteDisposition(
                hasPlatformSession = false,
                isSocketFd = false,
                hasFileBridgeStream = false
            )
        )
        assertTrue(RevDaemonBinderFastOps.isSocketFdMode(OsConstants.S_IFSOCK))
        assertFalse(RevDaemonBinderFastOps.isSocketFdMode(OsConstants.S_IFREG))
    }

    @Test
    fun `error mapper formats parse failed not apk clearly`() {
        val mapped = PackageInstallerErrorMapper.map(
            PackageInstaller.STATUS_FAILURE_INVALID,
            "INSTALL_PARSE_FAILED_NOT_APK: Failed to parse /data/app/vmdl1.tmp/0_base.apk"
        )
        assertTrue(mapped.contains("APK archive could not be parsed"))
        assertTrue(mapped.contains("INSTALL_PARSE_FAILED_NOT_APK"))
    }

    @Test
    fun `untrusted display names cannot escape staging directory`() {
        assertEquals("evil.apk", ApkBundleImporter.sanitizeImportedFileName("../../evil.apk"))
        assertEquals("payload.apks", ApkBundleImporter.sanitizeImportedFileName("..\\..\\dir\\payload.apks"))
        assertEquals("package.apk", ApkBundleImporter.sanitizeImportedFileName(".."))
        assertEquals("package.apk", ApkBundleImporter.sanitizeImportedFileName("."))
        assertEquals("package.apk", ApkBundleImporter.sanitizeImportedFileName(".hidden.apk"))
        assertEquals("package.apk", ApkBundleImporter.sanitizeImportedFileName("bad..name.apk"))
        assertEquals("package.apk", ApkBundleImporter.sanitizeImportedFileName("   \u0000  "))
        assertEquals("RevBackup_v1.0.2.apk", ApkBundleImporter.sanitizeImportedFileName("RevBackup v1.0.2.apk"))
    }

    @Test
    fun `obb destination rejects non package names and traversal`() {
        assertTrue(ApkBundleImporter.isValidObbPackage("com.example.game"))
        assertFalse(ApkBundleImporter.isValidObbPackage(".."))
        assertFalse(ApkBundleImporter.isValidObbPackage("a.b/../c"))
        assertFalse(ApkBundleImporter.isValidObbPackage("game_bundle"))
        assertFalse(SecurityValidators.isValidPackageName(".."))
    }
}
