package com.revbackup.app.ui.viewmodel

import com.revbackup.app.RevFeatureFlags
import com.revbackup.app.ui.screens.QuickAppsActionScope
import com.revbackup.app.ui.screens.QuickRestoreScope
import com.revbackup.core.api.*
import com.revbackup.core.model.*
import kotlinx.coroutines.flow.update

fun RevBackupViewModel.refreshApps(
    userId: Int = _appsState.value.selectedUserId,
    deepScanDataDirs: Boolean = false
) {
    safeLaunch {
        val hadNoApps = _appsState.value.apps.isEmpty() || _appsState.value.selectedUserId != userId
        if (hadNoApps) {
            // 0ms Room cache-first emission so the app list renders immediately before PackageManager sync
            val (cachedApps, cachedBackups) = engine.loadCachedApps(userId)
                .getOrDefault(emptyList<AppEntry>() to emptyList())
            if (cachedApps.isNotEmpty()) {
                _appsState.update { st ->
                    st.copy(
                        isLoading = false,
                        selectedUserId = userId,
                        apps = cachedApps,
                        backups = if (st.backups.isEmpty()) cachedBackups else st.backups
                    )
                }
            } else {
                _appsState.update { it.copy(isLoading = true, selectedUserId = userId) }
            }
        } else {
            _appsState.update { it.copy(selectedUserId = userId) }
        }

        val (apps, backups) = engine.listApps(userId).getOrDefault(emptyList<AppEntry>() to emptyList())
        // Fast in-memory versionCode / APK-mtime diff on routine refresh; batched root data scan only when requested
        val changedPkgs = engine.vault.detectChangedPackages(
            apps = apps,
            backups = backups,
            checkDataDirs = deepScanDataDirs && overview.value.isRooted
        ).getOrDefault(emptySet())
        _appsState.update { state ->
            val updatedInspected = state.inspectedApp?.let { curr ->
                apps.firstOrNull { it.packageName == curr.packageName } ?: curr
            }
            val wasLoading = state.isLoading
            val autoSelected = if (wasLoading && state.selectedPackages.isEmpty()) {
                when (state.screenMode) {
                    AppsScreenMode.BACKUP_ALL_APPS -> apps.filter { !it.isSystem && it.isInstalled && !it.excluded }.map { it.packageName }.toSet()
                    AppsScreenMode.RESTORE_ALL_APPS -> apps.filter { it.backupCount > 0 }.map { it.packageName }.toSet()
                    else -> state.selectedPackages
                }
            } else state.selectedPackages
            state.copy(
                isLoading = false,
                apps = apps,
                backups = backups,
                selectedPackages = autoSelected,
                inspectedApp = updatedInspected,
                detectedChangedPackages = if (deepScanDataDirs) changedPkgs else (state.detectedChangedPackages + changedPkgs)
            )
        }
    }
}

fun RevBackupViewModel.updateSearchQuery(query: String) = _appsState.update { it.copy(searchQuery = query) }

fun RevBackupViewModel.setSearchBarOpen(open: Boolean) = _appsState.update {
    it.copy(searchBarOpen = open, searchQuery = if (!open) "" else it.searchQuery)
}

fun RevBackupViewModel.updateAppFilter(filter: AppFilter) {
    _appsState.update { it.copy(filter = filter) }
    if (filter == AppFilter.UPDATED && overview.value.isRooted) {
        safeLaunch {
            val cur = _appsState.value
            val deepChanged = engine.vault.detectChangedPackages(
                apps = cur.apps,
                backups = cur.backups,
                checkDataDirs = true
            ).getOrDefault(emptySet())
            _appsState.update { it.copy(detectedChangedPackages = deepChanged) }
        }
    }
}

fun RevBackupViewModel.updateSortOrder(order: AppSortOrder) = _appsState.update { it.copy(sortOrder = order) }

