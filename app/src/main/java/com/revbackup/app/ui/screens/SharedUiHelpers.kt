package com.revbackup.app.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.Launch
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shop
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.revbackup.app.data.preferences.AppSwipeAction

fun isLightColor(color: Color): Boolean {
    val luminance = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
    return luminance > 0.62f
}

fun swipeActionIcon(action: AppSwipeAction): ImageVector = when (action) {
    AppSwipeAction.NONE -> Icons.Rounded.DoNotDisturbOn
    AppSwipeAction.LAUNCH -> Icons.AutoMirrored.Rounded.Launch
    AppSwipeAction.ENABLE_DISABLE -> Icons.Rounded.AcUnit
    AppSwipeAction.UNINSTALL -> Icons.Rounded.DeleteOutline
    AppSwipeAction.FORCE_STOP -> Icons.Rounded.StopCircle
    AppSwipeAction.PLAY_STORE -> Icons.Rounded.Shop
    AppSwipeAction.CLEAR_DATA -> Icons.Rounded.CleaningServices
    AppSwipeAction.APP_INFO -> Icons.Rounded.Info
    AppSwipeAction.SHARE_APK -> Icons.Rounded.Share
    AppSwipeAction.BACKUP -> Icons.Rounded.Backup
    AppSwipeAction.RESTORE -> Icons.Rounded.Restore
    AppSwipeAction.LABELS -> Icons.AutoMirrored.Rounded.Label
    AppSwipeAction.FAVORITE -> Icons.Rounded.Star
    AppSwipeAction.DETAILS -> Icons.Rounded.Info
}
