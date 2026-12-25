package com.revbackup.app.ui.viewmodel

import com.revbackup.core.index.ScheduleNoticeEntity
import com.revbackup.core.model.*
import java.io.File

enum class CloudConnectStage {
    IDLE,
    PREPARING,
    AUTHENTICATING,
    SAVING,
    VERIFYING,
    CONNECTED,
    FAILED
}

data class CloudConnectionProgress(
    val providerTitle: String = "",
    val stage: CloudConnectStage = CloudConnectStage.IDLE,
    val detail: String = "",
    val isError: Boolean = false
)

data class CloudUiState(
    val destinations: List<DestinationConfig> = emptyList(),
    val rcloneRemotes: List<RcloneRemoteConfig> = emptyList(),
    val rcloneBackups: List<RcloneBackupEntry> = emptyList(),
    val gdriveBackups: List<GdriveBackupEntry> = emptyList(),
    val activeRcloneDestId: String = "",
    val activeGdriveDestId: String = "",
    val binaryStatus: CloudBinaryStatus = CloudBinaryStatus(),
    val oauthPendingUrl: String = "",
    val oauthTokenResult: String = "",
    val telegram: TelegramSessionState = TelegramSessionState(),
    val telegramBackups: List<TelegramBackupEntry> = emptyList(),
    val diagnosticReport: CloudDiagnosticReport? = null,
    val cloudOrphans: List<CloudOrphanEntry> = emptyList(),
    val orphanScanDestId: String = "",
    val isRunningCloudMaintenance: Boolean = false,
    val downloadingCloudRrefs: Set<String> = emptySet(),
    val downloadedCloudRrefs: Set<String> = emptySet(),
    val restoringCloudRrefs: Set<String> = emptySet(),
    val destinationTestStatus: Map<String, Pair<Boolean, String>> = emptyMap(),
    val cloudBusy: Boolean = false,
    val isInstallingRclone: Boolean = false,
    val cloudStatusMessage: String? = null,
    val cloudStatusIsError: Boolean = false,
    val connectionFlow: CloudConnectionProgress = CloudConnectionProgress(),
    val testingDestId: String? = null,
    val browsingDestId: String? = null,
    val telegramBusy: Boolean = false,
    val telegramStatusMessage: String? = null,
    val telegramStatusIsError: Boolean = false,
    val isTestingTelegramProxy: Boolean = false,
    val telegramProxyTestResult: Pair<Boolean, String>? = null
)

data class AutomateUiState(
    val schedules: List<ScheduleJob> = emptyList(),
    val auditLogs: List<AuditLogEntry> = emptyList(),
    val config: AppEngineConfig = AppEngineConfig(),
    val globalPassSet: Boolean = false,
    val verifierHealth: VerifierHealth? = null,
    val moduleUpdateInfo: ModuleUpdateInfo? = null,
    val configExports: List<ConfigExportEntry> = emptyList(),
    val provenanceJson: String = "",
    val exportedReportFile: File? = null,
    val scheduleNotices: List<ScheduleNoticeEntity> = emptyList(),
    val oldPasswords: List<String> = emptyList(),
    val fgsQuota: FgsQuotaStatus = FgsQuotaStatus(usedMsInLast24h = 0L),
    val savedApks: List<SavedApkEntry> = emptyList(),
    val packageVisibilityReport: RawPackageVisibilityReport? = null,
    val localBackupScanReport: String? = null,
    val offlineMessageThreads: List<OfflineConversationSummary> = emptyList(),
    val offlineMessagesByThread: Map<String, List<OfflineChatMessage>> = emptyMap(),
    val offlineMessagesLoading: Boolean = false,
    val offlineMessagesError: String? = null
)
