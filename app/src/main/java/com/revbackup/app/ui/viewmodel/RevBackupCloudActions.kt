package com.revbackup.app.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.revbackup.app.RevFeatureFlags
import com.revbackup.core.api.*
import com.revbackup.core.model.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive

fun RevBackupViewModel.refreshCloud() {
    if (!RevFeatureFlags.isCloudEnabled) {
        _cloudState.value = CloudUiState()
        return
    }
    safeLaunch {
        val dests = engine.cloud.loadDestinations().getOrDefault(emptyList())
        val remotes = engine.cloud.loadRcloneRemotes().getOrDefault(emptyList())
        val tg = engine.cloud.checkTelegramSession().getOrDefault(TelegramSessionState())
        val tgBackups = if (tg.loggedIn) engine.cloud.listTelegramBackups().getOrDefault(emptyList()) else emptyList()
        val binStatus = engine.cloud.loadCloudBinaryStatus().getOrDefault(CloudBinaryStatus())
        _cloudState.update {
            it.copy(
                destinations = dests,
                rcloneRemotes = remotes,
                binaryStatus = binStatus,
                telegram = tg,
                telegramBackups = tgBackups
            )
        }
    }
}

fun RevBackupViewModel.addDestination(dest: DestinationConfig, password: String) {
    safeLaunch {
        _cloudState.update {
            it.copy(
                cloudBusy = true,
                cloudStatusMessage = "Saving ${dest.name}…",
                cloudStatusIsError = false,
                connectionFlow = CloudConnectionProgress(
                    providerTitle = dest.name,
                    stage = CloudConnectStage.SAVING,
                    detail = "Saving encrypted credentials & folder settings…"
                )
            )
        }
        engine.cloud.addDestination(dest, password)
            .onOk { msg ->
                _cloudState.update {
                    it.copy(
                        cloudStatusMessage = "Verifying connection to ${dest.name}…",
                        connectionFlow = CloudConnectionProgress(
                            providerTitle = dest.name,
                            stage = CloudConnectStage.VERIFYING,
                            detail = "Checking reachability & write access…"
                        )
                    )
                }
                val testRes = engine.cloud.testDestination(dest.id)
                val testMsg = when (testRes) {
                    is RevResult.Ok -> testRes.value
                    is RevResult.Err -> testRes.error.message
                }
                val testOk = testRes is RevResult.Ok &&
                    !testMsg.contains("fail", ignoreCase = true) &&
                    !testMsg.contains("error", ignoreCase = true) &&
                    !testMsg.contains("unable", ignoreCase = true) &&
                    !testMsg.contains("refusing", ignoreCase = true)
                engine.emitMessage(if (testOk) msg else testMsg)
                _cloudState.update { st ->
                    st.copy(
                        cloudBusy = false,
                        cloudStatusMessage = if (testOk) "${dest.name} connected & verified" else testMsg,
                        cloudStatusIsError = !testOk,
                        destinationTestStatus = st.destinationTestStatus + (dest.id to (testOk to testMsg)),
                        connectionFlow = CloudConnectionProgress(
                            providerTitle = dest.name,
                            stage = if (testOk) CloudConnectStage.CONNECTED else CloudConnectStage.FAILED,
                            detail = if (testOk) testMsg.ifBlank { "Ready for automatic backups & restore" } else testMsg,
                            isError = !testOk
                        )
                    )
                }
            }
            .onErr { err ->
                engine.emitMessage(err.message)
                _cloudState.update {
                    it.copy(
                        cloudBusy = false,
                        cloudStatusMessage = err.message,
                        cloudStatusIsError = true,
                        connectionFlow = CloudConnectionProgress(
                            providerTitle = dest.name,
                            stage = CloudConnectStage.FAILED,
                            detail = err.message,
                            isError = true
                        )
                    )
                }
            }
        refreshCloud()
    }
}

fun RevBackupViewModel.clearCloudStatus() {
    _cloudState.update { it.copy(cloudStatusMessage = null, cloudStatusIsError = false) }
}

fun RevBackupViewModel.clearConnectionFlow() {
    _cloudState.update { it.copy(connectionFlow = CloudConnectionProgress()) }
}

fun RevBackupViewModel.clearTelegramStatus() {
    _cloudState.update { it.copy(telegramStatusMessage = null, telegramStatusIsError = false) }
}

