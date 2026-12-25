package com.revbackup.core.engine.schedule

import android.net.Uri
import com.revbackup.core.model.AppEntry
import com.revbackup.core.model.BackupItemType
import com.revbackup.core.model.BackupRecord
import com.revbackup.core.model.BackupRequest
import com.revbackup.core.model.FolderRestoreStrategy

interface ScheduleBackupDispatcher {
    fun startAppBackup(
        app: AppEntry,
        request: BackupRequest,
        autoCloudUpload: Boolean = false,
        autoCloudWifiOnly: Boolean = true
    ): String

    fun startBatchBackup(
        apps: List<AppEntry>,
        template: BackupRequest,
        autoCloudUpload: Boolean = false,
        autoCloudWifiOnly: Boolean = true
    ): String

    fun startBatchRestore(
        backups: List<BackupRecord>,
        items: Set<BackupItemType>,
        password: String = "",
        userId: Int = 0,
        includeSsaid: Boolean = false,
        includeNetpolicy: Boolean = false,
        deepSpoof: Boolean = false,
        allowDowngrade: Boolean = false,
        inPlaceDowngrade: Boolean = false,
        includeMagiskDenyList: Boolean = false,
        ssaidPackages: Set<String> = emptySet()
    ): String
}

interface ScheduleSpecialDispatcher {
    fun startSpecialBackup(
        categories: List<String>,
        password: String,
        destId: String = "local",
        wallpaperPickUri: Uri? = null,
        portableJson: Boolean = true,
        selectedAddresses: Set<String> = emptySet(),
        selectedCallKeys: Set<String> = emptySet()
    ): String

    fun startSpecialRestore(
        ref: String,
        categories: List<String>,
        password: String,
        selectedAddresses: Set<String> = emptySet(),
        selectedCallKeys: Set<String> = emptySet()
    ): String

    fun startPathBackup(
        sourcePath: String,
        compression: String,
        password: String,
        destId: String = "local",
        mode: String = "full",
        dryRun: Boolean = false
    ): String

    fun startSafPathBackup(
        treeUri: Uri,
        password: String,
        destId: String = "local"
    ): String

    fun startPathRestore(
        ref: String,
        password: String,
        customTargetPath: String = "",
        strategy: FolderRestoreStrategy = FolderRestoreStrategy.OVERWRITE
    ): String
}
