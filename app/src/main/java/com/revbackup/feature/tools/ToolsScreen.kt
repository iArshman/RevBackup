package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.*
import com.revbackup.app.ui.viewmodel.SystemToolsUiState

enum class SystemToolPage {
    SPECIAL,
    PATHS,
    ADB,
    SYS_MOUNT
}

enum class SpecialFocusPreset(
    val title: String,
    val subtitle: String,
    val scopedIds: Set<String>,
    val preselectedIds: Set<String>
) {
    ALL(
        title = "Phone Data",
        subtitle = "Messages, contacts, call logs & more",
        scopedIds = emptySet(),
        preselectedIds = setOf("contacts", "call_logs", "messages")
    ),
    MESSAGES(
        title = "Messages",
        subtitle = "SMS, MMS & RCS chats",
        scopedIds = setOf("messages", "rcs"),
        preselectedIds = setOf("messages", "rcs")
    ),
    CONTACTS(
        title = "Contacts & Call Logs",
        subtitle = "Phonebook, call history & calendar",
        scopedIds = setOf("contacts", "call_logs", "calendar"),
        preselectedIds = setOf("contacts", "call_logs", "calendar")
    ),
    CALENDAR(
        title = "Calendar",
        subtitle = "On-device calendars & events",
        scopedIds = setOf("calendar"),
        preselectedIds = setOf("calendar")
    ),
    WALLPAPERS(
        title = "Wallpapers",
        subtitle = "Home & lock screen look",
        scopedIds = setOf("wallpaper"),
        preselectedIds = setOf("wallpaper")
    ),
    WIFI(
        title = "Wi-Fi & Wallpapers",
        subtitle = "Saved networks & personalization",
        scopedIds = setOf("wifi", "wallpaper"),
        preselectedIds = setOf("wifi", "wallpaper")
    ),
    DEVICE_BT(
        title = "Device Settings",
        subtitle = "Bluetooth, DNS & system preferences",
        scopedIds = setOf("bluetooth", "dns", "system_settings"),
        preselectedIds = setOf("bluetooth", "dns")
    )
}

