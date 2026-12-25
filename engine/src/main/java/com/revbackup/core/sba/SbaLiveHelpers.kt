package com.revbackup.core.sba

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.daemon.RevDaemonClient
import com.revbackup.core.engine.common.RevPrivilegedAppEngine
import com.revbackup.core.engine.vault.RevVaultStore
import com.revbackup.core.engine.common.StageTimer
import com.revbackup.core.installer.LocalPackageInstaller
import com.revbackup.core.model.AppEngineConfig
import com.revbackup.core.model.AppEntry
import com.revbackup.core.model.BackupItemType
import com.revbackup.core.model.BackupRecord
import com.revbackup.core.model.BackupRequest
import com.revbackup.core.model.CompressionCodec
import com.revbackup.core.model.OperationRunStatus
import com.revbackup.core.model.PartOutcome
import com.revbackup.core.model.PartOutcomeStatus
import com.revbackup.core.privilege.PrivilegeMode
import com.revbackup.core.security.RevSecurityGuards
import com.revbackup.core.store.BackupKind
import com.revbackup.core.system.RevSystemManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest


internal suspend fun SbaLiveEngine.logRestoreItem(store: RevVaultStore, level: String, pkg: String, message: String) {
        val tag = when {
            message.startsWith("Permission restored:") || message.startsWith("AppOp restored:") || message.startsWith("Restored runtime permissions") -> "PermissionsHelper"
            message.startsWith("Restored notification") -> "NotificationPolicyBackupHelper"
            message.startsWith("SbaHelper:") -> "SbaHelper"
            else -> "AppRestoreTask"
        }
        val cleanMsg = if (tag == "AppRestoreTask") "[$pkg] $message" else message
        store.logTask(tag = tag, message = cleanMsg, level = level, category = "RESTORE")
    }

internal fun SbaLiveEngine.copyRawApkWithSha256(src: File, dst: File): Pair<Long, String> {
        val tmp = SbaLayoutManager.tempSiblingFile(dst)
        dst.parentFile?.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(256 * 1024)
        var total = 0L
        var ok = false
        try {
            FileInputStream(src).use { input ->
                FileOutputStream(tmp).use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        digest.update(buf, 0, n)
                        output.write(buf, 0, n)
                        total += n
                    }
                    output.flush()
                    runCatching { output.fd.sync() }
                }
            }
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
                tmp.delete()
            }
            ok = true
            return total to digest.digest().joinToString("") { "%02x".format(it) }
        } finally {
            if (!ok) tmp.delete()
        }
    }

internal fun SbaLiveEngine.writeStreamingDirectoryContainer(
        outFile: File,
        entryName: String,
        sourceDir: File,
        excludeCache: Boolean,
        zstdLevel: Int,
        passphrase: String?,
        archiveMetaJson: String
    ): Pair<SbaHeader, Long> {
        val (hdr, records) = SbaContainerWriter.writeStreaming(
            outputFile = outFile,
            entries = listOf(
                SbaStreamingEntryInput(
                    name = entryName,
                    isTar = true
                ) { tarOut ->
                    SbaTarStream.writeDirectoryToStream(tarOut, sourceDir, excludeCache = excludeCache)
                }
            ),
            zstdLevel = zstdLevel,
            passphrase = passphrase,
            archiveMetadata = archiveMetaJson
        )
        return hdr to (records.firstOrNull()?.uncompressedSize ?: 0L)
    }

internal fun SbaLiveEngine.writeStreamingFilesContainer(
        outFile: File,
        entryName: String,
        namedFiles: List<Pair<String, File>>,
        zstdLevel: Int,
        passphrase: String?,
        archiveMetaJson: String
    ): Pair<SbaHeader, Long> {
        val (hdr, records) = SbaContainerWriter.writeStreaming(
            outputFile = outFile,
            entries = listOf(
                SbaStreamingEntryInput(
                    name = entryName,
                    isTar = true
                ) { tarOut ->
                    SbaTarStream.writeNamedFilesToStream(tarOut, namedFiles)
                }
            ),
            zstdLevel = zstdLevel,
            passphrase = passphrase,
            archiveMetadata = archiveMetaJson
        )
        return hdr to (records.firstOrNull()?.uncompressedSize ?: 0L)
    }

