package com.revbackup.app.ui.viewmodel

import com.revbackup.app.data.preferences.UiPreferences
import com.revbackup.core.model.AppEngineConfig
import com.revbackup.core.model.EnvironmentOverview

data class VaultSpaceCategory(
    val id: String,
    val title: String,
    val subtitle: String,
    val bytes: Long,
    val itemCount: Int
)

data class VaultSpaceBreakdown(
    val totalDeviceBytes: Long = 0L,
    val freeDeviceBytes: Long = 0L,
    val vaultTotalBytes: Long = 0L,
    val cacheBytes: Long = 0L,
    val categories: List<VaultSpaceCategory> = emptyList(),
    val orphanedAppsCount: Int = 0,
    val orphanedSnapshotsCount: Int = 0,
    val orphanedBytes: Long = 0L
)

data class SettingsUiState(
    val overview: EnvironmentOverview = EnvironmentOverview(),
    val preferences: UiPreferences = UiPreferences(),
    val config: AppEngineConfig = AppEngineConfig(),
    val globalPassSet: Boolean = false,
    val spaceBreakdown: VaultSpaceBreakdown = VaultSpaceBreakdown()
)