fun RevBackupViewModel.applyAppsSortAndFilters(
    filter: AppFilter,
    sortOrder: AppSortOrder,
    sortAscending: Boolean,
    favoritesFilter: FavoritesFilter,
    labelsFilter: LabelsFilter,
    selectedLabels: Set<String>,
    selectedUserId: Int
) {
    val userChanged = _appsState.value.selectedUserId != selectedUserId
    _appsState.update {
        it.copy(
            filter = filter,
            sortOrder = sortOrder,
            sortAscending = sortAscending,
            favoritesFilter = favoritesFilter,
            labelsFilter = labelsFilter,
            selectedFilterLabels = selectedLabels
        )
    }
    if (userChanged) {
        refreshApps(selectedUserId)
    }
    if (filter == AppFilter.UPDATED && overview.value.isRooted) {
        updateAppFilter(filter)
    }
}

fun RevBackupViewModel.enterAppsMode(
    mode: AppsScreenMode,
    openSearch: Boolean = false,
    fromBatchMenu: Boolean = false,
    targetDestId: String = "local"
) {
    val defaultFilter = if (uiPreferences.value.showSystemAppsByDefault) AppFilter.ALL else AppFilter.USER
    val tags = uiPreferences.value.appTags
    _appsState.update { st ->
        when (mode) {
            AppsScreenMode.LOCAL_APPS -> st.copy(
                screenMode = AppsScreenMode.LOCAL_APPS,
                searchBarOpen = openSearch,
                searchQuery = if (!openSearch) "" else st.searchQuery,
                selectedPackages = emptySet(),
                batchTargetDestId = "local",
                enteredFromBatchMenu = false
            )
            AppsScreenMode.BACKUP_ALL_APPS -> {
                val userPkgs = st.apps
                    .filter { (defaultFilter == AppFilter.ALL || !it.isSystem) && it.isInstalled && !it.excluded }
                    .map { it.packageName }
                    .toSet()
                st.copy(
                    screenMode = mode,
                    filter = defaultFilter,
                    searchBarOpen = false,
                    searchQuery = "",
                    selectedPackages = userPkgs,
                    batchTargetDestId = targetDestId,
                    enteredFromBatchMenu = fromBatchMenu
                )
            }
            AppsScreenMode.BACKUP_PENDING_APPS -> {
                val pkgs = st.apps
                    .filter { !it.isSystem && it.isInstalled && !it.excluded && it.backupCount == 0 }
                    .map { it.packageName }
                    .toSet()
                st.copy(
                    screenMode = mode,
                    filter = AppFilter.NOT_BACKED_UP,
                    searchBarOpen = false,
                    searchQuery = "",
                    selectedPackages = pkgs,
                    batchTargetDestId = targetDestId,
                    enteredFromBatchMenu = fromBatchMenu
                )
            }
            AppsScreenMode.BACKUP_UPDATED_APPS -> {
                val updated = st.updatedSinceBackupPackages
                val pkgs = st.apps
                    .filter { it.isInstalled && !it.excluded && updated.contains(it.packageName) }
                    .map { it.packageName }
                    .toSet()
                st.copy(
                    screenMode = mode,
                    filter = AppFilter.UPDATED,
                    searchBarOpen = false,
                    searchQuery = "",
                    selectedPackages = pkgs,
                    batchTargetDestId = targetDestId,
                    enteredFromBatchMenu = fromBatchMenu
                )
            }
            AppsScreenMode.REDO_EXISTING_BACKUPS,
            AppsScreenMode.SYNC_DEVICE_TO_CLOUD -> {
                val pkgs = st.apps
                    .filter { it.isInstalled && !it.excluded && it.backupCount > 0 }
                    .map { it.packageName }
                    .toSet()
                st.copy(
                    screenMode = mode,
                    filter = AppFilter.BACKED_UP,
                    searchBarOpen = false,
                    searchQuery = "",
                    selectedPackages = pkgs,
                    batchTargetDestId = targetDestId,
                    enteredFromBatchMenu = fromBatchMenu
                )
            }
            AppsScreenMode.RESTORE_ALL_APPS -> {
                val pkgs = st.apps.filter { it.backupCount > 0 }.map { it.packageName }.toSet()
                st.copy(
                    screenMode = mode,
                    filter = AppFilter.BACKED_UP,
                    searchBarOpen = false,
                    searchQuery = "",
                    selectedPackages = pkgs,
                    batchTargetDestId = "local",
                    enteredFromBatchMenu = fromBatchMenu
                )
            }
            AppsScreenMode.RESTORE_MISSING_APPS -> {
                val pkgs = st.apps.filter { !it.isInstalled && it.backupCount > 0 }.map { it.packageName }.toSet()
                st.copy(
                    screenMode = mode,
                    filter = AppFilter.NOT_INSTALLED,
                    searchBarOpen = false,
                    searchQuery = "",
                    selectedPackages = pkgs,
                    batchTargetDestId = "local",
                    enteredFromBatchMenu = fromBatchMenu
                )
            }
            AppsScreenMode.RESTORE_NEW_VERSIONS -> {
                val latestByPkg = st.backups.groupBy { it.packageName }
                    .mapValues { (_, list) -> list.maxByOrNull { it.createdAt } }
                val pkgs = st.apps.filter { app ->
                    val savedCode = latestByPkg[app.packageName]?.versionCode ?: -1L
                    app.isInstalled && savedCode > app.versionCode
                }.map { it.packageName }.toSet()
                st.copy(
                    screenMode = mode,
                    filter = AppFilter.BACKED_UP,
                    searchBarOpen = false,
                    searchQuery = "",
                    selectedPackages = pkgs,
                    batchTargetDestId = "local",
                    enteredFromBatchMenu = fromBatchMenu
                )
            }
            AppsScreenMode.DELETE_LOCAL_BACKUP -> st.copy(
                screenMode = mode,
                filter = AppFilter.BACKED_UP,
                searchBarOpen = false,
                searchQuery = "",
                selectedPackages = emptySet(),
                enteredFromBatchMenu = fromBatchMenu
            )
            AppsScreenMode.EXPORT_APPS_LIST -> {
                val activeFilter = if (fromBatchMenu) st.filter else defaultFilter
                val pkgs = st.copy(filter = activeFilter, searchQuery = "")
                    .filteredAppsWithTags(tags)
                    .map { it.packageName }
                    .toSet()
                st.copy(
                    screenMode = mode,
                    filter = activeFilter,
                    searchBarOpen = false,
                    searchQuery = "",
                    selectedPackages = pkgs,
                    enteredFromBatchMenu = fromBatchMenu
                )
            }
            AppsScreenMode.SET_APP_LABELS,
            AppsScreenMode.ENABLE_DISABLE_APPS -> {
                val activeFilter = if (fromBatchMenu) st.filter else defaultFilter
                st.copy(
                    screenMode = mode,
                    filter = activeFilter,
                    searchBarOpen = false,
                    searchQuery = "",
                    selectedPackages = emptySet(),
                    enteredFromBatchMenu = fromBatchMenu
                )
            }
            AppsScreenMode.UNINSTALL_USER_APPS -> st.copy(
                screenMode = mode,
                filter = AppFilter.USER,
                searchBarOpen = false,
                searchQuery = "",
                selectedPackages = emptySet(),
                enteredFromBatchMenu = fromBatchMenu
            )
        }
    }
}

