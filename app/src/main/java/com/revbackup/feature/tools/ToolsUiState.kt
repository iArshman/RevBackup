package com.revbackup.app.ui.viewmodel

import com.revbackup.core.model.*
import com.revbackup.core.store.FolderItemSetup

data class SystemToolsUiState(
    val specialCategories: List<SpecialCategoryInfo> = emptyList(),
    val specialBackups: List<SpecialBackupRecord> = emptyList(),
    val volumes: List<StorageVolumeInfo> = emptyList(),
    val currentBrowsePath: String = "",
    val parentBrowsePath: String? = null,
    val directoryEntries: List<DirectoryEntry> = emptyList(),
    val pathBackups: List<PathBackupRecord> = emptyList(),
    val folderItems: List<FolderItemSetup> = emptyList(),
    val adbCurrentPath: String = "/data/adb",
    val adbNodes: List<AdbTreeNode> = emptyList(),
    val adbSelectedPaths: Set<String> = emptySet(),
    val adbSizeCache: Map<String, Long> = emptyMap(),
    val adbBackups: List<AdbBackupRecord> = emptyList(),
    val adbRestoreIndex: List<String> = emptyList(),
    val sysMountStatus: SysMountStatus = SysMountStatus(),
    val sysMounts: List<SysMountEntry> = emptyList(),
    val messagePreviews: List<MessagePreviewItem> = emptyList(),
    val callLogPreviews: List<CallLogPreviewItem> = emptyList(),
    val wifiNetworks: List<WifiNetworkEntry> = emptyList(),
    val isLoadingPreviews: Boolean = false
)

