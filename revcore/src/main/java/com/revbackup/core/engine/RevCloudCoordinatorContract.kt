package com.revbackup.core.engine

import com.revbackup.core.api.RevCloudFacade
import com.revbackup.core.model.DestinationConfig
import java.io.File

internal interface RevCloudCoordinatorContract : RevCloudFacade {
    suspend fun resolveUploadDestination(
        requestedDestId: String,
        autoCloudUpload: Boolean,
        autoCloudWifiOnly: Boolean
    ): Pair<DestinationConfig, String>?

    suspend fun uploadDirToDestination(
        dest: DestinationConfig,
        password: String,
        subFolder: String,
        localDir: File
    ): Result<String>
}