fun RevBackupViewModel.startQuickSelectionWithPackage(pkg: String) {
    _appsState.update { st ->
        st.copy(
            screenMode = AppsScreenMode.BACKUP_ALL_APPS,
            selectedPackages = setOf(pkg),
            enteredFromBatchMenu = true
        )
    }
}

fun RevBackupViewModel.exitBatchModeToLocalApps() {
    val defaultFilter = if (uiPreferences.value.showSystemAppsByDefault) AppFilter.ALL else AppFilter.USER
    _appsState.update { st ->
        st.copy(
            screenMode = AppsScreenMode.LOCAL_APPS,
            filter = defaultFilter,
            selectedPackages = emptySet(),
            batchTargetDestId = "local",
            enteredFromBatchMenu = false
        )
    }
}

fun RevBackupViewModel.toggleSelectPackage(pkg: String) {
    _appsState.update { st ->
        val next = if (st.selectedPackages.contains(pkg)) st.selectedPackages - pkg else st.selectedPackages + pkg
        st.copy(selectedPackages = next)
    }
}

fun RevBackupViewModel.clearSelection() = _appsState.update {
    it.copy(
        selectedPackages = emptySet(),
        screenMode = AppsScreenMode.LOCAL_APPS,
        batchTargetDestId = "local",
        enteredFromBatchMenu = false
    )
}

