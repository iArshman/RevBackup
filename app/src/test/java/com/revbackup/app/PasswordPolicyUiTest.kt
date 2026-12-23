package com.revbackup.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.revbackup.app.ui.screens.EncryptionKeyringScreen
import com.revbackup.app.ui.screens.EncryptionSettingsScreen
import com.revbackup.app.ui.theme.RevBackupTheme
import com.revbackup.core.model.AppEngineConfig
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PasswordPolicyUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun strategyScreen_showsSharedStandardKeyNoticeAndAdvancedLostPasswordWarning() {
        composeRule.setContent {
            RevBackupTheme {
                EncryptionSettingsScreen(
                    isRooted = false,
                    config = AppEngineConfig(),
                    globalPassSet = false,
                    onUpdateConfig = {},
                    onSetGlobalPassphrase = {},
                    onGenerateKeypair = {},
                    onOpenKeyring = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText(
            "common to all users",
            substring = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            "cannot be decrypted or restored",
            substring = true
        ).assertIsDisplayed()
    }

    @Test
    fun setNewPasswordDialog_enforcesMinLength8AndWarnsOnLoss() {
        var saved: String? = null
        composeRule.setContent {
            RevBackupTheme {
                EncryptionKeyringScreen(
                    config = AppEngineConfig(),
                    globalPassSet = false,
                    oldPasswords = emptyList(),
                    onSetGlobalPassphrase = { saved = it },
                    onUpdateConfig = {},
                    onAddOldPassword = {},
                    onRemoveOldPassword = {},
                    onClearOldPasswords = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("active_password_new_btn").performClick()
        composeRule.onNodeWithText("cannot be decrypted or restored", substring = true).assertIsDisplayed()

        // 7-char password must be rejected
        composeRule.onNodeWithTag("keyring_global_pass_input").performTextInput("1234567")
        composeRule.onNodeWithTag("keyring_global_pass_confirm_input").performTextInput("1234567")
        composeRule.onNodeWithText("Minimum 8 characters").assertIsDisplayed()
        composeRule.onNodeWithTag("keyring_save_global").assertIsNotEnabled()

        // Adding 8th char enables Save
        composeRule.onNodeWithTag("keyring_global_pass_input").performTextInput("8")
        composeRule.onNodeWithTag("keyring_global_pass_confirm_input").performTextInput("8")
        composeRule.onNodeWithTag("keyring_save_global").assertIsEnabled()
        composeRule.onNodeWithTag("keyring_save_global").performClick()
        assertEquals("12345678", saved)
    }

    @Test
    fun addOldPasswordDialog_usesOlderBackupsTextAndAcceptsShorterLegacyPassword() {
        var addedOld: String? = null
        composeRule.setContent {
            RevBackupTheme {
                EncryptionKeyringScreen(
                    config = AppEngineConfig(),
                    globalPassSet = true,
                    oldPasswords = emptyList(),
                    onSetGlobalPassphrase = {},
                    onUpdateConfig = {},
                    onAddOldPassword = { addedOld = it },
                    onRemoveOldPassword = {},
                    onClearOldPasswords = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("keyring_add_old_btn").performClick()
        composeRule.onNodeWithText("unlock older backups automatically", substring = true).assertIsDisplayed()

        // Older 4-character password must still be accepted for restoring old backups
        composeRule.onNodeWithTag("keyring_old_pass_input").performTextInput("1234")
        composeRule.onNodeWithText("Add").assertIsEnabled()
        composeRule.onNodeWithText("Add").performClick()
        assertEquals("1234", addedOld)
    }
}
