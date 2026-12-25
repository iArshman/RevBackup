package com.revbackup.app

import androidx.compose.foundation.shape.RoundedCornerShape

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import com.revbackup.app.ui.theme.RevMotion
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.revbackup.app.ui.components.ActiveOperationsBanner
import com.revbackup.app.ui.components.FloatingNavTab
import com.revbackup.app.ui.components.FullWidthBottomNavBar
import com.revbackup.app.ui.components.M3ButtonSize
import com.revbackup.app.ui.components.M3ButtonStyle
import com.revbackup.app.ui.components.M3ExpressiveButton
import com.revbackup.app.ui.components.M3ExpressiveShapeBadge
import com.revbackup.app.ui.components.M3ExpressiveSnackbarHost
import com.revbackup.app.ui.components.M3ShapeKind
import com.revbackup.app.ui.screens.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.ThemePreference
import com.revbackup.app.ui.theme.RevBackupTheme
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.viewmodel.*

internal enum class ActiveSubScreen {
    APPS,
    APPS_QUICK_ACTIONS,
    GLOBAL_SEARCH,
    SPECIAL,
    PATHS,
    ADB,
    SYS_MOUNT,
    MIGRATE,
    ACTIVITY_LOG,
    CLOUD_ADD,
    CLOUD_SETUP,
    CLOUD_BROWSER,
    TELEGRAM,
    STORAGE_LOCATION,
    ADVANCED_SETTINGS,
    UPDATES_ABOUT,
    SETTINGS_APPS,
    SETTINGS_MESSAGES,
    SETTINGS_CALL_LOGS,
    SETTINGS_FOLDERS,
    SETTINGS_ENCRYPTION,
    SETTINGS_MANAGE_SPACE,
    SETTINGS_HEALTH,
    SWIPE_ACTIONS,
    OFFLINE_MESSAGES,
    WALLPAPER_VIEWER,
    ENCRYPTION_KEYRING,
    MULTIPLE_BACKUPS,
    SPECIAL_DATA_CATALOG,
    BACKUP_SIZE_LIMITS,
    APP_LABEL_CONFIGS,
    LABS_TOOLS,
    MANAGE_APP_LABELS,
    BLACKLIST_SETTINGS
}

internal enum class ShellLayer {
    MAIN_TABS,
    SUB_SCREEN,
    APP_DETAIL,
    OP_PROGRESS
}

@dagger.hilt.android.AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var pendingLaunchIntent by mutableStateOf<Intent?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingLaunchIntent = intent
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val crashFile = java.io.File(filesDir, RevBackupApplication.CRASH_FILE_NAME)
        super.onCreate(savedInstanceState)
        pendingLaunchIntent = intent
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            )
        }
        setContent {
            var crashText by remember {
                mutableStateOf(
                    runCatching { crashFile.takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() } }.getOrNull()
                )
            }
            if (crashText != null) {
                val trace = crashText.orEmpty()
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                val recoveryScope = rememberCoroutineScope()
                var copied by remember { mutableStateOf(false) }
                RevBackupTheme(
                    themePreference = ThemePreference.DARK,
                    dynamicColor = false
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize().testTag("crash_recovery_screen"),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                M3ExpressiveShapeBadge(
                                    icon = androidx.compose.material.icons.Icons.Rounded.Settings,
                                    shapeKind = M3ShapeKind.SOFT_BURST,
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    iconTint = MaterialTheme.colorScheme.onErrorContainer,
                                    size = 52.dp,
                                    iconSize = 24.dp
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "RevBackup recovered from a crash",
                                        style = MaterialTheme.emphasizedTypography.headlineSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    Text(
                                        text = "Copy this error log to report the issue, or continue launching RevBackup.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Surface(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                androidx.compose.foundation.lazy.LazyColumn(
                                    modifier = Modifier.fillMaxSize().padding(14.dp)
                                ) {
                                    item {
                                        Text(
                                            text = trace.take(8000),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                M3ExpressiveButton(
                                    text = if (copied) "Copied" else "Copy error",
                                    onClick = {
                                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(trace))
                                        copied = true
                                    },
                                    style = M3ButtonStyle.OUTLINED,
                                    size = M3ButtonSize.DEFAULT,
                                    modifier = Modifier.weight(1f).testTag("crash_copy_button")
                                )
                                M3ExpressiveButton(
                                    text = "Continue",
                                    onClick = {
                                        runCatching { crashFile.delete() }
                                        crashText = null
                                    },
                                    style = M3ButtonStyle.FILLED,
                                    size = M3ButtonSize.DEFAULT,
                                    modifier = Modifier.weight(1f).testTag("crash_continue_button")
                                )
                            }
                            TextButton(
                                onClick = {
                                    recoveryScope.launch {
                                        runCatching {
                                            com.revbackup.app.data.preferences.AppPreferencesRepository(applicationContext)
                                                .resetAllPreferences()
                                        }
                                        runCatching { crashFile.delete() }
                                        crashText = null
                                    }
                                },
                                modifier = Modifier.align(Alignment.CenterHorizontally).testTag("crash_reset_prefs_button")
                            ) {
                                Text("Reset UI preferences & launch")
                            }
                        }
                    }
                }
                return@setContent
            }
            val vm: RevBackupViewModel = viewModel()
            val uiPrefs by vm.uiPreferences.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDark = when (uiPrefs.theme) {
                ThemePreference.DARK -> true
                ThemePreference.LIGHT -> false
                ThemePreference.SYSTEM -> systemDark
            }

            DisposableEffect(useDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (useDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (useDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            RevBackupTheme(
                themePreference = uiPrefs.theme,
                themeStyle = uiPrefs.themeStyle,
                dynamicColor = uiPrefs.dynamicColor,
                amoledBlack = uiPrefs.amoledBlack,
                reduceMotion = uiPrefs.reduceMotion,
                hapticsEnabled = uiPrefs.hapticsEnabled
            ) {
                RevBackupAppShell(
                    vm = vm,
                    launchIntent = pendingLaunchIntent,
                    onConsumeLaunchIntent = { pendingLaunchIntent = null }
                )
            }
        }
    }
}

