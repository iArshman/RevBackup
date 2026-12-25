package com.revbackup.core.installer

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.OpenableColumns
import com.revbackup.core.daemon.RevDaemonClient
import com.revbackup.core.model.RootBackend
import com.revbackup.core.privilege.PrivilegeAccessPreference
import com.revbackup.core.privilege.PrivilegeManager
import com.revbackup.core.privilege.RootShell
import com.revbackup.core.privilege.SecurityValidators
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Universal APK & Split-Bundle Installer supporting:
 * - Single .apk
 * - Split bundles: .apks, .apkm, .xapk (ZIP containers with base/split APKs + optional Android/obb data)
 */
class ApkBundleImporter(
    private val context: Context,
    private val installer: LocalPackageInstaller
) {
    data class ParsedBundle(
        val displayName: String,
        val packageName: String,
        val apkFiles: List<File>,
        val obbFiles: List<Pair<String, File>>,
        val stageDir: File
    )

    suspend fun installFromUri(
        uri: Uri,
        onProgress: (percent: Int, phase: String, item: String) -> Unit = { _, _, _ -> }
    ): Result<String> = withContext(Dispatchers.IO) {
        val stageRoot = context.externalCacheDir ?: context.cacheDir
        val stageDir = File(stageRoot, "apk_bundle_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val fileName = sanitizeImportedFileName(resolveDisplayName(uri))
            onProgress(10, "reading", fileName)
            val stagedFile = SecurityValidators.requirePathUnderTarget(stageDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stagedFile).use { output ->
                    input.copyTo(output, 64 * 1024)
                }
            } ?: error("Cannot open selected APK / bundle file.")

            installStagedFile(stagedFile, fileName, stageDir, onProgress).getOrThrow().let {
                Result.success(it)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            stageDir.deleteRecursively()
        }
    }

    suspend fun installFromFiles(
        packageNameHint: String,
        apkFiles: List<File>,
        obbSourceDir: File? = null,
        onProgress: (percent: Int, phase: String, item: String) -> Unit = { _, _, _ -> }
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val validApks = apkFiles.filter { it.exists() && it.isFile && it.name.endsWith(".apk", ignoreCase = true) }
            if (validApks.isEmpty()) error("No APK files found to install.")
            val detectedPkg = packageNameHint.ifBlank { resolveApkPackageName(validApks) }.ifBlank { "com.imported.app" }

            onProgress(40, "installing", detectedPkg)
            val installMsg = installApksPreferSilent(detectedPkg, validApks, onProgress).getOrThrow()

            var obbRestored = 0
            if (obbSourceDir != null && obbSourceDir.exists() && isValidObbPackage(detectedPkg)) {
                val targetObb = File(Environment.getExternalStorageDirectory(), "Android/obb/$detectedPkg")
                runCatching {
                    targetObb.mkdirs()
                    obbSourceDir.walkTopDown().filter { it.isFile }.forEach { f ->
                        val rel = f.relativeTo(obbSourceDir).path
                        val dest = SecurityValidators.requirePathUnderTarget(targetObb, rel)
                        dest.parentFile?.mkdirs()
                        f.copyTo(dest, overwrite = true)
                        obbRestored++
                    }
                }
            }
            if (obbRestored > 0) "$installMsg · Copied $obbRestored OBB file(s)" else installMsg
        }
    }

    private suspend fun installStagedFile(
        stagedFile: File,
        fileName: String,
        stageDir: File,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<String> = runCatching {
        val lower = fileName.lowercase()
        if (lower.endsWith(".apk")) {
            val pkg = resolveApkPackageName(listOf(stagedFile)).ifBlank {
                stagedFile.nameWithoutExtension
            }
            onProgress(35, "installing", pkg)
            return@runCatching installApksPreferSilent(pkg, listOf(stagedFile), onProgress).getOrThrow()
        }

        if (lower.endsWith(".apks") || lower.endsWith(".apkm") || lower.endsWith(".xapk") || lower.endsWith(".zip")) {
            onProgress(20, "extracting", fileName)
            val extractDir = File(stageDir, "unpacked").apply { mkdirs() }
            val apkFiles = mutableListOf<File>()
            val obbFiles = mutableListOf<File>()

            ZipInputStream(BufferedInputStream(stagedFile.inputStream())).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val safeRel = if (entry.isDirectory) null else SecurityValidators.sanitizeArchiveEntry(entry.name)
                    if (safeRel != null) {
                        val out = runCatching {
                            SecurityValidators.requirePathUnderTarget(extractDir, safeRel)
                        }.getOrNull()
                        if (out != null) {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { zis.copyTo(it, 64 * 1024) }
                            when {
                                out.name.endsWith(".apk", ignoreCase = true) -> apkFiles.add(out)
                                out.name.endsWith(".obb", ignoreCase = true) -> obbFiles.add(out)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            if (apkFiles.isEmpty()) {
                error("No installable .apk payloads found inside '$fileName'.")
            }

            // Sort base.apk first for clean multi-APK session staging
            val orderedApks = apkFiles.sortedWith(
                compareByDescending<File> { it.name.equals("base.apk", ignoreCase = true) }
                    .thenBy { it.name.lowercase() }
            )
            val pkg = resolveApkPackageName(orderedApks)
                .ifBlank { fileName.substringBeforeLast('.') }

            onProgress(45, "staging", "${orderedApks.size} APK split(s)")
            val installMsg = installApksPreferSilent(pkg, orderedApks, onProgress).getOrThrow()

            var obbCopied = 0
            if (obbFiles.isNotEmpty() && isValidObbPackage(pkg)) {
                val obbTargetDir = File(Environment.getExternalStorageDirectory(), "Android/obb/$pkg")
                runCatching {
                    obbTargetDir.mkdirs()
                    obbFiles.forEach { obb ->
                        val dest = SecurityValidators.requirePathUnderTarget(obbTargetDir, obb.name)
                        obb.copyTo(dest, overwrite = true)
                        obbCopied++
                    }
                }
            }
            return@runCatching if (obbCopied > 0) "$installMsg (+$obbCopied OBB)" else installMsg
        }

        error("Unsupported file format '$fileName'. Choose .apk, .apks, .apkm, or .xapk.")
    }

    private fun resolveApkPackageName(apks: List<File>): String {
        val pm = context.packageManager
        val prioritized = apks.sortedByDescending { it.name.equals("base.apk", ignoreCase = true) }
        for (apk in prioritized) {
            val info = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(apk.absolutePath, 0)
                }
            }.getOrNull()
            if (info != null && info.packageName.isNotBlank()) {
                return info.packageName
            }
        }
        return ""
    }

    private suspend fun installApksPreferSilent(
        packageName: String,
        apkFiles: List<File>,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val userId = Process.myUid() / 100000
        val paths = apkFiles.map { it.absolutePath }
        // An APK is a zip: reject empty / non-zip files up front with a clear message instead of a vague parser error.
        apkFiles.firstOrNull { f ->
            val head = ByteArray(4)
            val read = runCatching { f.inputStream().use { it.read(head) } }.getOrDefault(-1)
            read < 4 || head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()
        }?.let { bad ->
            return@withContext Result.failure(
                IllegalStateException("${bad.name} is not a valid APK (not a zip file, ${bad.length()} bytes)")
            )
        }
        // Any failure of the silent (privileged) path falls back to the normal system installer prompt,
        // exactly like before; only if that also fails is an error reported.
        var silentError: String? = null
        val state = runCatching {
            PrivilegeManager.resolveState(context, forceRefresh = false, verifyDaemonPing = true)
        }.getOrNull()
        val backend = state?.activeDaemonBackend
            ?: runCatching { PrivilegeManager.resolveDaemonBackend(context) }.getOrNull()

        if (backend != null) {
            onProgress(60, "installing", "$packageName (silent)")
            val dRes = runCatching {
                RevDaemonClient.installApks(
                    context = context,
                    backend = backend,
                    packageName = packageName,
                    apkPaths = paths,
                    installerPackage = context.packageName,
                    userId = userId,
                    allowDowngrade = false,
                    grantRuntimePermissions = false
                )
            }.getOrNull()

            if (dRes != null) {
                if (dRes.optBoolean("ok", false)) {
                    val msg = dRes.optString("message").ifBlank { "Installed $packageName silently" }
                    return@withContext Result.success(msg)
                }
                val code = dRes.optString("code")
                val errMsg = dRes.optString("message").ifBlank { "Silent install failed ($code)" }
                val isTransportFailure = code.isBlank() ||
                    code in setOf(
                        "ERR_DAEMON_UNAVAILABLE",
                        "ERR_DAEMON_BIND_FAILED",
                        "ERR_DAEMON_BIND_TIMEOUT",
                        "ERR_DAEMON_DEAD",
                        "ERR_DAEMON_REMOTE",
                        "ERR_DAEMON_JSON",
                        "ERR_BINDER_PAYLOAD_TOO_LARGE",
                        "ERR_IPC",
                        "ERR_BIND",
                        "ERR_TIMEOUT"
                    )
                if (!isTransportFailure) {
                    silentError = errMsg
                }
            }
        }

        // Direct silent root `pm install` fallback if daemon binder IPC was unavailable
        val canTryRootShell = state?.preferredMode != PrivilegeAccessPreference.LOCAL &&
            (backend == com.revbackup.core.privilege.DaemonBackend.ROOT ||
                runCatching { RootShell.probeRootBackend() }.getOrDefault(RootBackend.NONE) != RootBackend.NONE)
        if (canTryRootShell && silentError == null) {
            onProgress(70, "installing", "$packageName (root pm)")
            val pmRes = installApksViaRootPm(apkFiles, userId, context.packageName)
            if (pmRes.isSuccess) {
                return@withContext Result.success("Installed $packageName silently (root)")
            }
            val pmErr = pmRes.exceptionOrNull()?.message.orEmpty()
            if (pmErr.contains("Failure [", ignoreCase = true) || pmErr.contains("INSTALL_FAILED", ignoreCase = true)) {
                silentError = pmErr
            }
        }

        // System installer (the confirmation popup): used when no privileged backend exists or the silent install failed.
        if (silentError != null) {
            onProgress(75, "installing", "$packageName (system installer)")
        }
        val promptResult = installer.installApks(packageName, apkFiles, onProgress)
        if (promptResult.isFailure && silentError != null) {
            val promptMsg = promptResult.exceptionOrNull()?.message.orEmpty()
            return@withContext Result.failure(
                IllegalStateException("$promptMsg (silent install: $silentError)")
            )
        }
        promptResult
    }

    private suspend fun installApksViaRootPm(
        apkFiles: List<File>,
        userId: Int,
        installerPackage: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val safeInstaller = RootShell.shellSingleQuote(installerPackage)
            if (apkFiles.size == 1) {
                val apkPath = RootShell.shellSingleQuote(apkFiles.first().absolutePath)
                val res = RootShell.execRoot(
                    "pm install -r --user $userId -i $safeInstaller $apkPath",
                    timeoutSec = 180
                )
                val out = (res.stdout + "\n" + res.stderr).trim()
                if (!res.ok || !out.contains("Success", ignoreCase = true)) {
                    error(out.ifBlank { "Root pm install failed (exit ${res.exitCode})" })
                }
                return@runCatching
            }

            val totalBytes = apkFiles.sumOf { it.length() }
            val createRes = RootShell.execRoot(
                "pm install-create -r --user $userId -i $safeInstaller -S $totalBytes",
                timeoutSec = 60
            )
            val createOut = (createRes.stdout + "\n" + createRes.stderr).trim()
            val sid = Regex("\\[(\\d+)]").find(createOut)?.groupValues?.getOrNull(1)
                ?: error(createOut.ifBlank { "pm install-create failed" })

            try {
                apkFiles.forEachIndexed { idx, file ->
                    val qPath = RootShell.shellSingleQuote(file.absolutePath)
                    val writeRes = RootShell.execRoot(
                        "pm install-write -S ${file.length()} $sid split_$idx.apk $qPath",
                        timeoutSec = 120
                    )
                    if (!writeRes.ok || !writeRes.stdout.contains("Success", ignoreCase = true)) {
                        val wOut = (writeRes.stdout + "\n" + writeRes.stderr).trim()
                        error(wOut.ifBlank { "pm install-write failed for ${file.name}" })
                    }
                }
                val commitRes = RootShell.execRoot("pm install-commit $sid", timeoutSec = 180)
                val cOut = (commitRes.stdout + "\n" + commitRes.stderr).trim()
                if (!commitRes.ok || !cOut.contains("Success", ignoreCase = true)) {
                    error(cOut.ifBlank { "pm install-commit failed" })
                }
            } catch (t: Throwable) {
                runCatching { RootShell.execRoot("pm install-abandon $sid", timeoutSec = 15) }
                throw t
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')
    }.getOrNull()

    companion object {
        fun sanitizeImportedFileName(raw: String?): String {
            val trimmed = raw?.replace('\u0000', ' ')?.trim().orEmpty()
            val base = trimmed.replace('\\', '/').substringAfterLast('/').trim()
            val sanitized = base.replace(Regex("[^A-Za-z0-9._-]"), "_")
            if (sanitized.isBlank() ||
                sanitized == "." ||
                sanitized == ".." ||
                sanitized.contains("..") ||
                sanitized.startsWith('.')
            ) {
                return "package.apk"
            }
            return sanitized
        }

        fun isValidObbPackage(pkg: String): Boolean =
            SecurityValidators.isValidPackageName(pkg.trim())
    }
}
