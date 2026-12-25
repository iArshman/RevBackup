package com.revbackup.core.engine.backup

import com.revbackup.core.model.BackupItemType

data class PlannedPart(
    val itemType: BackupItemType,
    val status: PlanPartStatus,
    val reason: String = ""
)

enum class PlanPartStatus {
    INCLUDED,
    SKIPPED_UNCHANGED,
    UNAVAILABLE_MODE,
    SKIPPED_INVALID
}

data class BackupPlan(
    val packageName: String,
    val allowed: Boolean,
    val blockReason: String = "",
    val parts: List<PlannedPart> = emptyList()
) {
    val includedItems: Set<BackupItemType>
        get() = parts.filter { it.status == PlanPartStatus.INCLUDED }.map { it.itemType }.toSet()
}
