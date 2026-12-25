package com.revbackup.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.revbackup.app.R
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.DisplayFontFamily
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.core.model.EnvironmentOverview
import com.revbackup.core.model.ShizukuStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * Page 1: Compact glowing icon collage + ViviMusic tight 2.dp ListItem permission switches.
 * Notifications are ONLY requested when the user taps the toggle/row.
 */
@Composable
internal fun SetupPermissionsPage(
    isPrivileged: Boolean = false,
    onGrantAllWithPrivilege: (() -> Unit) -> Unit = { it() }
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val haptics = rememberRevHaptics()
    var resumeTick by remember { mutableIntStateOf(0) }
    var grantingAll by remember { mutableStateOf(false) }

    var hasNotifications by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else true
        )
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifications = granted
    }

    var batteryTick by remember { mutableIntStateOf(0) }
    val batteryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { batteryTick++ }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    hasNotifications = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hasAllFiles = remember(resumeTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    val ignoringBattery = remember(resumeTick, batteryTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
            }.getOrDefault(true)
        } else true
    }

    val toggleStorage = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    val toggleNotifications = {
        if (hasNotifications) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val toggleBattery = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                batteryLauncher.launch(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            }.onFailure {
                runCatching {
                    batteryLauncher.launch(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    )
                }
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Text(
                text = "Permissions",
                fontSize = 30.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.Light,
                fontFamily = DisplayFontFamily,
                color = cs.onBackground
            )
            Text(
                text = "needed",
                fontSize = 40.sp,
                lineHeight = 44.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = DisplayFontFamily,
                color = cs.primary
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = "Grant access below so backups save straight to storage and keep running smoothly.",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant
            )

            Spacer(Modifier.height(10.dp))

            // Compact icon collage whose tiles light up as each permission is granted
            SetupIconCollage(
                height = 126.dp,
                compact = true,
                icons = listOf(
                    CollageIcon(
                        icon = Icons.Rounded.FolderOpen,
                        tintOverride = if (hasAllFiles) vault.verified else cs.onSurfaceVariant
                    ),
                    CollageIcon(
                        icon = Icons.Rounded.NotificationsActive,
                        tintOverride = if (hasNotifications) vault.verified else cs.onSurfaceVariant
                    ),
                    CollageIcon(
                        icon = Icons.Rounded.BatteryChargingFull,
                        tintOverride = if (ignoringBattery) vault.verified else cs.onSurfaceVariant
                    )
                )
            )

            Spacer(Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                PermissionGroupRow(
                    icon = Icons.Rounded.FolderOpen,
                    title = "Storage access",
                    description = if (hasAllFiles) "Ready to save backups on device storage."
                    else "Store backups safely outside app cache.",
                    checked = hasAllFiles,
                    shape = groupedItemShape(0, 3),
                    onClick = {
                        haptics.click()
                        toggleStorage()
                    }
                )

                PermissionGroupRow(
                    icon = Icons.Rounded.NotificationsActive,
                    title = "Notifications",
                    description = if (hasNotifications) "Live backup progress alerts enabled."
                    else "Progress alerts and completion updates.",
                    checked = hasNotifications,
                    shape = groupedItemShape(1, 3),
                    onClick = {
                        haptics.click()
                        toggleNotifications()
                    }
                )

                PermissionGroupRow(
                    icon = Icons.Rounded.BatteryChargingFull,
                    title = "Unrestricted background",
                    description = if (ignoringBattery) "Large and scheduled backups stay active."
                    else "Optional · Keeps long backups running reliably.",
                    checked = ignoringBattery,
                    shape = groupedItemShape(2, 3),
                    onClick = {
                        haptics.click()
                        toggleBattery()
                    }
                )
            }

            if (isPrivileged) {
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = {
                        if (!grantingAll) {
                            haptics.click()
                            grantingAll = true
                            onGrantAllWithPrivilege {
                                grantingAll = false
                                resumeTick++
                                batteryTick++
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    hasNotifications = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) == PackageManager.PERMISSION_GRANTED
                                }
                            }
                        }
                    },
                    enabled = !grantingAll,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("onboarding_grant_all_privileged")
                ) {
                    if (grantingAll) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = cs.onPrimary
                        )
                        Spacer(Modifier.width(10.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = "Grant all with Root or Shizuku",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
internal fun PermissionGroupRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    shape: RoundedCornerShape,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        shape = shape,
        color = expressiveGroupItemColor()
    ) {
        ListItem(
            modifier = Modifier.clickable(onClick = onClick),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (checked) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            },
            headlineContent = {
                Text(
                    text = title,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface
                )
            },
            supportingContent = {
                Text(
                    text = description,
                    color = cs.onSurfaceVariant
                )
            },
            trailingContent = {
                Switch(
                    checked = checked,
                    onCheckedChange = { onClick() },
                    thumbContent = {
                        Icon(
                            imageVector = if (checked) Icons.Rounded.Check else Icons.Rounded.Close,
                            contentDescription = if (checked) "Allowed" else "Not allowed",
                            modifier = Modifier.size(SwitchDefaults.IconSize)
                        )
                    }
                )
            }
        )
    }
}