fun RevBackupViewModel.addSafCloudDestination(customName: String, treeUri: Uri) {
    val resolver = getApplication<Application>().contentResolver
    runCatching {
        resolver.takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    }
    val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrDefault("")
    val inferredName = customName.ifBlank {
        docId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Synced Folder" }
    }
    val destId = "saf_" + inferredName.lowercase().replace(Regex("[^a-z0-9]"), "").take(12).ifBlank { "cloud" }
    addDestination(
        DestinationConfig(
            id = destId,
            name = inferredName,
            type = "saf",
            pathOrRemote = treeUri.toString(),
            lastTestStatus = "Connected"
        ),
        ""
    )
}

fun RevBackupViewModel.testDestination(id: String) {
    safeLaunch {
        val destName = _cloudState.value.destinations.firstOrNull { it.id == id }?.name ?: "cloud storage"
        _cloudState.update {
            it.copy(
                cloudBusy = true,
                testingDestId = id,
                cloudStatusMessage = "Checking connection to $destName…",
                cloudStatusIsError = false
            )
        }
        val res = engine.cloud.testDestination(id)
        val ok = res is RevResult.Ok &&
            !res.value.contains("fail", ignoreCase = true) &&
            !res.value.contains("error", ignoreCase = true) &&
            !res.value.contains("unable", ignoreCase = true)
        val msg = when (res) {
            is RevResult.Ok -> res.value
            is RevResult.Err -> res.error.message
        }
        engine.emitMessage(msg)
        _cloudState.update { st ->
            st.copy(
                cloudBusy = false,
                testingDestId = null,
                cloudStatusMessage = if (ok) "$destName is connected and ready" else msg,
                cloudStatusIsError = !ok,
                destinations = st.destinations.map { if (it.id == id) it.copy(lastTestStatus = msg) else it },
                destinationTestStatus = st.destinationTestStatus + (id to (ok to msg))
            )
        }
    }
}

fun RevBackupViewModel.runCloudDiagnostics(destId: String) {
    safeLaunch {
        _cloudState.update { it.copy(isRunningCloudMaintenance = true) }
        when (val res = engine.cloud.runCloudDiagnostics(destId)) {
            is RevResult.Ok -> {
                _cloudState.update { it.copy(diagnosticReport = res.value, isRunningCloudMaintenance = false) }
                engine.emitMessage(res.value.detail.ifBlank { if (res.value.reachable && res.value.authenticated) "Cloud destination healthy (${res.value.latencyMs} ms)" else "Cloud diagnostics detected issues" })
            }
            is RevResult.Err -> {
                _cloudState.update { it.copy(isRunningCloudMaintenance = false) }
                engine.emitMessage(res.error.message)
            }
        }
    }
}

fun RevBackupViewModel.clearCloudDiagnostics() {
    _cloudState.update { it.copy(diagnosticReport = null) }
}

fun RevBackupViewModel.scanCloudOrphans(destId: String) {
    safeLaunch {
        _cloudState.update { it.copy(isRunningCloudMaintenance = true, orphanScanDestId = destId) }
        when (val res = engine.cloud.scanCloudOrphans(destId)) {
            is RevResult.Ok -> {
                _cloudState.update {
                    it.copy(
                        cloudOrphans = res.value,
                        orphanScanDestId = destId,
                        isRunningCloudMaintenance = false
                    )
                }
                engine.emitMessage(
                    if (res.value.isEmpty()) "Cloud vault is clean — no stale or orphaned entries found"
                    else "Found ${res.value.size} cloud orphan/stale entry(s)"
                )
            }
            is RevResult.Err -> {
                _cloudState.update { it.copy(isRunningCloudMaintenance = false) }
                engine.emitMessage(res.error.message)
            }
        }
    }
}

fun RevBackupViewModel.deleteCloudOrphans(destId: String, orphans: List<CloudOrphanEntry>) {
    if (orphans.isEmpty()) return
    safeLaunch {
        _cloudState.update { it.copy(isRunningCloudMaintenance = true) }
        when (val res = engine.cloud.deleteCloudOrphans(destId, orphans)) {
            is RevResult.Ok -> {
                val deletedRefs = orphans.map { it.remoteRef }.toSet()
                _cloudState.update { st ->
                    st.copy(
                        cloudOrphans = st.cloudOrphans.filterNot { it.remoteRef in deletedRefs },
                        isRunningCloudMaintenance = false
                    )
                }
                engine.emitMessage("Cleaned ${res.value}/${orphans.size} cloud orphan(s)")
            }
            is RevResult.Err -> {
                _cloudState.update { it.copy(isRunningCloudMaintenance = false) }
                engine.emitMessage(res.error.message)
            }
        }
    }
}

