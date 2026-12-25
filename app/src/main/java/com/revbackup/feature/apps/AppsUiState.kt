package com.revbackup.app.ui.viewmodel

import com.revbackup.core.model.*

enum class AppFilter(val label: String) {
    USER("User"),
    BACKED_UP("Backed up"),
    NOT_BACKED_UP("Not backed up"),
    SYSTEM("System"),
    UPDATED("Updated"),
    NOT_INSTALLED("Not installed"),
    ALL("All apps"),
    SPLIT("Split APKs"),
    EXCLUDED("Excluded")
}

enum class AppsScreenMode(
    val headerTitle: String,
    val isSelectionMode: Boolean,
    val isDestructiveRedFab: Boolean = false
) {
    LOCAL_APPS("LOCAL APPS", isSelectionMode = false),
    BACKUP_ALL_APPS("BACKUP ALL APPS", isSelectionMode = true),
    BACKUP_PENDING_APPS("BACKUP PENDING APPS", isSelectionMode = true),
    BACKUP_UPDATED_APPS("BACKUP UPDATED APPS", isSelectionMode = true),
    REDO_EXISTING_BACKUPS("REDO EXISTING BACKUPS", isSelectionMode = true),
    SYNC_DEVICE_TO_CLOUD("SYNC TO CLOUD", isSelectionMode = true),
    RESTORE_ALL_APPS("RESTORE ALL APPS", isSelectionMode = true),
    RESTORE_MISSING_APPS("RESTORE MISSING APPS", isSelectionMode = true),
    RESTORE_NEW_VERSIONS("RESTORE NEW VERSIONS", isSelectionMode = true),
    DELETE_LOCAL_BACKUP("DELETE LOCAL BACKUP", isSelectionMode = true, isDestructiveRedFab = true),
    EXPORT_APPS_LIST("EXPORT APPS LIST", isSelectionMode = true),
    SET_APP_LABELS("SET APP LABELS", isSelectionMode = true),
    ENABLE_DISABLE_APPS("ENABLE/DISABLE APPS", isSelectionMode = true, isDestructiveRedFab = true),
    UNINSTALL_USER_APPS("UNINSTALL USER APPS", isSelectionMode = true, isDestructiveRedFab = true);

    val isBackupFamily: Boolean
        get() = this in setOf(
            BACKUP_ALL_APPS,
            BACKUP_PENDING_APPS,
            BACKUP_UPDATED_APPS,
            REDO_EXISTING_BACKUPS,
            SYNC_DEVICE_TO_CLOUD
        )

    val isRestoreFamily: Boolean
        get() = this in setOf(
            RESTORE_ALL_APPS,
            RESTORE_MISSING_APPS,
            RESTORE_NEW_VERSIONS
        )
}

enum class BatchLabelUpdateMode {
    SET,
    ADD,
    CLEAR
}

enum class AppSortOrder(val label: String) {
    NAME("Name"),
    INSTALL_DATE("Install date"),
    UPDATE_DATE("Update date"),
    BACKUP_DATE("Backup date"),
    SIZE("Backup size")
}

enum class FavoritesFilter {
    ALL,
    FAVORITES,
    NOT_FAVORITES
}

enum class LabelsFilter {
    ALL,
    LABELLED,
    NOT_LABELLED,
    SELECTED
}

