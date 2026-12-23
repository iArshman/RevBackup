package com.revbackup.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.revbackup.app.data.preferences.UiPreferences
import com.revbackup.app.ui.screens.AdvancedSettingsScreen
import com.revbackup.app.ui.screens.BackupHealthScreen
import com.revbackup.app.ui.screens.SettingsScreen
import com.revbackup.app.ui.theme.RevBackupTheme
import com.revbackup.core.model.AppEngineConfig
import com.revbackup.core.model.BackupHealthIssue
import com.revbackup.core.model.BackupHealthReport
import com.revbackup.core.model.CloudBinaryStatus
import com.revbackup.core.model.EnvironmentOverview
import com.revbackup.core.model.HealthSeverity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupHealthUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun backupHealthScreen_showsClearHealthyStateWithoutScore() {
        val healthyReport = BackupHealthReport(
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
                    detail = "Every local snapshot archive matches its manifest checksum.",
                    severity = HealthSeverity.OK
                ),
                BackupHealthIssue(
                    id = "app_coverage_info",
                    title = "7 of 241 user apps backed up",
                    detail = "234 installed user app(s) are not backed up.",
                    severity = HealthSeverity.OK
                )
            )
        )
        composeRule.setContent {
            RevBackupTheme {
                BackupHealthScreen(
                    report = healthyReport,
                    isScanning = false,
                    onRescan = {},
                    onActionFix = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("Backup health").assertIsDisplayed()
        composeRule.onNodeWithText("All backups healthy").assertIsDisplayed()
        composeRule.onNodeWithText("Health score", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("health_guided_recovery_button").assertDoesNotExist()
    }

    @Test
    fun backupHealthScreen_showsNeedsAttentionAndGuidedRecoveryWhenWarningPresent() {
        val warningReport = BackupHealthReport(
            scannedAt = "2026-12-23T12:00:00Z",
            score = 88,
            verifiedSnapshots = 5,
            corruptedSnapshots = 0,
            issues = listOf(
                BackupHealthIssue(
                    id = "incomplete_copy",
                    title = "1 incomplete backup folder(s) detected",
                    detail = "Possible interrupted copy.",
                    severity = HealthSeverity.WARNING
                )
            )
        )
        composeRule.setContent {
            RevBackupTheme {
                BackupHealthScreen(
                    report = warningReport,
                    isScanning = false,
                    onRescan = {},
                    onActionFix = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("Needs attention").assertIsDisplayed()
        composeRule.onNodeWithTag("health_guided_recovery_button").assertIsDisplayed()
    }

    @Test
    fun settingsScreen_usesConciseBackupHealthAndSettingsBackupLabels() {
        composeRule.setContent {
            RevBackupTheme {
                SettingsScreen(
                    overview = EnvironmentOverview(isRooted = true),
                    config = AppEngineConfig(),
                    configExports = emptyList(),
                    uiPreferences = UiPreferences(),
                    healthReport = BackupHealthReport(
                        scannedAt = "2026-12-23T12:00:00Z",
                        score = 100,
                        verifiedSnapshots = 3,
                        issues = listOf(
                            BackupHealthIssue(
                                id = "archives_ok",
                                title = "3 backup(s) SHA-256 verified",
                                detail = "OK",
                                severity = HealthSeverity.OK
                            )
                        )
                    ),
                    onUpdateConfig = {},
                    onGenerateKeypair = {},
                    onExportConfig = {},
                    onImportConfig = { _, _ -> },
                    onRunMaintenance = {},
                    onSetTheme = {},
                    onSetDynamicColor = {}
                )
            }
        }

        composeRule.onNodeWithTag("settings_screen_list")
            .performScrollToNode(hasTestTag("settings_health_check"))
        composeRule.onNodeWithText("Backup health").assertIsDisplayed()
        composeRule.onNodeWithText("All backups healthy").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_screen_list")
            .performScrollToNode(hasTestTag("settings_portability"))
        composeRule.onNodeWithText("Settings backup").assertIsDisplayed()
        composeRule.onNodeWithText("Back up & restore settings").assertDoesNotExist()
    }

    @Test
    fun advancedSettingsScreen_omitsDuplicateVerifyAndVerifierStatus() {
        composeRule.setContent {
            RevBackupTheme {
                AdvancedSettingsScreen(
                    overview = EnvironmentOverview(isRooted = true),
                    config = AppEngineConfig(),
                    mountsCount = 0,
                    binaryStatus = CloudBinaryStatus(),
                    onBack = {},
                    onOpenSysMount = {},
                    onOpenAdbTree = {},
                    onOpenDeviceBt = {},
                    onFetchCloudBinaries = {},
                    onInstallGdriveCompanion = {}
                )
            }
        }

        composeRule.onNodeWithText("Root power tools").assertIsDisplayed()
        composeRule.onNodeWithText("Vault & integrity").assertDoesNotExist()
        composeRule.onNodeWithText("Verify all unified snapshots").assertDoesNotExist()
        composeRule.onNodeWithText("Verifier status").assertDoesNotExist()
    }
}
