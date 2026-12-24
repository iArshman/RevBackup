package com.revbackup.app.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.revbackup.core.api.*
import com.revbackup.core.model.*
import kotlinx.coroutines.flow.update

fun RevBackupViewModel.refreshSystemTools() {
    safeLaunch {
        val categories = engine.vault.loadSpecialCategories().getOrDefault(emptyList())
        val specialBackups = engine.vault.loadSpecialBackups().getOrDefault(emptyList())
        val volumes = engine.vault.loadVolumes().getOrDefault(emptyList())
        val browsePath = _systemState.value.currentBrowsePath.ifBlank {
            volumes.firstOrNull()?.path ?: "/sdcard"
        }
        val (parent, entries) = engine.vault.listDirectory(browsePath, includeHidden = true).getOrDefault(null to emptyList())
        val pathBackups = engine.vault.loadPathBackups().getOrDefault(emptyList())
        val folderItems = engine.vault.listFolderItems().getOrDefault(emptyList())
        val adbNodes = engine.system.listAdbTree(_systemState.value.adbCurrentPath).getOrDefault(emptyList())
        val adbBackups = engine.system.loadAdbBackups().getOrDefault(emptyList())
        val (mountStatus, mounts) = engine.system.loadSysMountInfo().getOrDefault(SysMountStatus() to emptyList())

        _systemState.update {
            it.copy(
                specialCategories = categories,
                specialBackups = specialBackups,
                volumes = volumes,
                currentBrowsePath = browsePath,
                parentBrowsePath = parent,
                directoryEntries = entries,
                pathBackups = pathBackups,
                folderItems = folderItems,
                adbNodes = adbNodes,
                adbBackups = adbBackups,
                sysMountStatus = mountStatus,
                sysMounts = mounts
            )
        }
    }
}

fun RevBackupViewModel.browseDirectory(path: String) {
    safeLaunch {
        val (parent, entries) = engine.vault.listDirectory(path, includeHidden = true).getOrDefault(null to emptyList())
        _systemState.update {
            it.copy(currentBrowsePath = path, parentBrowsePath = parent, directoryEntries = entries)
        }
    }
}

fun RevBackupViewModel.createDirectory(name: String) {
    safeLaunch {
        val curr = _systemState.value.currentBrowsePath
        engine.vault.makeDirectory(curr, name).onOk {
            engine.emitMessage("Created folder '$name'")
            browseDirectory(curr)
        }.onErr {
            engine.emitMessage(it.message ?: "Failed to create folder")
        }
    }
}