fun RevBackupViewModel.selectAllFiltered() {
    val tags = uiPreferences.value.appTags
    _appsState.update { st ->
        val visiblePkgs = st.filteredAppsWithTags(tags).map { it.packageName }.toSet()
        st.copy(selectedPackages = st.selectedPackages + visiblePkgs)
    }
}

fun RevBackupViewModel.deselectAllFiltered() {
    val tags = uiPreferences.value.appTags
    _appsState.update { st ->
        val visiblePkgs = st.filteredAppsWithTags(tags).map { it.packageName }.toSet()
        st.copy(selectedPackages = st.selectedPackages - visiblePkgs)
    }
}

fun RevBackupViewModel.selectUnbackedUpApps() {
    enterAppsMode(AppsScreenMode.BACKUP_PENDING_APPS, fromBatchMenu = true)
}

fun RevBackupViewModel.startQuickBackupUserApps(onlyMissing: Boolean = false) {
    val st = _appsState.value
    val updatedPkgs = if (onlyMissing) st.updatedSinceBackupPackages else emptySet()
    val targets = st.apps.filter { app ->
        !app.isSystem && app.isInstalled && !app.excluded && (!onlyMissing || app.backupCount == 0 || updatedPkgs.contains(app.packageName))
    }
    if (targets.isEmpty()) {
        engine.emitMessage(if (onlyMissing) "All user apps are already backed up & up to date!" else "No user apps found to back up.")
        return
    }
    val rooted = overview.value.isRooted
    val privileged = rooted || _shizukuStatus.value.permissionGranted
    val cfg = _automateState.value.config
    val template = BackupRequest(
        packageName = "",
        userId = st.selectedUserId,
        mode = BackupMode.FULL,
        compression = CompressionCodec.fromApiKey(cfg.compression),
        items = when {
            rooted -> setOf(BackupItemType.APK, BackupItemType.DATA, BackupItemType.PERMISSIONS)
            privileged -> setOf(BackupItemType.APK, BackupItemType.MEDIA, BackupItemType.PERMISSIONS)
            else -> setOf(BackupItemType.APK, BackupItemType.MEDIA)
        },
        encryptData = cfg.encryptDataDefault,
        encryptApk = cfg.encryptApkDefault,
        verify = cfg.verifyByDefault
    )
    safeLaunch {
        engine.startBackup(
            EngineBackupRequest.BatchApps(
                apps = targets,
                template = template,
                autoCloudUpload = RevFeatureFlags.isCloudEnabled && cfg.autoCloudUpload,
                autoCloudWifiOnly = cfg.autoCloudWifiOnly
            )
        )
    }
    _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.startQuickAppActionBackup(
    scope: QuickAppsActionScope,
    destId: String = "local",
    templateOverride: BackupRequest? = null
) {
    val st = _appsState.value
    val updatedPkgs = st.updatedSinceBackupPackages
    val targets = when (scope) {
        QuickAppsActionScope.ALL_USER -> st.apps.filter { !it.isSystem && it.isInstalled && !it.excluded }
        QuickAppsActionScope.PENDING -> st.apps.filter { !it.isSystem && it.isInstalled && !it.excluded && it.backupCount == 0 }
        QuickAppsActionScope.UPDATED -> st.apps.filter { it.isInstalled && !it.excluded && updatedPkgs.contains(it.packageName) }
        QuickAppsActionScope.REDO_EXISTING -> st.apps.filter { it.isInstalled && !it.excluded && it.backupCount > 0 }
    }
    if (targets.isEmpty()) {
        val emptyMsg = when (scope) {
            QuickAppsActionScope.ALL_USER -> "No installed user apps found to back up."
            QuickAppsActionScope.PENDING -> "All user apps already have backups on this device."
            QuickAppsActionScope.UPDATED -> "No apps have newer installed versions since their last backup."
            QuickAppsActionScope.REDO_EXISTING -> "No existing app backups found to redo."
        }
        engine.emitMessage(emptyMsg)
        return
    }
    val rooted = overview.value.isRooted
    val privileged = rooted || _shizukuStatus.value.permissionGranted
    val cfg = _automateState.value.config
    val effectiveDestId = if (RevFeatureFlags.isCloudEnabled) destId else "local"
    val template = (templateOverride ?: BackupRequest(
        packageName = "",
        userId = st.selectedUserId,
        mode = BackupMode.FULL,
        compression = CompressionCodec.fromApiKey(cfg.compression),
        items = when {
            rooted -> setOf(BackupItemType.APK, BackupItemType.DATA, BackupItemType.PERMISSIONS)
            privileged -> setOf(BackupItemType.APK, BackupItemType.MEDIA, BackupItemType.PERMISSIONS)
            else -> setOf(BackupItemType.APK, BackupItemType.MEDIA)
        },
        encryptData = cfg.encryptDataDefault,
        encryptApk = cfg.encryptApkDefault,
        destId = effectiveDestId,
        verify = cfg.verifyByDefault
    )).copy(
        userId = st.selectedUserId,
        destId = if (RevFeatureFlags.isCloudEnabled) (templateOverride?.destId?.ifBlank { effectiveDestId } ?: effectiveDestId) else "local"
    )
    safeLaunch {
        engine.startBackup(
            EngineBackupRequest.BatchApps(
                apps = targets,
                template = template,
                autoCloudUpload = RevFeatureFlags.isCloudEnabled && (cfg.autoCloudUpload || effectiveDestId != "local"),
                autoCloudWifiOnly = if (effectiveDestId != "local") false else cfg.autoCloudWifiOnly
            )
        )
    }
    _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.prepareQuickBackupApps(
    scope: QuickAppsActionScope,
    destId: String = "local",
    asCloudSync: Boolean = false
): Int {
    val mode = when {
        asCloudSync -> AppsScreenMode.SYNC_DEVICE_TO_CLOUD
        scope == QuickAppsActionScope.ALL_USER -> AppsScreenMode.BACKUP_ALL_APPS
        scope == QuickAppsActionScope.PENDING -> AppsScreenMode.BACKUP_PENDING_APPS
        scope == QuickAppsActionScope.UPDATED -> AppsScreenMode.BACKUP_UPDATED_APPS
        else -> AppsScreenMode.REDO_EXISTING_BACKUPS
    }
    enterAppsMode(mode = mode, fromBatchMenu = false, targetDestId = destId)
    return _appsState.value.selectedPackages.size
}

fun RevBackupViewModel.prepareQuickRestoreApps(scope: QuickRestoreScope): Int {
    val mode = when (scope) {
        QuickRestoreScope.ALL_BACKED_UP -> AppsScreenMode.RESTORE_ALL_APPS
        QuickRestoreScope.MISSING -> AppsScreenMode.RESTORE_MISSING_APPS
        QuickRestoreScope.NEW_VERSIONS -> AppsScreenMode.RESTORE_NEW_VERSIONS
    }
    enterAppsMode(mode = mode, fromBatchMenu = false)
    return _appsState.value.selectedPackages.size
}

fun RevBackupViewModel.deleteMissingAppBackups() {
    safeLaunch {
        val installedPkgs = _appsState.value.apps.filter { it.isInstalled }.map { it.packageName }.toSet()
        val toDelete = _appsState.value.backups.filter { !installedPkgs.contains(it.packageName) }
        if (toDelete.isEmpty()) {
            engine.emitMessage("No backups of missing apps found on this device.")
            return@safeLaunch
        }
        var removed = 0
        toDelete.forEach { rec ->
            if (engine.vault.deleteBackup(rec.ref).getOrDefault(false)) removed++
        }
        engine.emitMessage("Deleted $removed backup snapshot(s) of missing apps")
        refreshApps()
    }
}

fun RevBackupViewModel.emitMessage(message: String) = engine.emitMessage(message)

fun RevBackupViewModel.startVerifyAllBackups() {
    safeLaunch { engine.verify(null) }
    _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.inspectApp(app: AppEntry?) {
    _appsState.update {
        it.copy(
            inspectedApp = app,
            inspectedInstallSource = null,
            inspectedPassStatus = PassphraseStatus(),
            inspectedBackupInfo = null,
            inspectedBackupInfoError = null,
            inspectedSizeBreakdown = null
        )
    }
    if (app != null) {
        safeLaunch {
            val src = if (app.isInstalled) engine.system.getInstallSourceStatus(app.packageName).getOrNull() else null
            val passSt = engine.vault.getPassphraseStatus(app.packageName).getOrDefault(PassphraseStatus())
            _appsState.update { it.copy(inspectedInstallSource = src, inspectedPassStatus = passSt) }
            val sizes = engine.vault.estimateAppSizes(app).getOrNull()
            _appsState.update { st ->
                if (st.inspectedApp?.packageName == app.packageName) st.copy(inspectedSizeBreakdown = sizes) else st
            }
        }
    }
}

fun RevBackupViewModel.inspectBackupDetails(ref: String, passphrase: String = "") {
    _appsState.update { it.copy(inspectedBackupInfo = null, inspectedBackupInfoError = null) }
    safeLaunch {
        engine.vault.loadBackupDetailInfo(ref, passphrase).onOk { info ->
            _appsState.update { it.copy(inspectedBackupInfo = info, inspectedBackupInfoError = null) }
        }.onErr { err ->
            _appsState.update { it.copy(inspectedBackupInfoError = err.message ?: "Failed to inspect backup") }
        }
    }
}

fun RevBackupViewModel.clearInspectedBackupDetails() {
    _appsState.update { it.copy(inspectedBackupInfo = null, inspectedBackupInfoError = null) }
}

fun RevBackupViewModel.startSingleBackup(app: AppEntry, request: BackupRequest) {
    val prefs = uiPreferences.value
    val safeReq = if (RevFeatureFlags.isCloudEnabled) request else request.copy(destId = "local")
    safeLaunch { engine.startBackup(EngineBackupRequest.SingleApp(app, safeReq, RevFeatureFlags.isCloudEnabled && prefs.autoCloudUpload, prefs.autoCloudWifiOnly)) }
    if (!safeReq.dryRun) _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.startBatchBackup(template: BackupRequest) {
    val selected = _appsState.value.apps.filter { _appsState.value.selectedPackages.contains(it.packageName) && it.isInstalled }
    if (selected.isEmpty()) {
        engine.emitMessage("Select at least one installed app to back up.")
        return
    }
    val prefs = uiPreferences.value
    val safeTemplate = if (RevFeatureFlags.isCloudEnabled) template else template.copy(destId = "local")
    safeLaunch { engine.startBackup(EngineBackupRequest.BatchApps(selected, safeTemplate, RevFeatureFlags.isCloudEnabled && prefs.autoCloudUpload, prefs.autoCloudWifiOnly)) }
    clearSelection()
    if (!template.dryRun) _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.startSingleRestore(request: RestoreRequest) {
    safeLaunch { engine.startRestore(EngineRestoreRequest.SingleApp(request)) }
    if (!request.testOnly) _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.startBatchRestoreForSelected(
    passphrase: String,
    spoofInstaller: Boolean,
    includeSsaid: Boolean = false,
    ssaidPackages: List<String> = emptyList(),
    includeNetpolicy: Boolean = false,
    dataOnly: Boolean = false,
    customItems: Set<BackupItemType> = emptySet(),
    allowDowngrade: Boolean = false,
    inPlaceDowngrade: Boolean = false,
    includeMagiskDenyList: Boolean = false
) {
    val selectedPkgs = _appsState.value.selectedPackages
    val latestPerPkg = _appsState.value.backups
        .filter { selectedPkgs.contains(it.packageName) }
        .groupBy { it.packageName }
        .mapNotNull { (_, list) -> list.maxByOrNull { it.createdAt } }
    if (latestPerPkg.isEmpty()) {
        engine.emitMessage("None of the selected apps have backups to restore.")
        return
    }
    val batchItems = when {
        customItems.isNotEmpty() -> customItems
        dataOnly -> setOf(
            BackupItemType.DATA, BackupItemType.DATA_DE, BackupItemType.EXTERNAL,
            BackupItemType.OBB, BackupItemType.MEDIA, BackupItemType.PERMISSIONS
        )
        else -> emptySet()
    }
    safeLaunch {
        engine.startRestore(
            EngineRestoreRequest.BatchApps(
                backups = latestPerPkg,
                items = batchItems,
                password = passphrase,
                userId = _appsState.value.selectedUserId,
                includeSsaid = includeSsaid,
                includeNetpolicy = includeNetpolicy,
                deepSpoof = spoofInstaller,
                allowDowngrade = allowDowngrade,
                inPlaceDowngrade = inPlaceDowngrade,
                includeMagiskDenyList = includeMagiskDenyList,
                ssaidPackages = ssaidPackages.toSet()
            )
        )
    }
    clearSelection()
    _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.startQuickBatchRestore(selectedParts: Set<BackupItemType>) {
    val cfg = _automateState.value.config
    val rooted = overview.value.isRooted
    val privileged = rooted || _shizukuStatus.value.permissionGranted
    val expanded = buildSet {
        addAll(selectedParts)
        if (rooted && selectedParts.contains(BackupItemType.DATA)) {
            add(BackupItemType.DATA_DE)
            if (!cfg.runtimePermissionsRestoreMode.equals("none", ignoreCase = true)) {
                add(BackupItemType.PERMISSIONS)
            }
        } else if (privileged && !rooted &&
            (selectedParts.contains(BackupItemType.APK) || selectedParts.contains(BackupItemType.MEDIA))
        ) {
            if (!cfg.runtimePermissionsRestoreMode.equals("none", ignoreCase = true)) {
                add(BackupItemType.PERMISSIONS)
            }
        }
    }
    startBatchRestoreForSelected(
        passphrase = "",
        spoofInstaller = rooted && (cfg.forcePlayStoreInstaller || cfg.spoofInstallerDefault),
        includeSsaid = rooted && cfg.includeSsaidDefault,
        ssaidPackages = emptyList(),
        includeNetpolicy = rooted && cfg.restoreSpecialDataDefault,
        dataOnly = !expanded.contains(BackupItemType.APK) && expanded.any { it != BackupItemType.APK },
        customItems = expanded,
        allowDowngrade = cfg.allowBatchApkDowngrades,
        inPlaceDowngrade = rooted && cfg.inPlaceApkDowngrades,
        includeMagiskDenyList = rooted && cfg.restoreSpecialDataDefault && cfg.includeMagiskDenyList
    )
}

fun RevBackupViewModel.toggleExcludeApp(pkg: String) {
    safeLaunch {
        val updatedCfg = engine.system.toggleExcludedPackage(pkg).getOrDefault(_automateState.value.config)
        _automateState.update { it.copy(config = updatedCfg) }
        refreshApps()
    }
}

fun RevBackupViewModel.saveAppDefaultItems(pkg: String, items: List<String>) {
    safeLaunch {
        val updatedCfg = engine.system.setAppDefaultItems(pkg, items).getOrDefault(_automateState.value.config)
        _automateState.update { it.copy(config = updatedCfg) }
        engine.emitMessage(if (items.isEmpty()) "Reset to global backup parts for $pkg" else "Saved default backup parts for $pkg")
    }
}

fun RevBackupViewModel.setAppDefaultPassphrase(pkg: String, passphrase: String) {
    safeLaunch {
        val ok = engine.vault.setAppPassphrase(pkg, passphrase).getOrDefault(false)
        val passSt = engine.vault.getPassphraseStatus(pkg).getOrDefault(PassphraseStatus())
        _appsState.update { it.copy(inspectedPassStatus = passSt) }
        engine.emitMessage(
            if (passphrase.isBlank()) "Cleared per-app password"
            else if (ok) "Saved per-app default password"
            else "Could not save per-app password"
        )
    }
}

fun RevBackupViewModel.toggleBackupPinned(ref: String, pinned: Boolean) {
    safeLaunch {
        if (engine.vault.setBackupPinned(ref, pinned).getOrDefault(false)) {
            engine.emitMessage(if (pinned) "Pinned backup (protected from prune)" else "Unpinned backup")
            refreshApps()
        } else {
            engine.emitMessage("Could not update pin state")
        }
    }
}

fun RevBackupViewModel.updateBackupNote(ref: String, note: String, tagsRaw: String) {
    safeLaunch {
        val tags = tagsRaw.split(",").map { it.trim() }.filter { it.isNotBlank() }
        if (engine.vault.setBackupNote(ref, note, tags).getOrDefault(false)) {
            engine.emitMessage("Updated note & tags")
            refreshApps()
        }
    }
}

fun RevBackupViewModel.toggleBackupLocked(ref: String, locked: Boolean) {
    safeLaunch {
        if (engine.vault.setBackupLocked(ref, locked).getOrDefault(false)) {
            engine.emitMessage(if (locked) "Locked snapshot (protected from delete & prune)" else "Unlocked snapshot")
            refreshApps()
        } else {
            engine.emitMessage("Could not update snapshot lock")
        }
    }
}

fun RevBackupViewModel.saveAppBackupRules(
    pkg: String,
    includeGlobs: List<String>,
    excludeGlobs: List<String>,
    maxSizeMb: Int
) {
    safeLaunch {
        val curr = _automateState.value.config
        val nextInc = curr.appIncludeGlobs.toMutableMap().apply {
            val cleaned = includeGlobs.map { it.trim() }.filter { it.isNotBlank() }
            if (cleaned.isEmpty()) remove(pkg) else put(pkg, cleaned)
        }
        val nextExc = curr.appExcludeGlobs.toMutableMap().apply {
            val cleaned = excludeGlobs.map { it.trim() }.filter { it.isNotBlank() }
            if (cleaned.isEmpty()) remove(pkg) else put(pkg, cleaned)
        }
        val nextLimit = curr.appMaxSizeMb.toMutableMap().apply {
            if (maxSizeMb <= 0) remove(pkg) else put(pkg, maxSizeMb)
        }
        val updated = curr.copy(
            appIncludeGlobs = nextInc,
            appExcludeGlobs = nextExc,
            appMaxSizeMb = nextLimit
        )
        engine.system.saveConfig(updated)
        _automateState.update { it.copy(config = updated) }
        engine.emitMessage("Saved backup filter & size rules for $pkg")
    }
}

fun RevBackupViewModel.deleteBackup(ref: String) {
    safeLaunch {
        if (engine.vault.deleteBackup(ref).getOrDefault(false)) {
            engine.emitMessage("Backup deleted")
            refreshApps()
        } else {
            engine.emitMessage("Snapshot is locked — unlock it before deleting")
        }
    }
}

fun RevBackupViewModel.prunePackage(pkg: String, keep: Int) {
    safeLaunch {
        val msg = engine.vault.prunePackage(pkg, keep).getOrDefault("Prune failed")
        engine.emitMessage(msg)
        refreshApps()
    }
}

fun RevBackupViewModel.applyInstallSource(pkg: String, mode: String) {
    engine.system.applyInstallSourceMode(pkg, mode)
}