internal fun SbaLiveEngine.resolveSharedLibApkFiles(
        context: Context,
        app: AppEntry,
        daemonSharedLibs: List<String> = emptyList()
    ): List<File> {
        val excludedPaths = buildSet {
            if (app.sourceDir.isNotBlank()) add(app.sourceDir)
            addAll(app.splitSourceDirs)
        }
        val candidates = LinkedHashSet<String>()
        app.sharedLibs.forEach { if (it.isNotBlank()) candidates.add(it) }
        daemonSharedLibs.forEach { if (it.isNotBlank()) candidates.add(it) }
        if (candidates.isEmpty()) {
            runCatching {
                val ai = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getApplicationInfo(
                        app.packageName,
                        PackageManager.ApplicationInfoFlags.of(PackageManager.GET_SHARED_LIBRARY_FILES.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_SHARED_LIBRARY_FILES)
                }
                ai.sharedLibraryFiles?.forEach { if (!it.isNullOrBlank()) candidates.add(it) }
            }
        }
        return candidates
            .filter { it !in excludedPaths && it.endsWith(".apk", ignoreCase = true) }
            .map { File(it) }
            .filter { it.isFile && it.canRead() && it.length() > 0L }
    }

internal fun SbaLiveEngine.estimateLocalTreeBytes(dir: File, excludeCache: Boolean): Long {
        if (!dir.isDirectory || !dir.canRead()) return 0L
        var total = 0L
        val rootPath = dir.absolutePath
        for (f in dir.walkTopDown()) {
            if (excludeCache && f != dir) {
                val rel = f.absolutePath.removePrefix(rootPath).trimStart(File.separatorChar)
                val firstSeg = rel.substringBefore(File.separatorChar)
                if (firstSeg == "cache" || firstSeg == "code_cache") continue
            }
            if (f.isFile) total += f.length()
        }
        return total
    }

internal fun SbaLiveEngine.writeApkParts(
        context: Context,
        backupDir: File,
        app: AppEntry,
        zstdLevel: Int,
        apkPassphrase: String?,
        nowMs: Long,
        partsOut: MutableMap<String, SbaPartMetadata>,
        daemonState: JSONObject? = null
    ): Pair<Boolean, Boolean> {
        val preset = SbaContainerFormat.CompressionPreset.fromLevel(zstdLevel)
        val resolvedBasePath = app.sourceDir.takeIf { it.isNotBlank() && File(it).isFile }
            ?: daemonState?.optString("sourceDir", "").orEmpty()
        val baseFile = resolvedBasePath.takeIf { it.isNotBlank() }?.let { File(it) }
        if (baseFile == null || !baseFile.isFile || !baseFile.canRead()) {
            error("ERR_NO_BASE_APK: Base APK unreadable for ${app.packageName}")
        }
        // <pkg>.app is a RAW APK (PK\x03\x04), NOT wrapped in SBA1/tar.
        val appOut = File(backupDir, SbaContainerFormat.partFileName(app.packageName, SbaContainerFormat.PART_APP))
        val (rawSize, _) = copyRawApkWithSha256(baseFile, appOut)
        partsOut[SbaContainerFormat.PART_APP] = SbaPartMetadata(
            backupDate = nowMs,
            backupSize = appOut.length(),
            sizeMirrored = rawSize,
            requiredMinAppVersion = app.versionCode,
            isEncrypted = false,
            encryptionMethod = SbaContainerFormat.ENC_NONE
        )

        val rawSplits = app.splitSourceDirs.ifEmpty {
            val arr = daemonState?.optJSONArray("splitSourceDirs")
            if (arr != null) (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) } else emptyList()
        }
        val splitFiles = rawSplits.mapIndexedNotNull { idx, p ->
            val f = File(p)
            if (f.isFile && f.canRead()) "split_${idx}_${f.name}" to f else null
        }
        val hasSplits = splitFiles.isNotEmpty()
        if (hasSplits) {
            val splitsOut = File(backupDir, SbaContainerFormat.partFileName(app.packageName, SbaContainerFormat.PART_SPLITS))
            val metaJson = SbaContainerFormat.buildAppDataMetaJson(
                packageName = app.packageName,
                entries = listOf(SbaContainerFormat.PART_SPLITS),
                encrypted = !apkPassphrase.isNullOrEmpty(),
                compressionPreset = SbaContainerFormat.CompressionPreset.NONE,
                versionCode = app.versionCode,
                versionName = app.versionName
            )
            val (hdr, splitsRawSize) = writeStreamingFilesContainer(
                outFile = splitsOut,
                entryName = SbaContainerFormat.PART_SPLITS,
                namedFiles = splitFiles,
                zstdLevel = 0,
                passphrase = apkPassphrase,
                archiveMetaJson = metaJson
            )
            partsOut[SbaContainerFormat.PART_SPLITS] = SbaPartMetadata(
                backupDate = nowMs,
                backupSize = splitsOut.length(),
                sizeMirrored = splitsRawSize,
                requiredMinAppVersion = app.versionCode,
                isEncrypted = hdr.isEncrypted,
                encryptionMethod = hdr.encryptionMethod
            )
        }

        // <pkg>.libs contains shared library APKs (sharedLibraryFiles *.apk), NOT JNI lib/*.so.
        val daemonLibs = daemonState?.optJSONArray("sharedLibraryFiles")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        }.orEmpty()
        val sharedLibFiles = resolveSharedLibApkFiles(context, app, daemonLibs)
            .mapIndexed { idx, f -> "lib_${idx}_${f.name}" to f }
        val hasLibs = sharedLibFiles.isNotEmpty()
        if (hasLibs) {
            val libsOut = File(backupDir, SbaContainerFormat.partFileName(app.packageName, SbaContainerFormat.PART_LIBS))
            val metaJson = SbaContainerFormat.buildAppDataMetaJson(
                packageName = app.packageName,
                entries = listOf(SbaContainerFormat.PART_LIBS),
                encrypted = !apkPassphrase.isNullOrEmpty(),
                compressionPreset = preset,
                versionCode = app.versionCode,
                versionName = app.versionName
            )
            val (hdr, libsRawSize) = writeStreamingFilesContainer(
                outFile = libsOut,
                entryName = SbaContainerFormat.PART_LIBS,
                namedFiles = sharedLibFiles,
                zstdLevel = 0,
                passphrase = apkPassphrase,
                archiveMetaJson = metaJson
            )
            partsOut[SbaContainerFormat.PART_LIBS] = SbaPartMetadata(
                backupDate = nowMs,
                backupSize = libsOut.length(),
                sizeMirrored = libsRawSize,
                requiredMinAppVersion = app.versionCode,
                isEncrypted = hdr.isEncrypted,
                encryptionMethod = hdr.encryptionMethod
            )
        }
        SbaLayoutManager.pruneStaleApkSidecars(backupDir, hasSplits = hasSplits, hasLibs = hasLibs, packageName = app.packageName)
        return hasSplits to hasLibs
    }