fun RevBackupViewModel.clearCloudOrphans() {
    _cloudState.update { it.copy(cloudOrphans = emptyList(), orphanScanDestId = "") }
}

fun RevBackupViewModel.deleteDestination(id: String) {
    safeLaunch {
        if (engine.cloud.deleteDestination(id).getOrDefault(false)) {
            engine.emitMessage("Deleted destination '$id'")
            refreshCloud()
        }
    }
}

fun RevBackupViewModel.addRcloneRemote(
    name: String,
    backend: String,
    params: Map<String, String>,
    folderPath: String = "RevBackup"
) {
    safeLaunch {
        val displayName = name.trim().ifBlank { backend.replaceFirstChar { it.uppercase() } }
        val remoteSlug = displayName.lowercase().replace(Regex("[^a-z0-9_-]"), "_").trim('_').ifBlank { backend }
        val createdDestId = "rc_$remoteSlug"
        _cloudState.update {
            it.copy(
                cloudBusy = true,
                cloudStatusMessage = "Saving $displayName…",
                cloudStatusIsError = false,
                connectionFlow = CloudConnectionProgress(
                    providerTitle = displayName,
                    stage = CloudConnectStage.SAVING,
                    detail = "Saving cloud account & folder path…"
                )
            )
        }
        engine.cloud.addRcloneRemote(
            name = name,
            backend = backend,
            params = params,
            autoCreateDestination = true,
            folderPath = folderPath
        ).onOk { msg ->
            _cloudState.update {
                it.copy(
                    cloudStatusMessage = "Verifying $displayName connection…",
                    connectionFlow = CloudConnectionProgress(
                        providerTitle = displayName,
                        stage = CloudConnectStage.VERIFYING,
                        detail = "Checking access to /$folderPath…"
                    )
                )
            }
            val testRes = engine.cloud.testDestination(createdDestId)
            val testMsg = when (testRes) {
                is RevResult.Ok -> testRes.value
                is RevResult.Err -> testRes.error.message
            }
            val testOk = testRes is RevResult.Ok &&
                !testMsg.contains("fail", ignoreCase = true) &&
                !testMsg.contains("error", ignoreCase = true) &&
                !testMsg.contains("unable", ignoreCase = true)
            engine.emitMessage(if (testOk) msg else testMsg)
            _cloudState.update { st ->
                st.copy(
                    cloudBusy = false,
                    oauthTokenResult = "",
                    oauthPendingUrl = "",
                    cloudStatusMessage = if (testOk) "$displayName connected & ready" else testMsg,
                    cloudStatusIsError = !testOk,
                    destinationTestStatus = st.destinationTestStatus + (createdDestId to (testOk to testMsg)),
                    connectionFlow = CloudConnectionProgress(
                        providerTitle = displayName,
                        stage = if (testOk) CloudConnectStage.CONNECTED else CloudConnectStage.FAILED,
                        detail = if (testOk) testMsg.ifBlank { "Ready to sync backups to $displayName" } else testMsg,
                        isError = !testOk
                    )
                )
            }
        }.onErr { err ->
            engine.emitMessage(err.message)
            _cloudState.update {
                it.copy(
                    cloudBusy = false,
                    oauthTokenResult = "",
                    oauthPendingUrl = "",
                    cloudStatusMessage = err.message,
                    cloudStatusIsError = true,
                    connectionFlow = CloudConnectionProgress(
                        providerTitle = displayName,
                        stage = CloudConnectStage.FAILED,
                        detail = err.message,
                        isError = true
                    )
                )
            }
        }
        refreshCloud()
    }
}