internal fun friendlySpecialCategoryLabel(id: String): String = when (id) {
    "messages" -> "Messages (SMS)"
    "rcs" -> "RCS Chats"
    "call_logs" -> "Call History"
    "contacts" -> "Contacts"
    "calendar" -> "Calendar Events"
    "wallpaper" -> "Wallpapers"
    "wifi" -> "Saved Wi-Fi"
    "bluetooth" -> "Bluetooth"
    "dns" -> "Private DNS"
    "system_settings" -> "System Settings"
    else -> id.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

@Composable
fun SystemToolHostScreen(
    page: SystemToolPage,
    specialFocus: SpecialFocusPreset = SpecialFocusPreset.ALL,
    initialTab: Int = 0,
    installedApps: List<AppEntry> = emptyList(),
    state: SystemToolsUiState,
    bookmarks: List<FolderBookmark> = emptyList(),
    isRooted: Boolean,
    isPrivileged: Boolean = isRooted,
    hasCloudConnected: Boolean = false,
    onOpenCloudSetup: () -> Unit = {},
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onStartSpecialBackup: (List<String>, String, String, Boolean, Uri?) -> Unit,
    onStartSpecialRestore: (String, List<String>, String) -> Unit,
    onDeleteSpecialBackup: (String) -> Unit = {},
    onShareSpecialBackup: (String) -> Unit = {},
    onBrowseDirectory: (String) -> Unit,
    onCreateDirectory: (String) -> Unit,
    onStartPathBackup: (String, String, String, String) -> Unit,
    onStartPathRestore: (String, String, String) -> Unit,
    onDeletePathBackup: (String) -> Unit = {},
    onSharePathBackup: (String) -> Unit = {},
    onAddLocalBookmark: (String) -> Unit = {},
    onRemoveBookmark: (String) -> Unit = {},
    onBackupBookmark: (FolderBookmark, String, String) -> Unit = { _, _, _ -> },
    onLoadMessagePreviews: () -> Unit = {},
    onLoadCallLogPreviews: () -> Unit = {},
    onLoadWifiNetworks: () -> Unit = {},
    isDefaultSmsApp: () -> Boolean = { false },
    onBrowseAdb: (String) -> Unit,
    onToggleAdbSelection: (String) -> Unit,
    onMeasureAdbPath: (String) -> Unit,
    onLoadAdbIndex: (String) -> Unit,
    onStartAdbBackup: (String, Boolean, String) -> Unit,
    onStartAdbRestore: (String, List<String>, String) -> Unit,
    onMountInstalledApp: (String, Boolean) -> Unit,
    onMountSideloadedApk: (String, String, Boolean, String) -> Unit,
    onUnmountApp: (String) -> Unit,
    onSysMountMaintenance: (String) -> Unit,
    loadWallpaperPreview: suspend () -> Bitmap? = { null },
    wifiBatchNoticeDismissed: Boolean = false,
    onDismissWifiBatchNotice: () -> Unit = {},
    onGrantRcsAppOp: () -> Unit = {},
    onOpenOfflineMessages: () -> Unit = {},
    onOpenWallpaperViewer: (Bitmap?) -> Unit = {},
    loadBackupMessagePreviews: suspend (String, String) -> Result<List<MessagePreviewItem>> = { _, _ -> Result.success(emptyList()) },
    onStartSpecialBackupFiltered: (List<String>, String, String, Boolean, Uri?, String, Set<String>, Set<String>) -> Unit = { c, comp, p, j, u, _, _, _ ->
        onStartSpecialBackup(c, comp, p, j, u)
    },
    onStartSpecialRestoreFiltered: (String, List<String>, String, Set<String>, Set<String>) -> Unit = { r, c, p, _, _ ->
        onStartSpecialRestore(r, c, p)
    },
    pathsContent: @Composable () -> Unit = {}
) {
    when (page) {
        SystemToolPage.SPECIAL -> SpecialDataScreen(
            focusPreset = specialFocus,
            initialTab = initialTab,
            categories = state.specialCategories,
            backups = state.specialBackups,
            messagePreviews = state.messagePreviews,
            callLogPreviews = state.callLogPreviews,
            wifiNetworks = state.wifiNetworks,
            isLoadingPreviews = state.isLoadingPreviews,
            isRooted = isRooted,
            isPrivileged = isPrivileged,
            hasCloudConnected = hasCloudConnected,
            onOpenCloudSetup = onOpenCloudSetup,
            onBack = onBack,
            onRefresh = onRefresh,
            loadWallpaperPreview = loadWallpaperPreview,
            onLoadMessagePreviews = onLoadMessagePreviews,
            onLoadCallLogPreviews = onLoadCallLogPreviews,
            onLoadWifiNetworks = onLoadWifiNetworks,
            isDefaultSmsApp = isDefaultSmsApp,
            // Category flows call (cats, passphrase, destId, portableJson, pick); the VM expects
            // (cats, compression, password, portableJson, pick). Adapt so the destination id is
            // never mistaken for a password.
            onStartBackup = { cats, pass, destId, portable, pick ->
                onStartSpecialBackupFiltered(cats, "zstd:1", pass, portable, pick, destId, emptySet(), emptySet())
            },
            onStartBackupFiltered = { cats, pass, destId, portable, pick, addrs, calls ->
                onStartSpecialBackupFiltered(cats, "zstd:1", pass, portable, pick, destId, addrs, calls)
            },
            onStartRestore = onStartSpecialRestore,
            onStartRestoreFiltered = onStartSpecialRestoreFiltered,
            loadBackupMessagePreviews = loadBackupMessagePreviews,
            onDeleteBackup = onDeleteSpecialBackup,
            onShareBackup = onShareSpecialBackup,
            wifiBatchNoticeDismissed = wifiBatchNoticeDismissed,
            onDismissWifiBatchNotice = onDismissWifiBatchNotice,
            onGrantRcsAppOp = onGrantRcsAppOp,
            onOpenOfflineMessages = onOpenOfflineMessages,
            onOpenWallpaperViewer = onOpenWallpaperViewer
        )
        SystemToolPage.PATHS -> pathsContent()
        SystemToolPage.ADB -> AdbTreeScreen(
            isRooted = isRooted,
            currentPath = state.adbCurrentPath,
            nodes = state.adbNodes,
            selectedPaths = state.adbSelectedPaths,
            sizeCache = state.adbSizeCache,
            backups = state.adbBackups,
            restoreIndex = state.adbRestoreIndex,
            onBack = onBack,
            onBrowse = onBrowseAdb,
            onToggleSelect = onToggleAdbSelection,
            onMeasure = onMeasureAdbPath,
            onLoadIndex = onLoadAdbIndex,
            onStartBackup = onStartAdbBackup,
            onStartRestore = onStartAdbRestore
        )
        SystemToolPage.SYS_MOUNT -> SysMountScreen(
            isRooted = isRooted,
            installedApps = installedApps,
            status = state.sysMountStatus,
            mounts = state.sysMounts,
            onBack = onBack,
            onRefresh = onRefresh,
            onMountInstalled = onMountInstalledApp,
            onMountApk = onMountSideloadedApk,
            onUnmount = onUnmountApp,
            onMaintenance = onSysMountMaintenance
        )
    }
}

