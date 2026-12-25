package com.revbackup.core.engine.common

import com.revbackup.core.api.RevError
import com.revbackup.core.api.RevResult
import com.revbackup.core.model.*
import com.revbackup.core.system.RevSystemManager
import java.io.File
import com.revbackup.core.engine.vault.RevVaultStore

internal object RevCloudCoordinatorFactory {
    fun create(
        store: RevVaultStore,
        systemManager: RevSystemManager,
        tracker: RevOperationTracker,
        isRootedProvider: () -> Boolean,
        onRefreshVault: suspend () -> Unit
    ): RevCloudCoordinatorContract = LocalOnlyCloudCoordinator(store)
}

private class LocalOnlyCloudCoordinator(
    private val store: RevVaultStore
) : RevCloudCoordinatorContract {

    private fun unsupported(): RevResult.Err =
        RevResult.Err(
            RevError.OperationFailed(
                message = "Cloud sync is not included in the local-only build",
                code = "ERR_UNSUPPORTED"
            )
        )

    override suspend fun resolveUploadDestination(
        requestedDestId: String,
        autoCloudUpload: Boolean,
        autoCloudWifiOnly: Boolean
    ): Pair<DestinationConfig, String>? = null

    override suspend fun uploadDirToDestination(
        dest: DestinationConfig,
        password: String,
        subFolder: String,
        localDir: File
    ): Result<String> = Result.failure(UnsupportedOperationException("Local-only build"))

    override suspend fun loadDestinations(): RevResult<List<DestinationConfig>> =
        RevResult.Ok(
            listOf(
                DestinationConfig(
                    id = "local",
                    name = "On-device Storage",
                    type = "local",
                    pathOrRemote = store.backupsRoot.absolutePath
                )
            )
        )

    override suspend fun addDestination(dest: DestinationConfig, password: String): RevResult<String> = unsupported()
    override suspend fun testDestination(id: String): RevResult<String> = unsupported()
    override suspend fun deleteDestination(id: String): RevResult<Boolean> = unsupported()
    override suspend fun runCloudDiagnostics(destId: String): RevResult<CloudDiagnosticReport> = unsupported()
    override suspend fun scanCloudOrphans(
        destId: String,
        localBackups: List<BackupRecord>,
        keepPerPackage: Int
    ): RevResult<List<CloudOrphanEntry>> = RevResult.Ok(emptyList())
    override suspend fun deleteCloudOrphans(destId: String, orphans: List<CloudOrphanEntry>): RevResult<Int> = unsupported()

    override suspend fun loadRcloneRemotes(): RevResult<List<RcloneRemoteConfig>> = RevResult.Ok(emptyList())
    override suspend fun addRcloneRemote(
        name: String,
        backend: String,
        params: Map<String, String>,
        autoCreateDestination: Boolean,
        folderPath: String
    ): RevResult<String> = unsupported()
    override suspend fun deleteRcloneRemote(name: String): RevResult<Boolean> = unsupported()
    override suspend fun startRcloneOAuth(backend: String): RevResult<String> = unsupported()
    override suspend fun pollRcloneOAuth(): RevResult<Pair<Boolean, String>> = RevResult.Ok(false to "")
    override suspend fun cancelRcloneOAuth(): RevResult<Boolean> = RevResult.Ok(false)
    override fun fetchCloudBinaries() = Unit
    override suspend fun installRcloneBinary(): RevResult<String> = unsupported()
    override suspend fun installGdriveCompanion(): RevResult<String> = unsupported()
    override suspend fun loadCloudBinaryStatus(): RevResult<CloudBinaryStatus> = RevResult.Ok(CloudBinaryStatus())

    override suspend fun listRcloneBackups(destId: String): RevResult<List<RcloneBackupEntry>> = RevResult.Ok(emptyList())
    override fun pullRcloneBackup(destId: String, rref: String) = Unit
    override suspend fun deleteRcloneBackup(destId: String, rref: String): RevResult<Boolean> = unsupported()
    override suspend fun listGdriveBackups(destId: String): RevResult<List<GdriveBackupEntry>> = RevResult.Ok(emptyList())
    override fun pullGdriveBackup(entry: GdriveBackupEntry) = Unit
    override suspend fun deleteGdriveBackup(entry: GdriveBackupEntry): RevResult<Boolean> = unsupported()

    override suspend fun checkTelegramSession(): RevResult<TelegramSessionState> = RevResult.Ok(TelegramSessionState())
    override suspend fun detectTelegramChat(botToken: String): RevResult<Pair<String, String>> = unsupported()
    override suspend fun connectTelegramBot(botToken: String, chatId: String): RevResult<TelegramSessionState> = unsupported()
    override suspend fun telegramLogout(): RevResult<Boolean> = RevResult.Ok(false)
    override suspend fun listTelegramBackups(): RevResult<List<TelegramBackupEntry>> = RevResult.Ok(emptyList())
    override fun pullTelegramBackup(entry: TelegramBackupEntry) = Unit
    override suspend fun deleteTelegramBackup(messageId: String): RevResult<Boolean> = unsupported()
    override suspend fun saveTelegramProxy(config: TelegramProxyConfig): RevResult<TelegramSessionState> = unsupported()
    override suspend fun testTelegramProxy(config: TelegramProxyConfig): RevResult<String> = unsupported()
}