internal fun SbaLiveEngine.collectRuntimePermissions(context: Context, packageName: String): List<SbaPermissionState> =
        runCatching {
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            }
            val names = pi.requestedPermissions ?: return@runCatching emptyList()
            val flags = pi.requestedPermissionsFlags ?: IntArray(names.size)
            names.indices.map { i ->
                val granted = (flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                SbaPermissionState(id = names[i], granted = granted, flags = flags[i])
            }.take(256)
        }.getOrDefault(emptyList())

internal fun SbaLiveEngine.resolveCandidatePasswordForPart(
        store: RevVaultStore,
        pkg: String,
        explicitPassphrase: String,
        partMeta: SbaPartMetadata?,
        partFile: File? = null
    ): String {
        val candidates = store.resolveCandidatePasswords(pkg, explicitPassphrase)
        if (candidates.isEmpty()) return ""
        val isEncryptedByHeader = partFile != null && SbaLayoutManager.hasSbaMagic(partFile) &&
            runCatching {
                val hdr = ByteArray(SbaContainerFormat.HEADER_SIZE_V2)
                RandomAccessFile(partFile, "r").use { it.readFully(hdr) }
                SbaContainerReader.readHeader(hdr).isEncrypted
            }.getOrDefault(false)
        if ((partMeta == null || !partMeta.isEncrypted) && !isEncryptedByHeader) {
            return ""
        }
        if (candidates.size > 1 && partFile != null && isEncryptedByHeader) {
            candidates.firstOrNull { SbaContainerReader.verifyPassphraseFast(partFile, it) }?.let { return it }
        }
        return candidates.first()
    }

