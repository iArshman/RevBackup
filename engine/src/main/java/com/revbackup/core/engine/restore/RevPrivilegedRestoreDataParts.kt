package com.revbackup.core.engine.restore

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.revbackup.core.archive.RevArchiveEngine
import com.revbackup.core.crypto.RevPasswordKeyring
import com.revbackup.core.crypto.RevRecoveryKit
import com.revbackup.core.crypto.RevSealedMetadata
import com.revbackup.core.crypto.RevVaultCrypto
import com.revbackup.core.daemon.RevDaemonClient
import com.revbackup.core.installer.LocalPackageInstaller
import com.revbackup.core.model.AppEngineConfig
import com.revbackup.core.model.AppEntry
import com.revbackup.core.model.BackupItemType
import com.revbackup.core.model.BackupMode
import com.revbackup.core.model.BackupRecord
import com.revbackup.core.model.BackupRequest
import com.revbackup.core.model.OperationRunStatus
import com.revbackup.core.model.PartOutcome
import com.revbackup.core.model.PartOutcomeStatus
import com.revbackup.core.privilege.PrivilegeMode
import com.revbackup.core.privilege.PrivilegeProvider
import com.revbackup.core.privilege.RevPathResolver
import com.revbackup.core.privilege.RootPrivilegeProvider
import com.revbackup.core.privilege.RootShell
import com.revbackup.core.privilege.ShizukuPrivilegeProvider
import com.revbackup.core.security.RevSecurityGuards
import com.revbackup.core.store.*
import com.revbackup.core.system.RevSystemManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.crypto.AEADBadTagException
import com.revbackup.core.engine.backup.BackupPlanner
import com.revbackup.core.engine.backup.PlanPartStatus
import com.revbackup.core.engine.common.RevPrivilegedAppEngine
import com.revbackup.core.engine.common.StageTimer


