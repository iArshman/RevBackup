package com.revbackup.core

import com.revbackup.core.engine.backup.BackupHealthScanner
import com.revbackup.core.model.BackupHealthIssue
import com.revbackup.core.model.BackupHealthReport
import com.revbackup.core.model.HealthSeverity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupHealthScannerTest {

    @Test
    fun shareableReport_usesClearStatusInsteadOfNumericScore() {
        val healthy = BackupHealthReport(
            scannedAt = "2026-12-23T12:00:00Z",
            score = 100,
            verifiedSnapshots = 7,
            corruptedSnapshots = 0,
            missingAppsCount = 234,
            updatedAppsCount = 0,
            issues = listOf(
                BackupHealthIssue(
                    id = "archives_ok",
                    title = "7 backup(s) SHA-256 verified",
                    detail = "OK",
                    severity = HealthSeverity.OK
                )
            )
        )
        val text = BackupHealthScanner.buildShareableReport(healthy, "/storage/emulated/0/RevBackup")
        assertTrue(text.contains("Status: All backups healthy"))
        assertFalse(text.contains("Score:"))
    }
}
