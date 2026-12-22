package com.revbackup.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.revbackup.app.ui.viewmodel.CloudUiState
import com.revbackup.app.ui.viewmodel.RevBackupViewModel
import com.revbackup.core.model.DestinationConfig

internal object CloudUiBridge {

    @Composable
    fun CloudTabRoute(
        cloudState: CloudUiState,
        autoCloudUpload: Boolean,
        autoCloudWifiOnly: Boolean,
        vm: RevBackupViewModel,
        onOpenAddCloud: () -> Unit,
        onEditDestination: (DestinationConfig) -> Unit,
        onOpenBrowser: (DestinationConfig) -> Unit,
        onOpenTelegram: () -> Unit
    ) = Unit

    @Composable
    fun CloudAddStorageRoute(
        cloudState: CloudUiState,
        onLaunchSafFolder: (String) -> Unit,
        onOpenTelegram: () -> Unit,
        onOpenProviderSetup: (String) -> Unit,
        onBack: () -> Unit
    ) {
        LaunchedEffect(Unit) { onBack() }
    }

    @Composable
    fun CloudSetupRoute(
        selectedProviderId: String?,
        existingDest: DestinationConfig?,
        cloudState: CloudUiState,
        isRooted: Boolean,
        vm: RevBackupViewModel,
        onBack: () -> Unit,
        onDone: () -> Unit,
        onLaunchSafFolder: (String) -> Unit
    ) {
        LaunchedEffect(Unit) { onBack() }
    }

    @Composable
    fun CloudBrowserRoute(
        browsingDestId: String?,
        cloudState: CloudUiState,
        vm: RevBackupViewModel,
        onOpenRestoreApps: () -> Unit,
        onBack: () -> Unit
    ) {
        LaunchedEffect(Unit) { onBack() }
    }

    @Composable
    fun TelegramRoute(
        cloudState: CloudUiState,
        vm: RevBackupViewModel,
        onBack: () -> Unit
    ) {
        LaunchedEffect(Unit) { onBack() }
    }

    @Composable
    fun CloudEnginesSection(
        status: com.revbackup.core.model.CloudBinaryStatus,
        isInstallingRclone: Boolean,
        onFetchCloudBinaries: () -> Unit,
        onInstallGdriveCompanion: () -> Unit
    ) = Unit
}