fun RevBackupViewModel.startSpecialBackup(
    cats: List<String>,
    compression: String,
    password: String,
    portableJson: Boolean,
    wallpaperPickUri: Uri? = null,
    destId: String = "local",
    selectedAddresses: Set<String> = emptySet(),
    selectedCallKeys: Set<String> = emptySet()
) {
    safeLaunch {
        engine.startBackup(
            EngineBackupRequest.SpecialPhoneData(
                categories = cats,
                password = password,
                destId = destId.ifBlank { "local" },
                wallpaperPickUri = wallpaperPickUri,
                portableJson = portableJson,
                selectedAddresses = selectedAddresses,
                selectedCallKeys = selectedCallKeys
            )
        )
    }
    _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.startSpecialRestore(
    ref: String,
    cats: List<String>,
    password: String,
    selectedAddresses: Set<String> = emptySet(),
    selectedCallKeys: Set<String> = emptySet()
) {
    safeLaunch {
        engine.startRestore(
            EngineRestoreRequest.SpecialPhoneData(
                ref = ref,
                categories = cats,
                password = password,
                selectedAddresses = selectedAddresses,
                selectedCallKeys = selectedCallKeys
            )
        )
    }
    _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.deleteSpecialBackup(ref: String) {
    safeLaunch {
        if (engine.vault.deleteBackup(ref).getOrDefault(false)) {
            engine.emitMessage("Removed backup snapshot")
            refreshSystemTools()
        } else {
            engine.emitMessage("Could not remove backup snapshot")
        }
    }
}

fun RevBackupViewModel.startPathBackup(path: String, compression: String, password: String, mode: String = "full") {
    safeLaunch { engine.startBackup(EngineBackupRequest.LocalPath(path, compression, password, mode = mode)) }
    _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.startPathRestore(ref: String, password: String, customTargetPath: String = "") {
    startPathRestore(ref, password, customTargetPath, FolderRestoreStrategy.OVERWRITE)
}

fun RevBackupViewModel.startPathRestore(
    ref: String,
    password: String,
    customTargetPath: String,
    strategy: FolderRestoreStrategy
) {
    safeLaunch { engine.startRestore(EngineRestoreRequest.LocalPath(ref, password, customTargetPath, strategy)) }
    _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.deletePathBackup(ref: String) {
    safeLaunch {
        if (engine.vault.deleteBackup(ref).getOrDefault(false)) {
            engine.emitMessage("Removed folder backup")
            refreshSystemTools()
        } else {
            engine.emitMessage("Could not remove folder backup")
        }
    }
}

fun RevBackupViewModel.startSafPathBackup(treeUri: Uri, password: String) {
    runCatching {
        getApplication<Application>().contentResolver.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    }
    safeLaunch { engine.startBackup(EngineBackupRequest.SafTree(treeUri, password)) }
    _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.startSafPathRestore(ref: String, targetTreeUri: Uri?, password: String) {
    if (targetTreeUri != null) {
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                targetTreeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
    }
    safeLaunch { engine.startRestore(EngineRestoreRequest.SafTree(ref, targetTreeUri, password)) }
    _showOpProgressOverlay.value = true
}

fun RevBackupViewModel.addFolderBookmark(treeUri: Uri) {
    val resolver = getApplication<Application>().contentResolver
    runCatching {
        resolver.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    }
    val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrDefault("")
    val displayName = docId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Selected Folder" }
    val entry = FolderBookmark(
        id = "bm_${System.currentTimeMillis()}",
        name = displayName,
        uriOrPath = treeUri.toString(),
        isSafUri = true,
        addedAt = RevFormatters.nowIso()
    )
    safeLaunch {
        val current = uiPreferences.value.folderBookmarks
        if (current.none { it.uriOrPath == entry.uriOrPath }) {
            prefsRepo.saveFolderBookmarks(current + entry)
            engine.emitMessage("Added folder '$displayName'")
        } else {
            engine.emitMessage("Folder '$displayName' is already bookmarked")
        }
    }
}

fun RevBackupViewModel.removeFolderBookmark(id: String) {
    safeLaunch {
        val updated = uiPreferences.value.folderBookmarks.filterNot { it.id == id }
        prefsRepo.saveFolderBookmarks(updated)
        engine.emitMessage("Removed bookmarked folder")
    }
}

fun RevBackupViewModel.addLocalFolderBookmark(path: String) {
    val clean = path.trim().trimEnd('/').ifBlank { return }
    val displayName = clean.substringAfterLast('/').ifBlank { "Storage" }
    val entry = FolderBookmark(
        id = "bm_${System.currentTimeMillis()}",
        name = displayName,
        uriOrPath = clean,
        isSafUri = false,
        addedAt = RevFormatters.nowIso()
    )
    safeLaunch {
        val current = uiPreferences.value.folderBookmarks
        if (current.none { it.uriOrPath.trimEnd('/') == clean }) {
            prefsRepo.saveFolderBookmarks(current + entry)
            engine.emitMessage("Added folder '$displayName'")
        } else {
            engine.emitMessage("Folder '$displayName' is already added")
        }
    }
}

fun RevBackupViewModel.backupBookmarkedFolder(bookmark: FolderBookmark, password: String, mode: String = "incremental") {
    if (bookmark.isSafUri) {
        safeLaunch { engine.startBackup(EngineBackupRequest.SafTree(Uri.parse(bookmark.uriOrPath), password)) }
        _showOpProgressOverlay.value = true
    } else {
        startPathBackup(bookmark.uriOrPath, _automateState.value.config.folderCompression, password, mode)
    }
}

fun RevBackupViewModel.isDefaultSmsApp(): Boolean = engine.vault.isDefaultSmsApp()

fun RevBackupViewModel.loadMessagePreviews() {
    safeLaunch {
        _systemState.update { it.copy(isLoadingPreviews = true) }
        val items = engine.vault.loadMessagePreviews(5000).getOrDefault(emptyList())
        _systemState.update { it.copy(messagePreviews = items, isLoadingPreviews = false) }
    }
}

fun RevBackupViewModel.loadCallLogPreviews() {
    safeLaunch {
        _systemState.update { it.copy(isLoadingPreviews = true) }
        val items = engine.vault.loadCallLogPreviews(60).getOrDefault(emptyList())
        _systemState.update { it.copy(callLogPreviews = items, isLoadingPreviews = false) }
    }
}

fun RevBackupViewModel.loadRootWifiNetworks() {
    safeLaunch {
        _systemState.update { it.copy(isLoadingPreviews = true) }
        val nets = engine.vault.loadRootWifiNetworks().getOrDefault(emptyList())
        _systemState.update { it.copy(wifiNetworks = nets, isLoadingPreviews = false) }
    }
}

fun RevBackupViewModel.browseAdbPath(path: String) {
    safeLaunch {
        val nodes = engine.system.listAdbTree(path).getOrDefault(emptyList())
        _systemState.update { it.copy(adbCurrentPath = path, adbNodes = nodes) }
    }
}

fun RevBackupViewModel.toggleAdbSelection(relPath: String) {
    _systemState.update { st ->
        val next = if (st.adbSelectedPaths.contains(relPath)) st.adbSelectedPaths - relPath else st.adbSelectedPaths + relPath
        st.copy(adbSelectedPaths = next)
    }
}

fun RevBackupViewModel.measureAdbPath(relPath: String) {
    safeLaunch {
        val full = if (relPath.startsWith("/")) relPath else "/data/adb/$relPath"
        val sz = engine.system.measureAdbSubtree(full).getOrDefault(0L)
        _systemState.update { it.copy(adbSizeCache = it.adbSizeCache + (relPath to sz)) }
    }
}

fun RevBackupViewModel.loadAdbIndex(ref: String) {
    safeLaunch {
        val lines = engine.system.loadAdbBackupIndex(ref).getOrDefault(emptyList())
        _systemState.update { it.copy(adbRestoreIndex = lines) }
    }
}

fun RevBackupViewModel.startAdbBackup(compression: String, encrypt: Boolean, password: String) {
    safeLaunch { engine.startBackup(EngineBackupRequest.AdbTree(_systemState.value.adbSelectedPaths.toList(), compression, encrypt, password)) }
}

fun RevBackupViewModel.startAdbRestore(ref: String, paths: List<String>, password: String) {
    safeLaunch { engine.startRestore(EngineRestoreRequest.AdbTree(ref, paths, password)) }
}

fun RevBackupViewModel.mountInstalledApp(pkg: String, priv: Boolean) {
    safeLaunch {
        engine.system.mountInstalledApp(pkg, priv).onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshSystemTools()
    }
}

fun RevBackupViewModel.mountSideloadedApk(apkPath: String, splitsRaw: String, priv: Boolean, pkgName: String) {
    safeLaunch {
        val splits = splitsRaw.split(",").map { it.trim() }.filter { it.isNotBlank() }
        engine.system.mountSideloadedApk(apkPath, splits, priv, pkgName).onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshSystemTools()
    }
}

fun RevBackupViewModel.unmountApp(pkg: String) {
    safeLaunch {
        engine.system.unmountSystemApp(pkg).onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshSystemTools()
    }
}

fun RevBackupViewModel.runSysMountMaintenance(verb: String) {
    safeLaunch {
        engine.system.runSysMountMaintenance(verb).onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshSystemTools()
    }
}