fun RevBackupViewModel.fetchCloudBinaries() {
    if (_cloudState.value.isInstallingRclone) return
    safeLaunch {
        _cloudState.update {
            it.copy(
                isInstallingRclone = true,
                cloudBusy = true,
                cloudStatusMessage = "Downloading official rclone engine…",
                cloudStatusIsError = false
            )
        }
        engine.cloud.installRcloneBinary()
            .onOk { summary ->
                _cloudState.update {
                    it.copy(
                        isInstallingRclone = false,
                        cloudBusy = false,
                        cloudStatusMessage = summary,
                        cloudStatusIsError = false
                    )
                }
            }
            .onErr { err ->
                _cloudState.update {
                    it.copy(
                        isInstallingRclone = false,
                        cloudBusy = false,
                        cloudStatusMessage = err.message,
                        cloudStatusIsError = true
                    )
                }
            }
        refreshCloud()
    }
}

fun RevBackupViewModel.installGdriveCompanion() {
    safeLaunch {
        engine.cloud.installGdriveCompanion().onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshCloud()
    }
}

fun RevBackupViewModel.deleteRcloneRemote(name: String) {
    safeLaunch {
        if (engine.cloud.deleteRcloneRemote(name).getOrDefault(false)) {
            engine.emitMessage("Removed remote '$name'")
            refreshCloud()
        }
    }
}

fun RevBackupViewModel.startRcloneOAuth(backend: String) {
    oauthPollJob?.cancel()
    safeLaunch {
        _cloudState.update {
            it.copy(
                cloudBusy = true,
                cloudStatusMessage = "Starting $backend browser sign-in…",
                cloudStatusIsError = false
            )
        }
        engine.cloud.startRcloneOAuth(backend).onOk { url ->
            _cloudState.update {
                it.copy(
                    oauthPendingUrl = url,
                    cloudBusy = false,
                    cloudStatusMessage = "Complete sign-in in browser, then return to RevBackup",
                    cloudStatusIsError = false
                )
            }
            engine.emitMessage("Browser opened for $backend sign-in")
            oauthPollJob = safeLaunch {
                repeat(120) {
                    if (!isActive || _cloudState.value.oauthPendingUrl.isBlank()) return@safeLaunch
                    delay(1000L)
                    val poll = engine.cloud.pollRcloneOAuth()
                    poll.onOk { (done, token) ->
                        if (done && token.isNotBlank()) {
                            _cloudState.update {
                                it.copy(
                                    oauthTokenResult = token,
                                    oauthPendingUrl = "",
                                    cloudStatusMessage = "Signed in! Tap Connect to save.",
                                    cloudStatusIsError = false
                                )
                            }
                            engine.emitMessage("Account signed in — tap Connect to finish!")
                            return@safeLaunch
                        }
                    }.onErr { err ->
                        _cloudState.update {
                            it.copy(
                                oauthPendingUrl = "",
                                cloudStatusMessage = err.message,
                                cloudStatusIsError = true
                            )
                        }
                        engine.emitMessage(err.message)
                        return@safeLaunch
                    }
                }
            }
        }.onErr { err ->
            _cloudState.update {
                it.copy(
                    cloudBusy = false,
                    cloudStatusMessage = err.message,
                    cloudStatusIsError = true
                )
            }
            engine.emitMessage(err.message)
        }
    }
}

fun RevBackupViewModel.pollRcloneOAuth() {
    safeLaunch {
        engine.cloud.pollRcloneOAuth().onOk { (done, token) ->
            if (done && token.isNotBlank()) {
                oauthPollJob?.cancel()
                _cloudState.update {
                    it.copy(
                        oauthTokenResult = token,
                        oauthPendingUrl = "",
                        cloudStatusMessage = "Account signed in — tap Connect to finish!",
                        cloudStatusIsError = false
                    )
                }
                engine.emitMessage("Account signed in — tap Connect to finish!")
            } else {
                engine.emitMessage("Waiting for browser sign-in…")
            }
        }.onErr { err ->
            oauthPollJob?.cancel()
            _cloudState.update { it.copy(oauthPendingUrl = "") }
            engine.emitMessage(err.message)
        }
    }
}

fun RevBackupViewModel.cancelRcloneOAuth() {
    oauthPollJob?.cancel()
    safeLaunch {
        engine.cloud.cancelRcloneOAuth()
        _cloudState.update { it.copy(oauthPendingUrl = "", cloudBusy = false) }
        engine.emitMessage("Cancelled browser sign-in")
    }
}