internal suspend fun SbaLiveEngine.queryInstalledSnapshot(
        context: Context,
        pkg: String,
        userId: Int,
        backend: com.revbackup.core.privilege.DaemonBackend?
    ): SbaLiveEngine.InstalledAppSnapshot {
        val pmPi: PackageInfo? = if (userId == 0) {
            runCatching {
                val flags = PackageManager.GET_SHARED_LIBRARY_FILES
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageInfo(pkg, flags)
                }
            }.getOrNull()
        } else null

        val daemonJson = if (backend != null) {
            runCatching { RevDaemonClient.queryPackageState(context, backend, pkg, userId) }.getOrNull()
        } else null

        val ai = pmPi?.applicationInfo
        if (pmPi != null && ai != null) {
            val vc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pmPi.longVersionCode else @Suppress("DEPRECATION") pmPi.versionCode.toLong()
            val src = ai.sourceDir.orEmpty()
            val splits = ai.splitSourceDirs?.filter { it.isNotBlank() }.orEmpty()
            val hasLibs = ai.sharedLibraryFiles?.any { it.endsWith(".apk", ignoreCase = true) } == true
            return SbaLiveEngine.InstalledAppSnapshot(
                installed = true,
                hidden = false,
                isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                versionCode = vc,
                versionName = pmPi.versionName.orEmpty(),
                baseApkSize = src.takeIf { it.isNotBlank() }?.let { File(it).length() } ?: 0L,
                hasSplits = splits.isNotEmpty(),
                hasSharedLibs = hasLibs,
                sourceDir = src,
                splitSourceDirs = splits
            )
        }
        if (daemonJson != null && daemonJson.optBoolean("ok", false)) {
            val dInst = daemonJson.optBoolean("installed", false)
            val dHid = daemonJson.optBoolean("hidden", false) || (userId == 0 && dInst)
            val splitsArr = daemonJson.optJSONArray("splitSourceDirs")
            val splits = if (splitsArr != null) {
                (0 until splitsArr.length()).mapNotNull { splitsArr.optString(it).takeIf(String::isNotBlank) }
            } else emptyList()
            return SbaLiveEngine.InstalledAppSnapshot(
                installed = dInst,
                hidden = dHid,
                isSystem = daemonJson.optBoolean("isSystem", false),
                versionCode = daemonJson.optLong("versionCode", 0L),
                versionName = daemonJson.optString("versionName", ""),
                baseApkSize = daemonJson.optLong("apkSize", 0L),
                hasSplits = daemonJson.optBoolean("hasSplits", splits.isNotEmpty()),
                hasSharedLibs = daemonJson.optBoolean("hasSharedLibs", false),
                sourceDir = daemonJson.optString("sourceDir", ""),
                splitSourceDirs = splits
            )
        }
        return SbaLiveEngine.InstalledAppSnapshot(
            installed = false,
            hidden = false,
            isSystem = false,
            versionCode = 0L,
            versionName = "",
            baseApkSize = 0L,
            hasSplits = false,
            hasSharedLibs = false,
            sourceDir = "",
            splitSourceDirs = emptyList()
        )
    }

internal fun SbaLiveEngine.extractApksFromSbaFile(sbaFile: File, entryHint: String, passphrase: String?, stageDir: File): List<Pair<String, File>> {
        val extractDir = File(stageDir, "${entryHint}_${System.nanoTime()}").apply { mkdirs() }
        SbaContainerReader.streamEntry(sbaFile, entryHint, passphrase) { _, tarStream ->
            SbaTarStream.extractStreamToDirectory(tarStream, extractDir)
        }
        return extractDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) }
            .sortedBy { it.name }
            .map { it.name to it }
            .toList()
    }

internal fun SbaLiveEngine.extractLegacyZipApks(zipFile: File, stageDir: File): List<Pair<String, File>> {
        val extractDir = File(stageDir, "legacy_apk_${System.nanoTime()}").apply { mkdirs() }
        val canonRoot = extractDir.canonicalPath + File.separator
        val out = mutableListOf<Pair<String, File>>()
        java.util.zip.ZipInputStream(FileInputStream(zipFile).buffered()).use { zis ->
            val buf = ByteArray(128 * 1024)
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (!entry.isDirectory && !name.startsWith("/") && !name.contains("..") && name.endsWith(".apk", ignoreCase = true)) {
                    val dst = File(extractDir, File(name).name)
                    if (dst.canonicalPath.startsWith(canonRoot)) {
                        FileOutputStream(dst).use { fos ->
                            while (true) {
                                val n = zis.read(buf)
                                if (n <= 0) break
                                fos.write(buf, 0, n)
                            }
                            fos.flush()
                            runCatching { fos.fd.sync() }
                        }
                        out.add(dst.name to dst)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return out.sortedWith(
            compareBy<Pair<String, File>> {
                val n = it.first.lowercase()
                if (n == "base.apk" || n.startsWith("base")) 0 else 1
            }.thenBy { it.first }
        )
    }

internal fun SbaLiveEngine.resolveShizukuReadableStageParent(store: RevVaultStore, backend: com.revbackup.core.privilege.DaemonBackend?): File {
        if (backend == com.revbackup.core.privilege.DaemonBackend.SHIZUKU) {
            val root = store.backupsRoot
            if (root.exists() && root.canWrite()) return root
            Environment.getExternalStorageDirectory()?.takeIf { it.exists() && it.canWrite() }?.let { return it }
        }
        return store.context.cacheDir
    }
