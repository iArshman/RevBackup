package com.revbackup.app

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.revbackup.app.ui.screens.ActivityLogScreen
import com.revbackup.app.ui.screens.OperationProgressScreen
import com.revbackup.app.ui.theme.RevBackupTheme
import com.revbackup.core.model.AuditLogEntry
import com.revbackup.core.model.DiagnosticLogEntry
import com.revbackup.core.model.OperationProgress
import com.revbackup.core.model.OperationRunStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RevBackupRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("RevBackup", appName)
    }

    @Test
    fun `activity log screen shows Success for uppercase SUCCESS backup status`() {
        val todayPrefix = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        val logs = listOf(
            AuditLogEntry(
                timestamp = "${todayPrefix}T08:25:57Z",
                op = "app-backup",
                target = "com.whatsapp.w4b",
                status = "SUCCESS",
                detail = "Saved apk, splits, data, external, media (1.78 GB)"
            ),
            AuditLogEntry(
                timestamp = "${todayPrefix}T08:26:10Z",
                op = "app-restore",
                target = "com.example.demo",
                status = "SUCCESS",
                detail = "Restored apk, data"
            ),
            AuditLogEntry(
                timestamp = "${todayPrefix}T08:27:00Z",
                op = "app-restore",
                target = "com.example.partial",
                status = "COMPLETED_WITH_ISSUES",
                detail = "Data: ERR_PARTIAL"
            )
        )

        composeRule.setContent {
            RevBackupTheme {
                ActivityLogScreen(
                    logs = logs,
                    onBack = {},
                    onExport = {},
                    onPrune = {},
                    onClearLogs = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Success").assertIsDisplayed()
        composeRule.onNodeWithText("Restored").assertIsDisplayed()
        composeRule.onNodeWithText("Issues").assertIsDisplayed()
        composeRule.onNodeWithText("Failed", useUnmergedTree = true).let {
            // Only the "Failed" filter chip exists, no "Failed" status badge on SUCCESS entries.
            it.assertIsDisplayed()
        }

        // Verify clicking the Failed filter chip hides SUCCESS entries and shows only COMPLETED_WITH_ISSUES
        composeRule.onNodeWithText("Failed").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Success").assertDoesNotExist()
        composeRule.onNodeWithText("Issues").assertIsDisplayed()
    }

    @Test
    fun `operation progress screen toggles chronological live task logs`() {
        val op = OperationProgress(
            opid = "op-live-1",
            title = "App Backup",
            item = "com.example.demo",
            type = "app-backup",
            percent = 100,
            phase = "done",
            done = true,
            ok = true,
            runStatus = OperationRunStatus.SUCCESS,
            summaryDetail = "Saved apk, data"
        )
        val liveLogs = listOf(
            DiagnosticLogEntry(
                id = 1L,
                timestampMs = 1766220000000L,
                level = "INFO",
                category = "app-backup",
                tag = "TaskService",
                message = "Started"
            ),
            DiagnosticLogEntry(
                id = 2L,
                timestampMs = 1766220001250L,
                level = "INFO",
                category = "app-backup",
                tag = "AppBackupTask",
                message = "Apk saved"
            )
        )

        composeRule.setContent {
            RevBackupTheme {
                OperationProgressScreen(
                    ops = listOf(op),
                    diagnosticLogs = liveLogs,
                    onCancel = {},
                    onCancelAll = {},
                    onDone = {},
                    onOpenLogs = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("operation_logs_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("op_task_logs_list").assertIsDisplayed()
        composeRule.onNodeWithText("TaskService: Started").assertIsDisplayed()
        composeRule.onNodeWithText("AppBackupTask: Apk saved").assertIsDisplayed()
    }

    @Test
    fun `settings revlogger Logs tab renders Swift-style task logs and filters errors`() {
        val taskLogs = listOf(
            DiagnosticLogEntry(
                id = 1L,
                timestampMs = 1766220000000L,
                level = "INFO",
                category = "app-backup",
                tag = "TaskService",
                message = "Started"
            ),
            DiagnosticLogEntry(
                id = 2L,
                timestampMs = 1766220001000L,
                level = "ERROR",
                category = "app-restore",
                tag = "AppRestoreTask",
                message = "Data: ERR_SBA_DAT"
            )
        )

        composeRule.setContent {
            RevBackupTheme {
                ActivityLogScreen(
                    logs = emptyList(),
                    taskLogs = taskLogs,
                    onBack = {},
                    onExport = {},
                    onPrune = {},
                    onClearLogs = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Logs").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("revlogger_task_logs_list").assertIsDisplayed()
        composeRule.onNodeWithText("TaskService: Started").assertIsDisplayed()
        composeRule.onNodeWithText("AppRestoreTask: Data: ERR_SBA_DAT").assertIsDisplayed()

        composeRule.onNodeWithTag("revlogger_logs_errors_filter").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("TaskService: Started").assertDoesNotExist()
        composeRule.onNodeWithText("AppRestoreTask: Data: ERR_SBA_DAT").assertIsDisplayed()
    }
}
