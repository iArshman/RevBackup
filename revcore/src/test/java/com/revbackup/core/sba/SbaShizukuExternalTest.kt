package com.revbackup.core.sba

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SbaShizukuExternalTest {

    @Test
    fun candidateExternalPartPaths_rootReturnsKernelDirectDataMediaPaths() {
        val pkg = "com.example.game"
        assertEquals(
            listOf("/data/media/0/Android/data/$pkg"),
            SbaLiveEngine.candidateExternalPartPaths(isDaemonRoot = true, userId = 0, type = "data", pkg = pkg)
        )
        assertEquals(
            listOf("/data/media/0/Android/obb/$pkg"),
            SbaLiveEngine.candidateExternalPartPaths(isDaemonRoot = true, userId = 0, type = "obb", pkg = pkg)
        )
        assertEquals(
            listOf("/data/media/0/Android/media/$pkg"),
            SbaLiveEngine.candidateExternalPartPaths(isDaemonRoot = true, userId = 0, type = "media", pkg = pkg)
        )
        assertEquals(
            listOf("/data/media/10/Android/data/$pkg"),
            SbaLiveEngine.candidateExternalPartPaths(isDaemonRoot = true, userId = 10, type = "data", pkg = pkg)
        )
    }

    @Test
    fun candidateExternalPartPaths_shizukuReturnsEmulatedThenSdcardFallback() {
        val pkg = "com.example.game"
        assertEquals(
            listOf(
                "/storage/emulated/0/Android/data/$pkg",
                "/sdcard/Android/data/$pkg"
            ),
            SbaLiveEngine.candidateExternalPartPaths(isDaemonRoot = false, userId = 0, type = "data", pkg = pkg)
        )
        assertEquals(
            listOf(
                "/storage/emulated/0/Android/obb/$pkg",
                "/sdcard/Android/obb/$pkg"
            ),
            SbaLiveEngine.candidateExternalPartPaths(isDaemonRoot = false, userId = 0, type = "obb", pkg = pkg)
        )
        assertEquals(
            listOf(
                "/storage/emulated/0/Android/media/$pkg",
                "/sdcard/Android/media/$pkg"
            ),
            SbaLiveEngine.candidateExternalPartPaths(isDaemonRoot = false, userId = 0, type = "media", pkg = pkg)
        )
        assertEquals(
            listOf(
                "/storage/emulated/10/Android/obb/$pkg",
                "/sdcard/Android/obb/$pkg"
            ),
            SbaLiveEngine.candidateExternalPartPaths(isDaemonRoot = false, userId = 10, type = "obb", pkg = pkg)
        )
    }

    @Test
    fun candidateExternalPartPaths_blankInputsReturnEmptyList() {
        assertEquals(emptyList<String>(), SbaLiveEngine.candidateExternalPartPaths(false, 0, "", "com.example.app"))
        assertEquals(emptyList<String>(), SbaLiveEngine.candidateExternalPartPaths(true, 0, "data", ""))
    }

    @Test
    fun selectAccessibleExternalPath_prefersPrimaryAndFallsBackToSdcard() {
        val primary = SbaLiveEngine.ExternalPathProbe(
            path = "/storage/emulated/0/Android/data/com.foo",
            exists = true,
            isDirectory = true,
            readable = false,
            reason = "permission_denied"
        )
        val fallback = SbaLiveEngine.ExternalPathProbe(
            path = "/sdcard/Android/data/com.foo",
            exists = true,
            isDirectory = true,
            readable = true,
            fileCount = 4L,
            dirCount = 1L,
            totalBytes = 2048L
        )
        val selected = SbaLiveEngine.selectAccessibleExternalPath("data", listOf(primary, fallback))
        assertEquals("/sdcard/Android/data/com.foo", selected.selectedPath)
        assertEquals(4L, selected.fileCount)
        assertEquals(2048L, selected.totalBytes)
        assertEquals("", selected.skipReason)
    }

    @Test
    fun selectAccessibleExternalPath_reportsSkipReasonWhenInaccessibleOrMissing() {
        val denied1 = SbaLiveEngine.ExternalPathProbe(
            path = "/storage/emulated/0/Android/data/com.foo",
            exists = true,
            isDirectory = true,
            readable = false,
            reason = "permission_denied"
        )
        val denied2 = SbaLiveEngine.ExternalPathProbe(
            path = "/sdcard/Android/data/com.foo",
            exists = true,
            isDirectory = true,
            readable = false,
            reason = "permission_denied"
        )
        val deniedSel = SbaLiveEngine.selectAccessibleExternalPath("data", listOf(denied1, denied2))
        assertNull(deniedSel.selectedPath)
        assertEquals("ERR_EXT_INACCESSIBLE", deniedSel.skipCode)
        assertEquals("Android/data not accessible without root", deniedSel.skipReason)

        val missingMedia = SbaLiveEngine.selectAccessibleExternalPath(
            "media",
            listOf(
                SbaLiveEngine.ExternalPathProbe("/storage/emulated/0/Android/media/com.foo", false, false, false, reason = "not_found"),
                SbaLiveEngine.ExternalPathProbe("/sdcard/Android/media/com.foo", false, false, false, reason = "not_found")
            )
        )
        assertNull(missingMedia.selectedPath)
        assertEquals("ERR_EXT_NOT_FOUND", missingMedia.skipCode)
        assertTrue(missingMedia.skipReason.contains("Android/media"))
    }

    @Test
    fun verifyShizukuExternalRestore_checksFolderCountAndTotalBytes() {
        val ok = SbaLiveEngine.verifyShizukuExternalRestore(
            destExists = true,
            destIsDirectory = true,
            destReadable = true,
            actualFileCount = 5L,
            actualTotalBytes = 4096L,
            expectedFileCount = 5L,
            expectedContentBytes = 4096L
        )
        assertEquals(SbaLiveEngine.RestoreVerifyState.OK, ok.state)

        val missing = SbaLiveEngine.verifyShizukuExternalRestore(
            destExists = false,
            destIsDirectory = false,
            destReadable = false,
            actualFileCount = 0L,
            actualTotalBytes = 0L,
            expectedFileCount = 5L,
            expectedContentBytes = 4096L
        )
        assertEquals(SbaLiveEngine.RestoreVerifyState.FAILED, missing.state)
        assertEquals("ERR_RESTORE_DIR_MISSING", missing.errorCode)
        assertTrue(missing.reason.contains("5 files") && missing.reason.contains("4096 bytes"))

        val partial = SbaLiveEngine.verifyShizukuExternalRestore(
            destExists = true,
            destIsDirectory = true,
            destReadable = true,
            actualFileCount = 3L,
            actualTotalBytes = 2000L,
            expectedFileCount = 5L,
            expectedContentBytes = 4096L
        )
        assertEquals(SbaLiveEngine.RestoreVerifyState.PARTIAL, partial.state)
        assertEquals("ERR_RESTORE_PARTIAL", partial.errorCode)
        assertTrue(partial.reason.contains("expected 5 files (4096 bytes)"))
        assertTrue(partial.reason.contains("actual 3 files (2000 bytes)"))

        val emptyMismatch = SbaLiveEngine.verifyShizukuExternalRestore(
            destExists = true,
            destIsDirectory = true,
            destReadable = true,
            actualFileCount = 0L,
            actualTotalBytes = 0L,
            expectedFileCount = 2L,
            expectedContentBytes = 512L
        )
        assertEquals(SbaLiveEngine.RestoreVerifyState.FAILED, emptyMismatch.state)
        assertEquals("ERR_RESTORE_VERIFY", emptyMismatch.errorCode)

        // Legacy archive without contentBytes still verifies fileCount
        val legacyOk = SbaLiveEngine.verifyShizukuExternalRestore(
            destExists = true,
            destIsDirectory = true,
            destReadable = true,
            actualFileCount = 2L,
            actualTotalBytes = 900L,
            expectedFileCount = 2L,
            expectedContentBytes = 0L
        )
        assertEquals(SbaLiveEngine.RestoreVerifyState.OK, legacyOk.state)
    }

    @Test
    fun localMetadata_preservesOptionalFileCountAndContentBytes() {
        val meta = LocalMetadata(
            packageName = "com.example.game",
            name = "Game",
            versionCode = 42L,
            versionName = "1.2.3",
            parts = mapOf(
                SbaContainerFormat.PART_EXTDAT to SbaPartMetadata(
                    backupDate = 1_700_000_000_000L,
                    backupSize = 1024L,
                    sizeMirrored = 4096L,
                    fileCount = 7L,
                    contentBytes = 3210L
                )
            )
        )
        val parsed = LocalMetadata.parse(meta.toJsonBytes())
        val part = parsed.parts[SbaContainerFormat.PART_EXTDAT]!!
        assertEquals(7L, part.fileCount)
        assertEquals(3210L, part.contentBytes)
        assertEquals(4096L, part.sizeMirrored)
    }
}
