package com.revbackup.engine.api

import com.revbackup.core.api.BackupPlanRequest
import com.revbackup.core.api.EngineBackupRequest
import com.revbackup.core.api.EngineRestoreRequest
import com.revbackup.core.api.RevEngine
import com.revbackup.core.api.RevResult
import com.revbackup.core.engine.backup.BackupPlan

class PlanBackupEngineUseCase(private val engine: RevEngine) {
    suspend operator fun invoke(request: BackupPlanRequest): RevResult<BackupPlan> = engine.plan(request)
}

class StartBackupEngineUseCase(private val engine: RevEngine) {
    suspend operator fun invoke(request: EngineBackupRequest): RevResult<String> = engine.startBackup(request)
}

class StartRestoreEngineUseCase(private val engine: RevEngine) {
    suspend operator fun invoke(request: EngineRestoreRequest): RevResult<String> = engine.startRestore(request)
}

class VerifyBackupEngineUseCase(private val engine: RevEngine) {
    suspend operator fun invoke(packageName: String? = null): RevResult<String> = engine.verify(packageName)
}
