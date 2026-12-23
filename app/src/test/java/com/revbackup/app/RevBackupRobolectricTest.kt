package com.revbackup.app

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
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
    fun `settings revlogger Logs tab renders task logs and filters errors`() {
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

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `task log list selection drag and offscreen scroll does not throw NoSuchElementException`() {
        val initialEntries = (1..80).map { i ->
            DiagnosticLogEntry(
                id = i.toLong(),
                timestampMs = 1766220000000L + (i * 100L),
                level = if (i % 15 == 0) "ERROR" else "INFO",
                category = "app-restore",
                tag = "AppRestoreTask",
                message = "Step $i processed com.example.pkg$i"
            )
        }
        val entriesState = androidx.compose.runtime.mutableStateOf(initialEntries)

        composeRule.setContent {
            RevBackupTheme {
                androidx.compose.foundation.layout.Box(
                    modifier = androidx.compose.ui.Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                ) {
                    com.revbackup.app.ui.screens.TaskLogList(
                        entries = entriesState.value,
                        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                        autoScrollToEnd = true
                    )
                }
            }
        }

        composeRule.waitForIdle()
        // Scroll to row 26 (selectableId ~51), trigger text selection drag via mouse
        composeRule.onNodeWithTag("op_task_logs_list").performScrollToIndex(25)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("AppRestoreTask: Step 26 processed com.example.pkg26")
            .performMouseInput {
                moveTo(centerLeft)
                press()
                moveBy(androidx.compose.ui.geometry.Offset(60f, 0f))
                release()
            }
        composeRule.waitForIdle()

        // Append more logs -> autoScrollToEnd scrolls row 26 off-screen & disposes its slot
        entriesState.value = entriesState.value + (81..110).map { i ->
            DiagnosticLogEntry(
                id = i.toLong(),
                timestampMs = 1766220000000L + (i * 100L),
                level = "INFO",
                category = "app-restore",
                tag = "AppRestoreTask",
                message = "Step $i processed com.example.pkg$i"
            )
        }
        composeRule.waitForIdle()

        // Select & tap at bottom after previously selected row 26 was recycled off-screen
        composeRule.onNodeWithText("AppRestoreTask: Step 110 processed com.example.pkg110")
            .performMouseInput {
                click(center)
                press()
                moveBy(androidx.compose.ui.geometry.Offset(48f, 0f))
                release()
            }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("op_task_logs_list").assertIsDisplayed()
    }

    @Test
    fun `task log list handles zero ids and front trimming without key collisions`() {
        val entriesState = androidx.compose.runtime.mutableStateOf(
            (1..20).map { i ->
                DiagnosticLogEntry(
                    id = 0L,
                    timestampMs = 1766220000000L,
                    level = "INFO",
                    category = "task",
                    tag = "Worker",
                    message = "Line $i"
                )
            }
        )

        composeRule.setContent {
            RevBackupTheme {
                androidx.compose.foundation.layout.Box(
                    modifier = androidx.compose.ui.Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                ) {
                    com.revbackup.app.ui.screens.TaskLogList(
                        entries = entriesState.value,
                        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                        autoScrollToEnd = false
                    )
                }
            }
        }
        composeRule.waitForIdle()

        entriesState.value = entriesState.value.drop(5) + DiagnosticLogEntry(
            id = 0L,
            timestampMs = 1766220000000L,
            level = "INFO",
            category = "task",
            tag = "Worker",
            message = "Line 21"
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Worker: Line 6").assertIsDisplayed()
    }
}