fun RevBackupViewModel.loadRcloneBackups(destId: String) {
    safeLaunch {
        _cloudState.update {
            it.copy(
                cloudBusy = true,
                browsingDestId = destId,
                activeRcloneDestId = destId,
                cloudStatusMessage = "Loading backups from cloud…",
                cloudStatusIsError = false
            )
        }
        val list = engine.cloud.listRcloneBackups(destId).getOrDefault(emptyList())
        _cloudState.update {
            it.copy(
                activeRcloneDestId = destId,
                browsingDestId = null,
                rcloneBackups = list,
                cloudBusy = false,
                cloudStatusMessage = if (list.isEmpty()) "No backups found in this cloud folder yet." else "Loaded ${list.size} cloud backup(s)",
                cloudStatusIsError = false
            )
        }
    }
}

fun RevBackupViewModel.pullRcloneBackup(destId: String, rref: String) {
    _cloudState.update {
        it.copy(
            downloadingCloudRrefs = it.downloadingCloudRrefs + rref,
            cloudBusy = true,
            cloudStatusMessage = "Downloading backup from cloud…",
            cloudStatusIsError = false
        )
    }
    _showOpProgressOverlay.value = true
    engine.cloud.pullRcloneBackup(destId, rref)
    safeLaunch {
        engine.awaitRunningOperations(timeoutMs = 180_000L)
        refreshApps()
        _cloudState.update {
            it.copy(
                downloadingCloudRrefs = it.downloadingCloudRrefs - rref,
                downloadedCloudRrefs = it.downloadedCloudRrefs + rref,
                cloudBusy = false,
                cloudStatusMessage = "Downloaded to your phone — ready to restore",
                cloudStatusIsError = false
            )
        }
    }
}

/**
 * 1-tap Cloud Restore: downloads the backup from cloud, waits for the download
 * to finish, refreshes local backups, and immediately starts restoring that app automatically.
 */
fun RevBackupViewModel.downloadAndRestoreCloudBackup(destId: String, rref: String, packageName: String) {
    safeLaunch {
        _cloudState.update {
            it.copy(
                downloadingCloudRrefs = it.downloadingCloudRrefs + rref,
                restoringCloudRrefs = it.restoringCloudRrefs + rref,
                cloudBusy = true,
                cloudStatusMessage = "Downloading ${packageName.ifBlank { rref }} from cloud…",
                cloudStatusIsError = false
            )
        }
        _showOpProgressOverlay.value = true
        engine.cloud.pullRcloneBackup(destId, rref)
        engine.awaitRunningOperations(timeoutMs = 180_000L)
        val (apps, backups) = engine.listApps(_appsState.value.selectedUserId).getOrDefault(emptyList<AppEntry>() to emptyList())
        _appsState.update { it.copy(apps = apps, backups = backups) }
        val matched = backups
            .filter { rec ->
                (packageName.isNotBlank() && rec.packageName.equals(packageName, ignoreCase = true)) ||
                    rec.ref.contains(rref, ignoreCase = true)
            }
            .maxByOrNull { it.createdAt }
        _cloudState.update {
            it.copy(
                downloadingCloudRrefs = it.downloadingCloudRrefs - rref,
                downloadedCloudRrefs = it.downloadedCloudRrefs + rref
            )
        }
        if (matched != null) {
            _cloudState.update {
                it.copy(
                    cloudStatusMessage = "Download complete — restoring ${matched.label.ifBlank { matched.packageName }}…",
                    cloudStatusIsError = false
                )
            }
            engine.startRestore(
                EngineRestoreRequest.SingleApp(
                    RestoreRequest(
                        ref = matched.ref,
                        packageName = matched.packageName
                    )
                )
            )
            engine.awaitRunningOperations(timeoutMs = 180_000L)
            refreshApps()
            _cloudState.update {
                it.copy(
                    restoringCloudRrefs = it.restoringCloudRrefs - rref,
                    cloudBusy = false,
                    cloudStatusMessage = "Restored ${matched.label.ifBlank { matched.packageName }} from cloud",
                    cloudStatusIsError = false
                )
            }
        } else {
            _cloudState.update {
                it.copy(
                    restoringCloudRrefs = it.restoringCloudRrefs - rref,
                    cloudBusy = false,
                    cloudStatusMessage = "Downloaded to local vault. Open Apps or Folders to finish restoring.",
                    cloudStatusIsError = false
                )
            }
        }
    }
}