data class AppsUiState(
    val isLoading: Boolean = true,
    val selectedUserId: Int = 0,
    val searchQuery: String = "",
    val searchBarOpen: Boolean = false,
    val screenMode: AppsScreenMode = AppsScreenMode.LOCAL_APPS,
    val filter: AppFilter = AppFilter.USER,
    val sortOrder: AppSortOrder = AppSortOrder.NAME,
    val sortAscending: Boolean = true,
    val favoritesFilter: FavoritesFilter = FavoritesFilter.ALL,
    val labelsFilter: LabelsFilter = LabelsFilter.ALL,
    val selectedFilterLabels: Set<String> = emptySet(),
    val apps: List<AppEntry> = emptyList(),
    val backups: List<BackupRecord> = emptyList(),
    val selectedPackages: Set<String> = emptySet(),
    val batchTargetDestId: String = "local",
    val enteredFromBatchMenu: Boolean = false,
    val inspectedApp: AppEntry? = null,
    val inspectedInstallSource: InstallSourceInfo? = null,
    val inspectedPassStatus: PassphraseStatus = PassphraseStatus(),
    val inspectedBackupInfo: BackupDetailInfo? = null,
    val inspectedBackupInfoError: String? = null,
    val inspectedSizeBreakdown: AppSizeBreakdown? = null,
    val detectedChangedPackages: Set<String> = emptySet()
) {
    val userAppsCount: Int get() = apps.count { !it.isSystem && it.isInstalled }
    val backedUpAppsCount: Int get() = apps.count { it.backupCount > 0 }
    val notInstalledBackedUpCount: Int get() = apps.count { !it.isInstalled && it.backupCount > 0 }
    val unbackedUserAppsCount: Int get() = apps.count { !it.isSystem && it.isInstalled && !it.excluded && it.backupCount == 0 }
    val updatedSinceBackupPackages: Set<String>
        get() {
            val latestCodeByPkg = backups.groupBy { it.packageName }
                .mapValues { (_, list) -> list.maxByOrNull { it.createdAt }?.versionCode ?: -1L }
            val verUpdated = apps.filter { app ->
                val savedCode = latestCodeByPkg[app.packageName] ?: return@filter false
                app.isInstalled && savedCode > 0L && app.versionCode > savedCode
            }.map { it.packageName }.toSet()
            return verUpdated + detectedChangedPackages
        }

    val filteredApps: List<AppEntry>
        get() = filteredAppsWithTags(emptyMap())

    fun filteredAppsWithTags(appTags: Map<String, List<String>>): List<AppEntry> {
        val updatedSet = if (filter == AppFilter.UPDATED) updatedSinceBackupPackages else emptySet()
        val backupBytesByPkg = if (sortOrder == AppSortOrder.SIZE) {
            backups.groupBy { it.packageName }.mapValues { (_, list) -> list.maxByOrNull { it.createdAt }?.sizeBytes ?: 0L }
        } else emptyMap()
        val q = searchQuery.trim()
        val matched = apps.filter { app ->
            val tags = appTags[app.packageName].orEmpty()
            val isFav = tags.any { it.equals("Favorites", ignoreCase = true) }
            val nonFavLabels = tags.filterNot { it.equals("Favorites", ignoreCase = true) }

            val matchesFilter = when (filter) {
                AppFilter.ALL -> true
                AppFilter.USER -> !app.isSystem && app.isInstalled
                AppFilter.NOT_BACKED_UP -> !app.isSystem && app.isInstalled && !app.excluded && app.backupCount == 0
                AppFilter.UPDATED -> updatedSet.contains(app.packageName)
                AppFilter.NOT_INSTALLED -> !app.isInstalled && app.backupCount > 0
                AppFilter.SYSTEM -> app.isSystem && app.isInstalled
                AppFilter.BACKED_UP -> app.backupCount > 0
                AppFilter.SPLIT -> app.isSplitApk
                AppFilter.EXCLUDED -> app.excluded
            }
            val matchesFav = when (favoritesFilter) {
                FavoritesFilter.ALL -> true
                FavoritesFilter.FAVORITES -> isFav
                FavoritesFilter.NOT_FAVORITES -> !isFav
            }
            val matchesLabels = when (labelsFilter) {
                LabelsFilter.ALL -> true
                LabelsFilter.LABELLED -> nonFavLabels.isNotEmpty()
                LabelsFilter.NOT_LABELLED -> nonFavLabels.isEmpty()
                LabelsFilter.SELECTED -> selectedFilterLabels.isEmpty() ||
                    tags.any { t -> selectedFilterLabels.any { sel -> sel.equals(t, ignoreCase = true) } }
            }
            val matchesQuery = q.isEmpty() ||
                app.label.contains(q, ignoreCase = true) ||
                app.packageName.contains(q, ignoreCase = true) ||
                tags.any { it.contains(q, ignoreCase = true) }
            matchesFilter && matchesFav && matchesLabels && matchesQuery
        }
        val sorted = when (sortOrder) {
            AppSortOrder.NAME -> matched.sortedBy { it.label.lowercase() }
            AppSortOrder.INSTALL_DATE, AppSortOrder.UPDATE_DATE -> matched.sortedWith(
                compareBy<AppEntry> { it.lastUpdateTimeMs }.thenBy { it.label.lowercase() }
            )
            AppSortOrder.BACKUP_DATE -> matched.sortedWith(
                compareBy<AppEntry> { it.latestBackupAt.orEmpty() }.thenBy { it.label.lowercase() }
            )
            AppSortOrder.SIZE -> matched.sortedWith(
                compareBy<AppEntry> { backupBytesByPkg[it.packageName]?.takeIf { b -> b > 0L } ?: it.apkSizeBytes }
                    .thenBy { it.label.lowercase() }
            )
        }
        return if (sortAscending) sorted else sorted.reversed()
    }
}