/**
 * Page 2: Access mode selection & live backend verification in the same clean expressive group style.
 */
@Composable
internal fun SetupAccessModePage(
    overview: EnvironmentOverview,
    shizukuStatus: ShizukuStatus,
    selectedMode: String?,
    isDetecting: Boolean,
    hasDetectedForMode: String?,
    modeReady: Boolean,
    onSelectAndDetect: (String) -> Unit,
    onRequestShizukuPermission: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val isExpressive = LocalIsM3Expressive.current
    val shizukuReady = shizukuStatus.running && shizukuStatus.permissionGranted

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Text(
                text = "Access",
                fontSize = 30.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.Light,
                fontFamily = DisplayFontFamily,
                color = cs.onBackground
            )
            Text(
                text = "mode",
                fontSize = 40.sp,
                lineHeight = 44.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = DisplayFontFamily,
                color = cs.primary
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = "Pick how RevBackup accesses your apps. We verify your selection right away.",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant
            )

            Spacer(Modifier.height(20.dp))

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ModeGroupRow(
                    title = "Auto mode",
                    subtitle = "Uses Root or Shizuku when available, or Local mode.",
                    tag = "Recommended",
                    icon = Icons.Rounded.AutoAwesome,
                    selected = selectedMode == "auto",
                    shape = groupedItemShape(0, 4),
                    onClick = { onSelectAndDetect("auto") },
                    testTag = "mode_option_auto"
                )

                ModeGroupRow(
                    title = "Root mode",
                    subtitle = "Full app data, permissions, Wi-Fi and system backups.",
                    tag = "Full access",
                    icon = Icons.Rounded.AdminPanelSettings,
                    selected = selectedMode == "root",
                    shape = groupedItemShape(1, 4),
                    onClick = { onSelectAndDetect("root") },
                    testTag = "mode_option_root"
                )

                ModeGroupRow(
                    title = "Shizuku mode",
                    subtitle = "Silent installs and batch APK backups without root.",
                    tag = "Enhanced",
                    icon = Icons.Rounded.Bolt,
                    selected = selectedMode == "shizuku",
                    shape = groupedItemShape(2, 4),
                    onClick = { onSelectAndDetect("shizuku") },
                    testTag = "mode_option_shizuku"
                )

                ModeGroupRow(
                    title = "Local mode",
                    subtitle = "APKs, messages, contacts, wallpapers and folders.",
                    tag = "No root",
                    icon = Icons.Rounded.PhoneAndroid,
                    selected = selectedMode == "local",
                    shape = groupedItemShape(3, 4),
                    onClick = { onSelectAndDetect("local") },
                    testTag = "mode_option_standard"
                )
            }

            Spacer(Modifier.height(16.dp))

            // Live verification status card
            AnimatedVisibility(visible = selectedMode != null) {
                val mode = selectedMode ?: return@AnimatedVisibility
                val containerColor by animateColorAsState(
                    targetValue = when {
                        isDetecting -> expressiveGroupItemColor()
                        modeReady -> vault.verifiedContainer
                        else -> cs.errorContainer.copy(alpha = 0.72f)
                    },
                    label = "mode_status_bg"
                )
                val contentColor = when {
                    isDetecting -> cs.onSurface
                    modeReady -> vault.onVerifiedContainer
                    else -> cs.onErrorContainer
                }
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = containerColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (isDetecting) {
                                if (isExpressive) {
                                    M3ExpressiveLoadingIndicator(size = 22.dp, indicatorColor = cs.primary)
                                } else {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.2.dp,
                                        color = cs.primary
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = if (modeReady) Icons.Rounded.CheckCircle else Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = contentColor,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                val statusTitle = when {
                                    isDetecting -> "Checking ${mode.replaceFirstChar { it.uppercase() }} access..."
                                    mode == "auto" && overview.isRooted ->
                                        "Auto selected Root (${overview.rootBackend.displayName})"
                                    mode == "auto" && shizukuReady ->
                                        "Auto selected Shizuku"
                                    mode == "auto" ->
                                        "Auto selected Local mode"
                                    mode == "root" && overview.isRooted ->
                                        "Root ready (${overview.rootBackend.displayName})"
                                    mode == "root" ->
                                        "Root access not detected"
                                    mode == "shizuku" && modeReady ->
                                        "Shizuku ready"
                                    mode == "shizuku" && shizukuStatus.running ->
                                        "Shizuku permission required"
                                    mode == "shizuku" ->
                                        "Shizuku service not running"
                                    else ->
                                        "Local mode ready"
                                }
                                val statusDesc = when {
                                    isDetecting -> "Verifying permissions and system bridge..."
                                    mode == "auto" && overview.isRooted ->
                                        "Full app data, permissions, and system backups unlocked."
                                    mode == "auto" && shizukuReady ->
                                        "Shizuku bridge active for silent installs & batch jobs."
                                    mode == "auto" ->
                                        "Ready now. Root or Shizuku auto-enables if granted later."
                                    mode == "root" && overview.isRooted ->
                                        "Full app data, permissions, and system backups unlocked."
                                    mode == "root" ->
                                        "Approve RevBackup in your root manager and retry, or use Local mode."
                                    mode == "shizuku" && modeReady ->
                                        "Shizuku bridge verified for silent installs and batch jobs."
                                    mode == "shizuku" && shizukuStatus.running ->
                                        "Grant permission to RevBackup inside Shizuku."
                                    mode == "shizuku" ->
                                        "Start Shizuku first and retry, or use Local mode."
                                    else ->
                                        "Ready for APKs, messages, contacts, wallpapers, and folders."
                                }
                                Text(
                                    text = statusTitle,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = contentColor
                                )
                                Text(
                                    text = statusDesc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentColor.copy(alpha = 0.85f)
                                )
                            }
                        }

                        if (!isDetecting && !modeReady && hasDetectedForMode == mode) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (mode == "shizuku" && shizukuStatus.running && !shizukuStatus.permissionGranted) {
                                    Button(
                                        onClick = onRequestShizukuPermission,
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Text("Grant Shizuku", fontWeight = FontWeight.SemiBold)
                                    }
                                } else {
                                    Button(
                                        onClick = { onSelectAndDetect(mode) },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Retry", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { onSelectAndDetect("local") },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("Use Local", fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
internal fun ModeGroupRow(
    title: String,
    subtitle: String,
    tag: String,
    icon: ImageVector,
    selected: Boolean,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    testTag: String
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    val selectedRadius by animateDpAsState(
        targetValue = if (selected) 24.dp else 0.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "mode_row_radius"
    )
    val rowColor by animateColorAsState(
        targetValue = if (selected) cs.primaryContainer else expressiveGroupItemColor(),
        animationSpec = tween(200),
        label = "mode_row_color"
    )
    val contentTint = if (selected) cs.onPrimaryContainer else cs.onSurface
    val subtleTint = if (selected) cs.onPrimaryContainer.copy(alpha = 0.8f) else cs.onSurfaceVariant

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = if (selected) RoundedCornerShape(selectedRadius) else shape,
        color = rowColor,
        modifier = Modifier
            .fillMaxWidth()
            .pressBounce(interaction, 0.985f)
            .animateContentSize()
            .testTag(testTag)
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            },
            headlineContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        fontWeight = FontWeight.SemiBold,
                        color = contentTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = tag,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) cs.primary else cs.onSurfaceVariant
                    )
                }
            },
            supportingContent = {
                Text(
                    text = subtitle,
                    color = subtleTint
                )
            },
            trailingContent = {
                RadioButton(
                    selected = selected,
                    onClick = onClick
                )
            }
        )
    }
}