fun RevBackupViewModel.downloadAndRestoreTelegramBackup(entry: TelegramBackupEntry) {
    safeLaunch {
        _cloudState.update {
            it.copy(
                downloadingCloudRrefs = it.downloadingCloudRrefs + entry.messageId,
                restoringCloudRrefs = it.restoringCloudRrefs + entry.messageId,
                cloudBusy = true,
                cloudStatusMessage = "Downloading ${entry.name} from Telegram…",
                cloudStatusIsError = false
            )
        }
        _showOpProgressOverlay.value = true
        engine.cloud.pullTelegramBackup(entry)
        engine.awaitRunningOperations(timeoutMs = 180_000L)
        val (apps, backups) = engine.listApps(_appsState.value.selectedUserId).getOrDefault(emptyList<AppEntry>() to emptyList())
        _appsState.update { it.copy(apps = apps, backups = backups) }
        val guessedPkg = entry.name.substringBefore('/').substringBefore(' ')
        val matched = backups
            .filter { rec ->
                (guessedPkg.isNotBlank() && rec.packageName.equals(guessedPkg, ignoreCase = true)) ||
                    entry.name.contains(rec.packageName, ignoreCase = true)
            }
            .maxByOrNull { it.createdAt }
        _cloudState.update {
            it.copy(
                downloadingCloudRrefs = it.downloadingCloudRrefs - entry.messageId,
                downloadedCloudRrefs = it.downloadedCloudRrefs + entry.messageId
            )
        }
        if (matched != null) {
            _cloudState.update {
                it.copy(cloudStatusMessage = "Restoring ${matched.label.ifBlank { matched.packageName }}…")
            }
            engine.startRestore(
                EngineRestoreRequest.SingleApp(
                    RestoreRequest(ref = matched.ref, packageName = matched.packageName)
                )
            )
            engine.awaitRunningOperations(timeoutMs = 180_000L)
            refreshApps()
            _cloudState.update {
                it.copy(
                    restoringCloudRrefs = it.restoringCloudRrefs - entry.messageId,
                    cloudBusy = false,
                    cloudStatusMessage = "Restored ${matched.label.ifBlank { matched.packageName }} from Telegram"
                )
            }
        } else {
            _cloudState.update {
                it.copy(
                    restoringCloudRrefs = it.restoringCloudRrefs - entry.messageId,
                    cloudBusy = false,
                    cloudStatusMessage = "Downloaded ${entry.name} to your local vault."
                )
            }
        }
    }
}

fun RevBackupViewModel.deleteRcloneBackup(destId: String, rref: String) {
    safeLaunch {
        if (engine.cloud.deleteRcloneBackup(destId, rref).getOrDefault(false)) {
            engine.emitMessage("Deleted remote backup $rref")
            loadRcloneBackups(destId)
        }
    }
}

fun RevBackupViewModel.loadGdriveBackups(destId: String) {
    safeLaunch {
        val list = engine.cloud.listGdriveBackups(destId).getOrDefault(emptyList())
        _cloudState.update { it.copy(activeGdriveDestId = destId, gdriveBackups = list) }
    }
}

fun RevBackupViewModel.pullGdriveBackup(entry: GdriveBackupEntry) {
    _cloudState.update { it.copy(downloadingCloudRrefs = it.downloadingCloudRrefs + entry.rref) }
    _showOpProgressOverlay.value = true
    engine.cloud.pullGdriveBackup(entry)
    safeLaunch {
        delay(900L)
        _cloudState.update {
            it.copy(
                downloadingCloudRrefs = it.downloadingCloudRrefs - entry.rref,
                downloadedCloudRrefs = it.downloadedCloudRrefs + entry.rref
            )
        }
    }
}

fun RevBackupViewModel.deleteGdriveBackup(entry: GdriveBackupEntry) {
    safeLaunch {
        if (engine.cloud.deleteGdriveBackup(entry).getOrDefault(false)) {
            engine.emitMessage("Deleted Drive backup ${entry.rref}")
            loadGdriveBackups(entry.destId)
        }
    }
}