internal suspend fun RevPrivilegedAppEngine.restorePrivilegedDataAndExternalParts(
    pkg: String,
    dir: File,
    userId: Int,
    backend: com.revbackup.core.privilege.DaemonBackend,
    cfg: AppEngineConfig,
    manifest: JSONObject,
    itemsMeta: JSONArray,
    effectiveSelectedItems: Set<BackupItemType>,
    wantedKeys: Set<String>,
    oldPasses: List<String>,
    currentUid: Int,
    currentCacheGid: Int,
    wasInstalledBeforeApk: Boolean,
    includeSsaid: Boolean,
    includeNetpolicy: Boolean,
    cleanRestore: Boolean,
    isBatchRestore: Boolean,
    savedEnabledState: Int,
    unavailableIds: MutableSet<String>,
    extraSummary: MutableList<String>,
    partOutcomes: MutableList<PartOutcome>,
    timingSpans: LinkedHashMap<String, Long>,
    timer: StageTimer,
    workingPassRef: Array<String>,
    onProgress: (percent: Int, phase: String, item: String) -> Unit
): CancellationException? {
    // Record explicit SKIPPED/ERR_UNAVAILABLE outcomes for parts unsupported by active privilege mode (e.g. Shizuku + DATA/DATA_DE/SSAID)
    val privilegeProvider: PrivilegeProvider =
        if (backend == com.revbackup.core.privilege.DaemonBackend.ROOT) RootPrivilegeProvider(context)
        else ShizukuPrivilegeProvider(context)
    val unifiedMf = UnifiedManifestCodec.fromJson(manifest, dir, BackupKind.APP)
    val restorePlan = BackupPlanner.planAppRestore(
        record = unifiedMf.toBackupRecord(),
        requestedItems = effectiveSelectedItems,
        provider = privilegeProvider
    )
    for (planned in restorePlan.parts) {
        if (planned.itemType != BackupItemType.APK && planned.status == PlanPartStatus.UNAVAILABLE_MODE) {
            unavailableIds.add(planned.itemType.apiKey)
            partOutcomes.add(
                PartOutcome(
                    partId = planned.itemType.apiKey,
                    label = planned.itemType.label,
                    status = PartOutcomeStatus.SKIPPED,
                    errorCode = "ERR_UNAVAILABLE",
                    errorMessage = planned.reason
                )
            )
        }
    }
    if (includeSsaid && backend != com.revbackup.core.privilege.DaemonBackend.ROOT && partOutcomes.none { it.partId == "ssaid" }) {
        unavailableIds.add("ssaid")
        partOutcomes.add(
            PartOutcome(
                partId = "ssaid",
                label = "SSAID",
                status = PartOutcomeStatus.SKIPPED,
                errorCode = "ERR_UNAVAILABLE",
                errorMessage = "Capturing or restoring per-app Android ID (SSAID) requires Root."
            )
        )
    }
    if (includeNetpolicy && backend != com.revbackup.core.privilege.DaemonBackend.ROOT && partOutcomes.none { it.partId == "netpolicy" }) {
        unavailableIds.add("netpolicy")
        partOutcomes.add(
            PartOutcome(
                partId = "netpolicy",
                label = "Network Policy",
                status = PartOutcomeStatus.SKIPPED,
                errorCode = "ERR_UNAVAILABLE",
                errorMessage = "Capturing or restoring network policy requires Root."
            )
        )
    }

    var packageForceStopped = false
    suspend fun ensureForceStoppedOnce() {
        if (!packageForceStopped) {
            timer.measure("force_stop") {
                RevDaemonClient.forceStop(context, backend, pkg, userId)
            }
            packageForceStopped = true
        }
    }
    var disabledForExtRestore = false

    var restoredDataArchive = false
    var cancelledDuringParts: CancellationException? = null
    try {
    for (i in 0 until itemsMeta.length()) {
        val io = itemsMeta.getJSONObject(i)
        val type = io.optString("type", io.optString("part_id"))
        val statusStr = io.optString("status", "SUCCESS")
        if (statusStr.equals("FAILED", ignoreCase = true) || statusStr.equals("SKIPPED", ignoreCase = true)) continue
        if (type !in wantedKeys || type in unavailableIds || type == "apk") continue
        if (isBatchRestore && pkg == "com.google.android.gms" && (type == "data" || type == "data_de")) {
            val gmsMsg = "Skipping Play services data in batch restore."
            store.logTask(tag = "AppRestoreTask", message = "$pkg: $gmsMsg", category = "restore")
            extraSummary.add(gmsMsg)
            partOutcomes.add(PartOutcome(type, type.uppercase(), PartOutcomeStatus.SKIPPED, errorCode = "ERR_GMS_BATCH_SKIP", errorMessage = gmsMsg))
            continue
        }
        val daemonKind = io.optString("daemon", when {
            io.optString("snapshot_id").isNotBlank() -> "revcore-snapshot"
            io.optString("mirror_dir").isNotBlank() -> "revcore-mirror"
            type in setOf("data", "data_de", "external", "obb", "media", "profiles") -> "revcore"
            else -> ""
        })

        val partStart = System.currentTimeMillis()
        runCatching {
            when (daemonKind) {
                "revcore-snapshot" -> {
                    if ((type == "data" || type == "data_de") && backend == com.revbackup.core.privilege.DaemonBackend.ROOT) {
                        if (currentUid <= 0) error("ERR_UID_NOT_FOUND: Cannot resolve current UID for $pkg")
                        val estBytes = io.optLong("size", io.optLong("size_bytes", 0L))
                        val targetPath = if (type == "data") "/data/user/$userId/$pkg" else "/data/user_de/$userId/$pkg"
                        checkDestinationSpace(targetPath, estBytes, cfg).getOrThrow()
                        ensureForceStoppedOnce()
                        val repoPath = io.optString("snapshot_repo")
                        suspend fun attemptSnapshotRestore(pass: String): JSONObject =
                            RevDaemonClient.restoreDaemonSnapshot(
                                context = context,
                                backend = backend,
                                repoDir = repoPath,
                                snapshotId = io.optString("snapshot_id"),
                                targetDir = targetPath,
                                targetUid = currentUid,
                                targetGid = currentUid,
                                restoreSelinux = true,
                                cleanRestore = cleanRestore,
                                passphrase = pass
                            )
                        var snapRes = attemptSnapshotRestore(workingPassRef[0])
                        if (!snapRes.optBoolean("ok", false) &&
                            snapRes.optString("code") == "ERR_WRONG_PASSWORD" &&
                            oldPasses.isNotEmpty()
                        ) {
                            val sampleEncChunk = File(repoPath, "chunks")
                                .takeIf { it.isDirectory }
                                ?.walkTopDown()
                                ?.firstOrNull { it.isFile && !it.name.endsWith(".tmp") && RevVaultCrypto.isEncryptedContainer(it) }
                            val fallbackPass = sampleEncChunk?.let {
                                RevPasswordKeyring.resolveWorkingPassphrase(it, oldPasses)?.first
                            } ?: oldPasses.firstOrNull { cand ->
                                attemptSnapshotRestore(cand).also { r -> snapRes = r }.optBoolean("ok", false)
                            }
                            if (!fallbackPass.isNullOrBlank()) {
                                workingPassRef[0] = fallbackPass
                                if (!snapRes.optBoolean("ok", false)) {
                                    snapRes = attemptSnapshotRestore(fallbackPass)
                                }
                            }
                        }
                        if (!snapRes.optBoolean("ok", false)) {
                            error(snapRes.optString("message", "Snapshot restore failed"))
                        }
                        extraSummary.add("snapshot $type (${snapRes.optInt("entries")} files)")
                        val dt = System.currentTimeMillis() - partStart
                        timingSpans[type] = dt
                        partOutcomes.add(PartOutcome(type, type.uppercase(), PartOutcomeStatus.SUCCESS, snapRes.optLong("bytes", 0L), dt))
                    }
                }

                "revcore-mirror" -> {
                    if ((type == "data" || type == "data_de") && backend == com.revbackup.core.privilege.DaemonBackend.ROOT) {
                        if (currentUid <= 0) error("ERR_UID_NOT_FOUND: Cannot resolve current UID for $pkg")
                        val estBytes = io.optLong("size", io.optLong("size_bytes", 0L))
                        val targetPath = if (type == "data") "/data/user/$userId/$pkg" else "/data/user_de/$userId/$pkg"
                        checkDestinationSpace(targetPath, estBytes, cfg).getOrThrow()
                        ensureForceStoppedOnce()
                        val mirRes = RevDaemonClient.syncDaemonMirror(
                            context = context,
                            backend = backend,
                            sourceDir = io.optString("mirror_dir"),
                            mirrorDir = targetPath,
                            excludeCache = false,
                            deleteExtraneous = cleanRestore,
                            dryRun = false,
                            targetUid = currentUid,
                            targetGid = currentUid,
                            restoreSelinux = true
                        )
                        if (!mirRes.optBoolean("ok", false)) {
                            error(mirRes.optString("message", "Mirror restore failed"))
                        }
                        extraSummary.add("mirror $type (${mirRes.optInt("copiedFiles")} files)")
                        val dt = System.currentTimeMillis() - partStart
                        timingSpans[type] = dt
                        partOutcomes.add(PartOutcome(type, type.uppercase(), PartOutcomeStatus.SUCCESS, mirRes.optLong("bytes", 0L), dt))
                    }
                }

                "revcore" -> {
                    val arcName = io.optString("archive_file", io.optString("archive"))
                    val arcFile = File(dir, arcName)
                    if (arcName.isBlank() || !arcFile.exists()) {
                        error("ERR_NOT_FOUND: Archive missing: $arcName")
                    }
                    val estBytes = io.optLong("size", io.optLong("size_bytes", arcFile.length())).coerceAtLeast(arcFile.length())
                    if ((type == "data" || type == "data_de") && !restoredDataArchive && backend == com.revbackup.core.privilege.DaemonBackend.ROOT) {
                        restoredDataArchive = true
                        if (currentUid <= 0) {
                            error("ERR_UID_NOT_FOUND: Cannot resolve current UID for $pkg")
                        }
                        timer.measure("data_space") {
                            checkDestinationSpace("/data", estBytes, cfg).getOrThrow()
                        }
                        ensureForceStoppedOnce()
                        val ceTarget = if ("data" in wantedKeys && "data" !in unavailableIds) "/data/user/$userId/$pkg" else ""
                        val deTarget = if ("data_de" in wantedKeys && "data_de" !in unavailableIds) "/data/user_de/$userId/$pkg" else ""
                        val daemonArcPath = RevPathResolver.resolvePrivilegedPath(
                            rawPath = arcFile.absolutePath,
                            userId = userId,
                            isRooted = (backend == com.revbackup.core.privilege.DaemonBackend.ROOT)
                        )
                        val isEncData = RevVaultCrypto.isEncryptedContainer(arcFile)
                        suspend fun attemptDaemonDataRestore(pass: String): JSONObject =
                            RevDaemonClient.restoreAppDataTree(
                                context = context,
                                backend = backend,
                                packageName = pkg,
                                archivePath = daemonArcPath,
                                targetDataDir = ceTarget,
                                targetDeDataDir = deTarget,
                                targetUid = currentUid,
                                targetGid = currentUid,
                                cacheGid = currentCacheGid,
                                restoreSelinux = true,
                                cleanRestore = cleanRestore,
                                passphrase = pass,
                                expectedSha256 = ""
                            ) { pct, _, item, _, _ ->
                                onProgress(65 + (pct * 25) / 100, "restoring-data", item)
                            }
                        var res = attemptDaemonDataRestore(if (isEncData) workingPassRef[0] else "")
                        if (!res.optBoolean("ok", false) &&
                            isEncData &&
                            res.optString("code") == "ERR_WRONG_PASSWORD" &&
                            oldPasses.isNotEmpty()
                        ) {
                            val fallbackPass = RevPasswordKeyring.resolveWorkingPassphrase(arcFile, oldPasses)?.first
                            if (!fallbackPass.isNullOrBlank()) {
                                workingPassRef[0] = fallbackPass
                                res = attemptDaemonDataRestore(fallbackPass)
                            }
                        }
                        if (!res.optBoolean("ok", false)) {
                            error(res.optString("message", "Data restore failed via RevCore daemon"))
                        }
                        val restoredEntries = res.optInt("entries", 0)
                        if (restoredEntries == 0 && arcFile.length() > 0L) {
                            error("ERR_EMPTY_ARCHIVE: Archive $arcName extracted 0 entries")
                        }
                        val modeTag = if (cleanRestore) "clean" else "merged"
                        extraSummary.add("app data ($restoredEntries entries, $modeTag)")
                        val dt = System.currentTimeMillis() - partStart
                        val bytes = res.optLong("bytes", arcFile.length())
                        timer.record("data_restore", dt, bytes)
                        timer.mergeFromJson("data", res.optJSONObject("timings"))
                        if (ceTarget.isNotBlank()) {
                            timingSpans["data"] = dt
                            partOutcomes.add(PartOutcome("data", "App Data", PartOutcomeStatus.SUCCESS, bytes, dt))
                        }
                        if (deTarget.isNotBlank()) {
                            timingSpans["data_de"] = dt
                            partOutcomes.add(PartOutcome("data_de", "Device-Protected Data", PartOutcomeStatus.SUCCESS, 0L, dt))
                        }
                    } else if (type == "external" || type == "obb" || type == "media") {
                        val defaultSub = when (type) {
                            "external" -> "Android/data/$pkg"
                            "obb" -> "Android/obb/$pkg"
                            else -> "Android/media/$pkg"
                        }
                        val targetPath = "/storage/emulated/$userId/$defaultSub"
                        checkDestinationSpace(targetPath, estBytes, cfg).getOrThrow()
                        ensureForceStoppedOnce()
                        if (type == "external" && !wasInstalledBeforeApk && !disabledForExtRestore) {
                            disabledForExtRestore = RevDaemonClient.setPackageEnabledState(context, backend, pkg, userId, 3)
                        }
                        val extUid = if (type == "media") 1023 else (if (currentUid > 0) currentUid else 1023)
                        val extGid = when (type) {
                            "external" -> 1078 // AID_EXT_DATA_RW
                            "obb" -> 1079      // AID_EXT_OBB_RW
                            else -> 1023       // AID_MEDIA_RW
                        }
                        val cleanArcName = arcName.lowercase().removeSuffix(".rvb2")
                        val dt: Long
                        val bytesOut: Long
                        if (cleanArcName.endsWith(".zip")) {
                            val zipStageDir = File(store.backupsRoot, ".tmp_ext_stage_${System.currentTimeMillis()}_$type").apply { mkdirs() }
                            try {
                                val isEncZip = RevVaultCrypto.isEncryptedContainer(arcFile)
                                val rawBase: InputStream = BufferedInputStream(FileInputStream(arcFile), 256 * 1024)
                                val canonicalStage = zipStageDir.canonicalPath + File.separator
                                var extractedCount = 0
                                var extractedBytes = 0L
                                rawBase.use { rawIn ->
                                    val nonClosingRaw = object : InputStream() {
                                        override fun read(): Int = rawIn.read()
                                        override fun read(b: ByteArray, off: Int, len: Int): Int = rawIn.read(b, off, len)
                                        override fun available(): Int = rawIn.available()
                                        override fun close() {}
                                    }
                                    val zipIn = try {
                                        if (isEncZip) {
                                            val dec = RevPasswordKeyring.openDecryptingStreamOverRawWithFallback(
                                                fileForProbe = arcFile,
                                                rawStream = nonClosingRaw,
                                                primaryPassphrase = workingPassRef[0],
                                                oldPasswords = oldPasses
                                            )
                                            if (dec.matchedPassphrase.isNotBlank()) workingPassRef[0] = dec.matchedPassphrase
                                            dec.stream
                                        } else {
                                            nonClosingRaw
                                        }
                                    } catch (e: Throwable) {
                                        if (RevPasswordKeyring.isWrongPasswordError(e)) {
                                            error("ERR_WRONG_PASSWORD: Wrong password or corrupted archive for $type")
                                        }
                                        throw e
                                    }
                                    try {
                                        zipIn.use { decOrRaw ->
                                            val nonClosingDec = object : InputStream() {
                                                override fun read(): Int = decOrRaw.read()
                                                override fun read(b: ByteArray, off: Int, len: Int): Int = decOrRaw.read(b, off, len)
                                                override fun available(): Int = decOrRaw.available()
                                                override fun close() {}
                                            }
                                            ZipInputStream(nonClosingDec).use { zis ->
                                                var entry = zis.nextEntry
                                                val buf = ByteArray(256 * 1024)
                                                while (entry != null) {
                                                    val safeRel = RevSecurityGuards.sanitizeArchiveEntry(entry.name)
                                                    if (!safeRel.isNullOrBlank()) {
                                                        val outF = File(zipStageDir, safeRel)
                                                        if (!outF.canonicalPath.startsWith(canonicalStage)) {
                                                            error("ERR_UNSAFE_ARCHIVE: Zip entry escaped staging root: ${entry.name}")
                                                        }
                                                        if (entry.isDirectory) {
                                                            outF.mkdirs()
                                                        } else {
                                                            outF.parentFile?.mkdirs()
                                                            FileOutputStream(outF).use { fos ->
                                                                while (true) {
                                                                    val n = zis.read(buf)
                                                                    if (n <= 0) break
                                                                    fos.write(buf, 0, n)
                                                                    extractedBytes += n
                                                                }
                                                            }
                                                            extractedCount++
                                                        }
                                                    }
                                                    zis.closeEntry()
                                                    entry = zis.nextEntry
                                                }
                                            }
                                            val aeadDrain = ByteArray(64 * 1024)
                                            while (decOrRaw.read(aeadDrain) >= 0) {
                                                // authenticate final AEAD chunk
                                            }
                                        }
                                    } catch (e: Throwable) {
                                        if (RevPasswordKeyring.isWrongPasswordError(e)) {
                                            error("ERR_WRONG_PASSWORD: Wrong password or corrupted archive for $type (${e.message})")
                                        }
                                        throw e
                                    }
                                }
                                if (extractedCount == 0 && arcFile.length() > 0L) {
                                    error("ERR_EMPTY_ARCHIVE: Zip archive $arcName extracted 0 entries")
                                }
                                val mirRes = RevDaemonClient.syncDaemonMirror(
                                    context = context,
                                    backend = backend,
                                    sourceDir = zipStageDir.absolutePath,
                                    mirrorDir = targetPath,
                                    excludeCache = false,
                                    deleteExtraneous = cleanRestore,
                                    dryRun = false,
                                    targetUid = extUid,
                                    targetGid = extGid,
                                    restoreSelinux = true
                                )
                                if (!mirRes.optBoolean("ok", false)) {
                                    error(mirRes.optString("message", "$type mirror sync failed"))
                                }
                                dt = System.currentTimeMillis() - partStart
                                bytesOut = extractedBytes.coerceAtLeast(arcFile.length())
                            } finally {
                                runCatching { zipStageDir.deleteRecursively() }
                            }
                        } else {
                            val isEncExt = RevVaultCrypto.isEncryptedContainer(arcFile)
                            val daemonExtArcPath = RevPathResolver.resolvePrivilegedPath(
                                rawPath = arcFile.absolutePath,
                                userId = userId,
                                isRooted = (backend == com.revbackup.core.privilege.DaemonBackend.ROOT)
                            )
                            suspend fun attemptExtRestore(pass: String): JSONObject =
                                RevDaemonClient.restoreAppDataTree(
                                    context = context,
                                    backend = backend,
                                    packageName = pkg,
                                    archivePath = daemonExtArcPath,
                                    targetDataDir = targetPath,
                                    targetDeDataDir = "",
                                    targetUid = extUid,
                                    targetGid = extGid,
                                    restoreSelinux = true,
                                    cleanRestore = cleanRestore,
                                    passphrase = pass,
                                    expectedSha256 = ""
                                )
                            var res = attemptExtRestore(if (isEncExt) workingPassRef[0] else "")
                            if (!res.optBoolean("ok", false) &&
                                isEncExt &&
                                res.optString("code") == "ERR_WRONG_PASSWORD" &&
                                oldPasses.isNotEmpty()
                            ) {
                                val fallbackPass = RevPasswordKeyring.resolveWorkingPassphrase(arcFile, oldPasses)?.first
                                if (!fallbackPass.isNullOrBlank()) {
                                    workingPassRef[0] = fallbackPass
                                    res = attemptExtRestore(fallbackPass)
                                }
                            }
                            dt = System.currentTimeMillis() - partStart
                            if (!res.optBoolean("ok", false)) {
                                error(res.optString("message", "$type restore failed"))
                            }
                            val extEntries = res.optInt("entries", 0)
                            if (extEntries == 0 && arcFile.length() > 0L) {
                                error("ERR_EMPTY_ARCHIVE: Archive $arcName extracted 0 entries for $type")
                            }
                            bytesOut = res.optLong("bytes", arcFile.length())
                        }
                        extraSummary.add(type)
                        timingSpans[type] = dt
                        timer.record("ext_${type}_restore", dt, bytesOut)
                        partOutcomes.add(PartOutcome(type, type.uppercase(), PartOutcomeStatus.SUCCESS, bytesOut, dt))
                    } else if (type == "profiles" && backend == com.revbackup.core.privilege.DaemonBackend.ROOT) {
                        if (currentUid <= 0) {
                            error("ERR_UID_NOT_FOUND: Cannot resolve current UID for $pkg")
                        }
                        val isEncProf = RevVaultCrypto.isEncryptedContainer(arcFile)
                        val daemonProfArcPath = RevPathResolver.resolvePrivilegedPath(
                            rawPath = arcFile.absolutePath,
                            userId = userId,
                            isRooted = true
                        )
                        suspend fun attemptProfRestore(pass: String): JSONObject =
                            RevDaemonClient.restoreArtProfiles(
                                context = context,
                                backend = backend,
                                packageName = pkg,
                                userId = userId,
                                targetUid = currentUid,
                                archivePath = daemonProfArcPath,
                                passphrase = pass,
                                expectedSha256 = ""
                            )
                        var res = attemptProfRestore(if (isEncProf) workingPassRef[0] else "")
                        if (!res.optBoolean("ok", false) &&
                            isEncProf &&
                            res.optString("code") == "ERR_WRONG_PASSWORD" &&
                            oldPasses.isNotEmpty()
                        ) {
                            val fallbackPass = RevPasswordKeyring.resolveWorkingPassphrase(arcFile, oldPasses)?.first
                            if (!fallbackPass.isNullOrBlank()) {
                                workingPassRef[0] = fallbackPass
                                res = attemptProfRestore(fallbackPass)
                            }
                        }
                        val dt = System.currentTimeMillis() - partStart
                        if (!res.optBoolean("ok", false)) {
                            error(res.optString("message", "ART profile restore failed"))
                        }
                        extraSummary.add("ART profiles")
                        timingSpans["profiles"] = dt
                        timer.record("profiles_restore", dt, res.optLong("bytes", arcFile.length()))
                        partOutcomes.add(
                            PartOutcome(
                                partId = "profiles",
                                label = BackupItemType.PROFILES.label,
                                status = PartOutcomeStatus.SUCCESS,
                                bytesProcessed = res.optLong("bytes", arcFile.length()),
                                durationMs = dt
                            )
                        )
                    }
                }
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            val dt = System.currentTimeMillis() - partStart
            val msg = err.message ?: "$type restore failed"
            val code = if (msg.startsWith("ERR_")) msg.substringBefore(":") else "ERR_${type.uppercase()}"
            if ((type == "data" || type == "data_de") && restoredDataArchive) {
                if ("data" in wantedKeys && partOutcomes.none { it.partId == "data" }) {
                    partOutcomes.add(PartOutcome("data", "App Data", PartOutcomeStatus.FAILED, durationMs = dt, errorCode = code, errorMessage = msg))
                }
                if ("data_de" in wantedKeys && partOutcomes.none { it.partId == "data_de" }) {
                    partOutcomes.add(PartOutcome("data_de", "Device-Protected Data", PartOutcomeStatus.FAILED, durationMs = dt, errorCode = code, errorMessage = msg))
                }
            } else {
                partOutcomes.add(PartOutcome(type, type.uppercase(), PartOutcomeStatus.FAILED, durationMs = dt, errorCode = code, errorMessage = msg))
            }
        }
    }
    } catch (ce: CancellationException) {
        cancelledDuringParts = ce
    } finally {
        if (disabledForExtRestore && savedEnabledState != 3) {
            withContext(NonCancellable) {
                runCatching { RevDaemonClient.setPackageEnabledState(context, backend, pkg, userId, 1) }
            }
        }
    }


    return cancelledDuringParts
}
