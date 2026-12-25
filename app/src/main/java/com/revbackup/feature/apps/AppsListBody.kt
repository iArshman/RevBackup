package com.revbackup.app.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.app.data.preferences.AppSwipeAction
import com.revbackup.app.data.preferences.CustomAppLabel
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.RevMotion
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.tabular
import com.revbackup.app.ui.viewmodel.AppFilter
import com.revbackup.app.ui.viewmodel.AppsUiState
import com.revbackup.core.model.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AppsListBody(
    uiState: Int,
    isExpressive: Boolean,
    state: AppsUiState,
    filtered: List<AppEntry>,
    inSelectionMode: Boolean,
    isDestructiveMode: Boolean,
    activeLeftSwipes: List<AppSwipeAction>,
    activeRightSwipes: List<AppSwipeAction>,
    encryptedPackages: Set<String>,
    engineConfig: AppEngineConfig,
    appTags: Map<String, List<String>>,
    customLabels: List<CustomAppLabel>,
    showAlphabetFastScroller: Boolean,
    listState: androidx.compose.foundation.lazy.LazyListState,
    getCachedAppIcon: (String) -> Bitmap?,
    loadAppIconAsync: suspend (String) -> Bitmap?,
    onSearchChange: (String) -> Unit,
    onFilterChange: (AppFilter) -> Unit,
    onToggleSelect: (String) -> Unit,
    onInspectApp: (AppEntry?) -> Unit,
    onQuickSelectPackage: (String) -> Unit,
    onSetActionMenuApp: (AppEntry?) -> Unit,
    onExecuteSwipeAction: (AppEntry, AppSwipeAction) -> Unit,
    onSetPendingSwipeChoice: (Pair<AppEntry, List<AppSwipeAction>>?) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val metaColor = cs.onSurfaceVariant
    if (uiState == 0) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(if (isExpressive) 4.dp else 10.dp)
        ) {
            if (isExpressive) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        M3ExpressiveLoadingIndicator(size = 44.dp, contained = true)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Scanning installed apps…",
                            style = MaterialTheme.emphasizedTypography.titleSmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }
            items(7) {
                AppRowSkeleton()
            }
        }
    } else if (uiState == 1) {
        val emptyTitle = when (state.filter) {
            AppFilter.BACKED_UP -> "No saved backups yet"
            AppFilter.NOT_BACKED_UP -> "Every user app is backed up"
            AppFilter.UPDATED -> "All apps are up to date"
            AppFilter.NOT_INSTALLED -> "No uninstalled app backups"
            AppFilter.EXCLUDED -> "No skipped apps"
            AppFilter.SPLIT -> "No split APK apps found"
            else -> "No matching apps"
        }
        val emptySubtitle = when (state.filter) {
            AppFilter.BACKED_UP -> "Use Batch actions or open any app to create your first backup."
            AppFilter.NOT_BACKED_UP -> "Nice! All your user apps already have a saved backup."
            AppFilter.UPDATED -> "None of your backed-up apps have newer versions waiting."
            AppFilter.NOT_INSTALLED -> "Apps you backed up and later uninstalled will appear here for 1-tap restore."
            AppFilter.EXCLUDED -> "Apps you choose to skip from auto-backups appear here."
            else -> "Try clearing the search query or switching filter."
        }
        val emptyCta = when (state.filter) {
            AppFilter.BACKED_UP, AppFilter.UPDATED, AppFilter.NOT_INSTALLED, AppFilter.EXCLUDED -> "Show User Apps"
            AppFilter.NOT_BACKED_UP -> "View Saved Backups"
            else -> "Show All Apps"
        }
        EmptyVaultState(
            icon = if (state.filter == AppFilter.NOT_BACKED_UP || state.filter == AppFilter.UPDATED) Icons.Rounded.Verified else Icons.Rounded.Apps,
            title = emptyTitle,
            subtitle = emptySubtitle,
            actionLabel = emptyCta,
            onAction = {
                onSearchChange("")
                onFilterChange(
                    when (state.filter) {
                        AppFilter.BACKED_UP, AppFilter.UPDATED, AppFilter.NOT_INSTALLED, AppFilter.EXCLUDED -> AppFilter.USER
                        AppFilter.NOT_BACKED_UP -> AppFilter.BACKED_UP
                        else -> AppFilter.ALL
                    }
                )
            }
        )
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("apps_lazy_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = if (showAlphabetFastScroller && filtered.size >= 18) 30.dp else 16.dp,
                    top = 8.dp,
                    bottom = 112.dp
                ),
                verticalArrangement = Arrangement.spacedBy(if (isExpressive) 2.dp else 6.dp)
            ) {
                itemsIndexed(
                    items = filtered,
                    key = { _, it -> "${it.userId}:${it.packageName}" },
                    contentType = { _, _ -> "app_row" }
                ) { index, app ->
                    val swipeState = rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            when (value) {
                                SwipeToDismissBoxValue.StartToEnd -> {
                                    if (activeRightSwipes.size == 1) {
                                        onExecuteSwipeAction(app, activeRightSwipes.first())
                                    } else if (activeRightSwipes.size > 1) {
                                        onSetPendingSwipeChoice(app to activeRightSwipes)
                                    }
                                    false
                                }
                                SwipeToDismissBoxValue.EndToStart -> {
                                    if (activeLeftSwipes.size == 1) {
                                        onExecuteSwipeAction(app, activeLeftSwipes.first())
                                    } else if (activeLeftSwipes.size > 1) {
                                        onSetPendingSwipeChoice(app to activeLeftSwipes)
                                    }
                                    false
                                }
                                SwipeToDismissBoxValue.Settled -> false
                            }
                        }
                    )
                    val isSelected = state.selectedPackages.contains(app.packageName)
                    val isEncrypted = encryptedPackages.contains(app.packageName)
                    val iconBmp by produceState(
                        initialValue = getCachedAppIcon(app.packageName),
                        key1 = app.packageName
                    ) {
                        if (value == null) value = loadAppIconAsync(app.packageName)
                    }

                    val segShape = if (isExpressive) {
                        connectedGroupShape(groupPositionFor(index, filtered.size))
                    } else {
                        RoundedCornerShape(18.dp)
                    }
                    val selectedContainer = if (isDestructiveMode) {
                        cs.errorContainer.copy(alpha = if (isExpressive) 0.72f else 0.45f)
                    } else {
                        cs.secondaryContainer
                    }
                    val rowBg by animateColorAsState(
                        targetValue = if (isSelected) selectedContainer else if (isExpressive) cs.surfaceContainerLow else cs.surfaceContainer,
                        animationSpec = RevMotion.fastEffects(),
                        label = "app_row_bg"
                    )
                    val metaColor = cs.onSurfaceVariant

                    SwipeToDismissBox(
                        state = swipeState,
                        enableDismissFromStartToEnd = !inSelectionMode && activeRightSwipes.isNotEmpty(),
                        enableDismissFromEndToStart = !inSelectionMode && activeLeftSwipes.isNotEmpty(),
                        backgroundContent = {
                            val isStart = swipeState.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                            val acts = if (isStart) activeRightSwipes else activeLeftSwipes
                            val fg = if (isStart) cs.onPrimaryContainer else cs.onSecondaryContainer
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(segShape)
                                    .background(if (isStart) cs.primaryContainer else cs.secondaryContainer)
                                    .padding(horizontal = 18.dp),
                                contentAlignment = if (isStart) Alignment.CenterStart else Alignment.CenterEnd
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    acts.forEachIndexed { actIdx, act ->
                                        if (actIdx > 0) {
                                            Text("·", color = fg.copy(alpha = 0.6f), fontWeight = FontWeight.Bold)
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = swipeActionIcon(act),
                                                contentDescription = null,
                                                tint = fg,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = act.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = fg
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    ) {
                        Surface(
                            shape = segShape,
                            color = rowBg,
                            modifier = Modifier
                                .animateItem()
                                .fillMaxWidth()
                                .clip(segShape)
                                .combinedClickable(
                                    onClick = {
                                        if (inSelectionMode) {
                                            onToggleSelect(app.packageName)
                                        } else {
                                            onInspectApp(app)
                                        }
                                    },
                                    onLongClick = {
                                        if (inSelectionMode) {
                                            onToggleSelect(app.packageName)
                                        } else {
                                            onSetActionMenuApp(app)
                                        }
                                    }
                                )
                                .testTag("app_card_${app.packageName}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = 16.dp,
                                        end = if (inSelectionMode) 16.dp else 4.dp,
                                        top = 13.dp,
                                        bottom = 13.dp
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable {
                                            if (inSelectionMode) {
                                                onToggleSelect(app.packageName)
                                            } else {
                                                onQuickSelectPackage(app.packageName)
                                            }
                                        }
                                ) {
                                    AppIconBadge(bitmap = iconBmp, label = app.label, size = 48.dp)
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    val metaStatus = when {
                                        !app.isEnabled -> "Disabled"
                                        app.excluded -> "Excluded"
                                        !app.isInstalled -> "Uninstalled"
                                        state.updatedSinceBackupPackages.contains(app.packageName) -> "Updated"
                                        else -> null
                                    }
                                    val statusColor = when (metaStatus) {
                                        "Disabled" -> Color(0xFFFFB74D)
                                        "Excluded" -> cs.error
                                        else -> cs.tertiary
                                    }
                                    Text(
                                        text = buildAnnotatedString {
                                            if (metaStatus != null) {
                                                withStyle(SpanStyle(color = statusColor, fontWeight = FontWeight.SemiBold)) {
                                                    append(metaStatus)
                                                }
                                                append(" • ")
                                            }
                                            append(app.packageName)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = metaColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = app.label,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (isEncrypted && engineConfig.encryptionPasswordStrategy.equals("advanced", ignoreCase = true)) {
                                            Icon(
                                                Icons.Rounded.Lock,
                                                contentDescription = "Encrypted",
                                                tint = vault.verified,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }

                                    val friendlyDate = formatFriendlyTimestamp(app.latestBackupAt)
                                    val backupLine = when {
                                        app.backupCount > 0 && friendlyDate.isNotBlank() -> "Last backup: $friendlyDate"
                                        app.backupCount > 0 -> "Last backup: ${app.backupCount} saved"
                                        else -> "No backup on device"
                                    }
                                    Text(
                                        text = backupLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (app.backupCount > 0) vault.verified else metaColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    val tagsForApp = appTags[app.packageName].orEmpty()
                                    if (tagsForApp.isNotEmpty()) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            tagsForApp.take(3).forEach { tag ->
                                                val lblDef = customLabels.firstOrNull { it.name.equals(tag, ignoreCase = true) }
                                                val pillBg = lblDef?.let { Color(it.colorHex) } ?: cs.primaryContainer
                                                val pillFg = if (lblDef != null) {
                                                    if (isLightColor(pillBg)) Color(0xFF121417) else Color.White
                                                } else cs.onPrimaryContainer
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = pillBg
                                                ) {
                                                    Text(
                                                        text = tag,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = pillFg,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                if (inSelectionMode) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        if (state.screenMode.isRestoreFamily && app.backupCount > 1) {
                                            IconButton(
                                                onClick = { onInspectApp(app) },
                                                modifier = Modifier.testTag("app_versions_${app.packageName}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.History,
                                                    contentDescription = "Choose backup version",
                                                    tint = cs.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                        Icon(
                                            imageVector = if (isSelected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                            contentDescription = if (isSelected) "Selected" else "Not selected",
                                            tint = when {
                                                !isSelected -> cs.onSurfaceVariant
                                                isDestructiveMode -> cs.error
                                                else -> cs.primary
                                            },
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                } else {
                                    IconButton(
                                        onClick = { onSetActionMenuApp(app) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("app_row_menu_${app.packageName}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.MoreVert,
                                            contentDescription = "App actions for ${app.label}",
                                            tint = cs.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (showAlphabetFastScroller) {
                AlphabetFastScroller(
                    listState = listState,
                    itemLabels = filtered.map { it.label }
                )
            }
        }
    }
}
