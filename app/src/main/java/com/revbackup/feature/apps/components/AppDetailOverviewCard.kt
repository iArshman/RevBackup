package com.revbackup.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.theme.tabular
import androidx.compose.ui.unit.sp
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.rememberPressMorphShape

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppDetailOverviewCard(
    app: AppEntry,
    backups: List<BackupRecord>,
    latestBackup: BackupRecord?,
    installSource: InstallSourceInfo?,
    sizeBreakdown: AppSizeBreakdown?,
    appTags: List<String>,
    passStatus: PassphraseStatus,
    icon: Bitmap?,
    isRooted: Boolean,
    isPrivileged: Boolean,
    mode: BackupMode,
    codec: CompressionCodec,
    selectedItems: Set<BackupItemType>,
    encryptData: Boolean,
    encryptApk: Boolean,
    passphrase: String,
    destId: String,
    verify: Boolean,
    includeSsaid: Boolean,
    includeNetpolicy: Boolean,
    noteText: String,
    cardCorner: androidx.compose.ui.unit.Dp,
    cardSurface: Color,
    onStartBackup: (BackupRequest) -> Unit,
    onToggleExclude: () -> Unit,
    onApplyInstallSource: (String) -> Unit,
    onMountApp: (Boolean) -> Unit,
    onPrune: (Int) -> Unit,
    onOpenEditTagsDialog: () -> Unit,
    onOpenAppRulesDialog: () -> Unit,
    onOpenAdvancedSheet: () -> Unit
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val isExpressive = LocalIsM3Expressive.current
    var menuExpanded by remember { mutableStateOf(false) }
    val apkBytes = sizeBreakdown?.apkBytes ?: app.apkSizeBytes
    val dataBytes = sizeBreakdown?.extraMediaAndDataBytes ?: 0L
    val totalBytes = apkBytes + dataBytes

    Surface(
        shape = RoundedCornerShape(cardCorner),
        color = cardSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    AppIconBadge(bitmap = icon, label = app.label, size = 64.dp)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val statusLabel = when {
                            app.excluded -> "Disabled"
                            !app.isInstalled -> "Not installed"
                            else -> null
                        }
                        Text(
                            text = buildAnnotatedString {
                                if (statusLabel != null) {
                                    withStyle(SpanStyle(color = cs.tertiary, fontWeight = FontWeight.Medium)) {
                                        append(statusLabel)
                                    }
                                    append(" • ")
                                }
                                append(app.packageName)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = app.label,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (app.versionName.isNotBlank()) "${app.versionName} (${app.versionCode})" else "Build ${app.versionCode}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "App options",
                            tint = cs.onSurfaceVariant
                        )
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("App info") },
                            leadingIcon = { Icon(Icons.Rounded.Info, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${app.packageName}")
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Edit app tags") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Label, contentDescription = null) },
                            onClick = { menuExpanded = false; onOpenEditTagsDialog() }
                        )
                        DropdownMenuItem(
                            text = { Text("File filters & size limit") },
                            leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                            onClick = { menuExpanded = false; onOpenAppRulesDialog() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (app.excluded) "Include in automatic backups" else "Skip in automatic backups") },
                            leadingIcon = { Icon(Icons.Rounded.Block, contentDescription = null) },
                            onClick = { menuExpanded = false; onToggleExclude() }
                        )
                        if (app.isInstalled) {
                            DropdownMenuItem(
                                text = { Text("Check backup size (dry run)") },
                                leadingIcon = { Icon(Icons.Rounded.Calculate, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onStartBackup(
                                        BackupRequest(
                                            packageName = app.packageName,
                                            userId = app.userId,
                                            mode = mode,
                                            compression = codec,
                                            items = selectedItems.ifEmpty { setOf(BackupItemType.APK) },
                                            encryptData = encryptData,
                                            encryptApk = encryptApk,
                                            passphrase = passphrase,
                                            destId = destId,
                                            verify = verify,
                                            dryRun = true,
                                            includeSsaid = includeSsaid,
                                            includeNetpolicy = isRooted && includeNetpolicy,
                                            note = noteText
                                        )
                                    )
                                }
                            )
                        }
                        if (isRooted && app.isInstalled) {
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Fix Play Store link") },
                                onClick = { menuExpanded = false; onApplyInstallSource("store") }
                            )
                            DropdownMenuItem(
                                text = { Text("Clear installer link") },
                                onClick = { menuExpanded = false; onApplyInstallSource("clear") }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Make /system/app") },
                                onClick = { menuExpanded = false; onMountApp(false) }
                            )
                            DropdownMenuItem(
                                text = { Text("Make /system/priv-app") },
                                onClick = { menuExpanded = false; onMountApp(true) }
                            )
                        }
                        if (backups.size > 3) {
                            DropdownMenuItem(
                                text = { Text("Keep latest 3 backups only") },
                                onClick = { menuExpanded = false; onPrune(3) }
                            )
                        }
                    }
                }
            }

            if (passStatus.appSet || appTags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (passStatus.appSet) {
                        StatusPill(
                            text = "Password Lock",
                            color = vault.onVerifiedContainer,
                            containerColor = vault.verifiedContainer,
                            icon = Icons.Rounded.Key
                        )
                    }
                    appTags.forEach { tag ->
                        Surface(
                            onClick = { onOpenEditTagsDialog() },
                            shape = CircleShape,
                            color = cs.primaryContainer
                        ) {
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            // Compact Action Pills (Open / Uninstall / App info)
            if (app.isInstalled) {
                val launchIntent = remember(app.packageName) {
                    context.packageManager.getLaunchIntentForPackage(app.packageName)
                }
                val openPillBg = cs.primary.copy(alpha = 0.14f).compositeOver(cs.surfaceContainer)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = {
                            if (launchIntent != null) {
                                runCatching {
                                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(launchIntent)
                                }
                            } else {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${app.packageName}")
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        },
                        shape = CircleShape,
                        color = openPillBg,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .height(38.dp)
                            .testTag(if (launchIntent != null) "app_detail_launch_button" else "app_detail_info_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (launchIntent != null) Icons.AutoMirrored.Rounded.OpenInNew else Icons.Rounded.Info,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (launchIntent != null) "Launch" else "App info",
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                                color = cs.primary
                            )
                        }
                    }

                    if (!app.isSystem) {
                        Surface(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_DELETE,
                                            Uri.parse("package:${app.packageName}")
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            },
                            shape = CircleShape,
                            color = openPillBg,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .height(38.dp)
                                .testTag("app_detail_uninstall_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Uninstall",
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                                    color = cs.primary
                                )
                            }
                        }
                    }

                }

                if (sizeBreakdown == null) {
                    ShimmerBlock(modifier = Modifier.fillMaxWidth(0.7f).height(18.dp))
                } else {
                    val updatedMs = remember(app.packageName) {
                        runCatching { context.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime }.getOrDefault(0L)
                    }
                    val updatedLabel = if (updatedMs > 0L) {
                        java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault()).format(java.util.Date(updatedMs))
                    } else ""
                    val cacheBytes = sizeBreakdown?.cacheBytes ?: 0L
                    Text(
                        text = buildString {
                            if (updatedLabel.isNotEmpty()) append("Last updated: $updatedLabel ")
                            append("(${formatBytesTwoDecimals(totalBytes)}")
                            if (cacheBytes > 0L) append(" + Cache ${formatBytesTwoDecimals(cacheBytes)}")
                            append(")")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant
                    )
                }

                // Part tiles: APKs / Data / Ext. data / Expansion / Media, only what exists.
                val sb = sizeBreakdown
                if (sb == null) {
                    // APKs & Data 2-Column Breakdown
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            onClick = { onOpenAdvancedSheet() },
                            shape = CircleShape,
                            color = openPillBg,
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Android,
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "APKs",
                                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 16.sp),
                                        color = cs.primary,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (sizeBreakdown == null && app.apkSizeBytes <= 0L) {
                                        ShimmerBlock(modifier = Modifier.width(56.dp).height(12.dp))
                                    } else {
                                        Text(
                                            text = RevFormatters.formatBytes(apkBytes),
                                            style = MaterialTheme.typography.bodySmall.tabular().copy(fontSize = 11.5.sp, lineHeight = 14.sp),
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        Surface(
                            onClick = { onOpenAdvancedSheet() },
                            shape = CircleShape,
                            color = openPillBg,
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderSpecial,
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Data",
                                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 16.sp),
                                        color = cs.primary,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (sizeBreakdown == null) {
                                        ShimmerBlock(modifier = Modifier.width(56.dp).height(12.dp))
                                    } else {
                                        Text(
                                            text = if (dataBytes > 0L) RevFormatters.formatBytes(dataBytes)
                                            else if (isRooted) "Included" else "Root / Ext.",
                                            style = MaterialTheme.typography.bodySmall.tabular().copy(fontSize = 11.5.sp, lineHeight = 14.sp),
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }


                } else {
                    val tiles = buildList {
                        add(Triple("APKs", sb.apkBytes, Icons.Rounded.Android))
                        if (isRooted && sb.dataBytes > 0L) add(Triple("Data", sb.dataBytes, Icons.Outlined.FolderSpecial))
                        if (sb.externalBytes > 0L) add(Triple("Ext. data", sb.externalBytes, Icons.Outlined.SdStorage))
                        if (sb.obbBytes > 0L) add(Triple("Expansion", sb.obbBytes, Icons.Outlined.Folder))
                        if (sb.mediaBytes > 0L) add(Triple("Media", sb.mediaBytes, Icons.Outlined.Movie))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        tiles.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                pair.forEach { (tileLabel, tileBytes, tileIcon) ->
                                    Surface(
                                        onClick = { onOpenAdvancedSheet() },
                                        shape = CircleShape,
                                        color = openPillBg,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = tileIcon,
                                                contentDescription = null,
                                                tint = cs.primary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = tileLabel,
                                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 16.sp),
                                                    color = cs.primary,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = formatBytesTwoDecimals(tileBytes),
                                                    style = MaterialTheme.typography.bodySmall.tabular().copy(fontSize = 11.5.sp, lineHeight = 14.sp),
                                                    color = cs.onSurface,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                // Primary (+ Backup) CTA Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isExpressive) {
                        M3ExpressiveButton(
                            text = "Backup",
                            onClick = { onOpenAdvancedSheet() },
                            icon = Icons.Rounded.Add,
                            style = M3ButtonStyle.FILLED,
                            size = M3ButtonSize.DEFAULT,
                            modifier = Modifier.testTag("app_start_backup_button")
                        )
                    } else {
                        Button(
                            onClick = { onOpenAdvancedSheet() },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .height(42.dp)
                                .testTag("app_start_backup_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Backup",
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            )
                        }
                    }
                }
            } else {
                FriendlyInfoBanner(
                    icon = Icons.Rounded.Restore,
                    title = "Removed from device",
                    subtitle = "Pick any saved backup below to reinstall ${app.label}."
                )
            }
        }
    }
}