fun RevBackupViewModel.detectTelegramChat(botToken: String) {
    safeLaunch {
        _cloudState.update {
            it.copy(
                telegramBusy = true,
                telegramStatusMessage = "Looking for your Telegram channel…",
                telegramStatusIsError = false
            )
        }
        engine.cloud.detectTelegramChat(botToken).onOk { (chatId, title) ->
            _cloudState.update {
                it.copy(
                    telegramBusy = false,
                    telegramStatusMessage = "Found $title ($chatId)",
                    telegramStatusIsError = false,
                    telegram = it.telegram.copy(
                        detectedChatId = chatId,
                        detectedChatTitle = title
                    )
                )
            }
            engine.emitMessage("Detected chat: $title ($chatId)")
        }.onErr { err ->
            val msg = err.message
            _cloudState.update {
                it.copy(
                    telegramBusy = false,
                    telegramStatusMessage = msg,
                    telegramStatusIsError = true
                )
            }
            engine.emitMessage(msg)
        }
    }
}

fun RevBackupViewModel.connectTelegramBot(botToken: String, chatId: String) {
    safeLaunch {
        _cloudState.update {
            it.copy(
                telegramBusy = true,
                telegramStatusMessage = "Connecting bot & verifying channel access…",
                telegramStatusIsError = false
            )
        }
        engine.cloud.connectTelegramBot(botToken, chatId).onOk { session ->
            _cloudState.update {
                it.copy(
                    telegramBusy = false,
                    telegramStatusMessage = "Connected to ${session.channelDisplay.ifBlank { session.chatId }}!",
                    telegramStatusIsError = false,
                    telegram = session
                )
            }
            engine.emitMessage("Connected Telegram Cloud (${session.channelDisplay})")
            refreshCloud()
        }.onErr { err ->
            val msg = err.message
            _cloudState.update {
                it.copy(
                    telegramBusy = false,
                    telegramStatusMessage = msg,
                    telegramStatusIsError = true
                )
            }
            engine.emitMessage(msg)
        }
    }
}

fun RevBackupViewModel.logoutTelegram() {
    safeLaunch {
        engine.cloud.telegramLogout()
        engine.emitMessage("Logged out of Telegram")
        refreshCloud()
    }
}

fun RevBackupViewModel.pullTelegramBackup(entry: TelegramBackupEntry) {
    _showOpProgressOverlay.value = true
    engine.cloud.pullTelegramBackup(entry)
}

fun RevBackupViewModel.deleteTelegramBackup(messageId: String) {
    safeLaunch {
        if (engine.cloud.deleteTelegramBackup(messageId).getOrDefault(false)) {
            engine.emitMessage("Deleted Telegram backup")
            refreshCloud()
        }
    }
}

fun RevBackupViewModel.saveTelegramProxy(config: TelegramProxyConfig) {
    safeLaunch {
        engine.cloud.saveTelegramProxy(config).onOk { session ->
            _cloudState.update {
                it.copy(
                    telegram = session,
                    telegramProxyTestResult = null
                )
            }
            val summary = if (!session.proxyConfig.enabled) {
                "Telegram proxy disabled (direct connection)"
            } else if (session.proxyConfig.type.equals("MIRROR", ignoreCase = true)) {
                "Telegram API mirror saved"
            } else {
                "Telegram ${session.proxyConfig.type} proxy saved (${session.proxyConfig.host}:${session.proxyConfig.port})"
            }
            engine.emitMessage(summary)
            refreshCloud()
        }.onErr { err ->
            val msg = err.message
            _cloudState.update {
                it.copy(telegramProxyTestResult = false to msg)
            }
            engine.emitMessage(msg)
        }
    }
}

fun RevBackupViewModel.testTelegramProxy(config: TelegramProxyConfig) {
    safeLaunch {
        _cloudState.update {
            it.copy(isTestingTelegramProxy = true, telegramProxyTestResult = null)
        }
        engine.cloud.testTelegramProxy(config).onOk { msg ->
            _cloudState.update {
                it.copy(isTestingTelegramProxy = false, telegramProxyTestResult = true to msg)
            }
        }.onErr { err ->
            _cloudState.update {
                it.copy(
                    isTestingTelegramProxy = false,
                    telegramProxyTestResult = false to err.message
                )
            }
        }
    }
}

fun RevBackupViewModel.clearTelegramProxyTest() {
    _cloudState.update { it.copy(telegramProxyTestResult = null, isTestingTelegramProxy = false) }
}
