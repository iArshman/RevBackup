package com.revbackup.core.daemon

import android.system.Os
import com.revbackup.core.sba.RevNativeBridge
import com.revbackup.core.security.RevSecurityGuards
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Coordinates Play Store (`com.android.vending`) UID-proxy installs via `app_process`.
 *
 * CRITICAL (Android 12-16 / Linux 5.10-6.6):
 * `/dev/binder` snapshots `filp->f_cred` inside `binder_open()` during `app_process` native
 * startup BEFORE Kotlin `main()` executes. Therefore we MUST drop groups/GID/UID to
 * `installerUid` BEFORE `execve("/system/bin/app_process")` (via [RevNativeBridge.nativeExecAppProcessAsUid],
 * with `su <uid> -c` fallback when the native library is unavailable).
 *
 * Stages APKs in `/data/local/tmp/revbackup-install-<id>/` with world-readable `0644` permissions
 * so the target installer UID can stream them cleanly, and removes the staging directory in `finally`.
 */
internal object RevDaemonInstallerProxyHelper {
    sealed class ProxyAttemptResult {
        data class Success(val message: String, val installerUid: Int) : ProxyAttemptResult()
        data class PackageInstallerFailure(val message: String) : ProxyAttemptResult()
        data class Fallback(val reason: String) : ProxyAttemptResult()
    }

    private val ZIP_FILE_REGEX = Regex("""zip file "([^"]+\.apk)"""")

    /**
     * Parses APK paths from ART's `BaseDexClassLoader.toString()` output, e.g.
     * `dalvik.system.PathClassLoader[DexPathList[[zip file "/data/app/.../base.apk"],...]]`.
     */
    internal fun extractApkPathsFromClassLoaderDump(dump: String): List<String> {
        if (dump.isBlank()) return emptyList()
        return ZIP_FILE_REGEX.findAll(dump)
            .map { it.groupValues[1].trim() }
            .filter { it.endsWith(".apk") }
            .distinct()
            .toList()
    }

    internal fun parsePmPathOutput(rawOutput: String): List<String> {
        if (rawOutput.isBlank()) return emptyList()
        return rawOutput.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.endsWith(".apk") }
            .distinct()
            .toList()
    }

    fun resolveHostClasspath(explicitClasspath: String = ""): String? {
        fun filterExistingApks(paths: Iterable<String>): String? {
            val valid = paths
                .map { it.trim() }
                .filter { it.isNotBlank() && it.endsWith(".apk") && File(it).isFile }
                .distinct()
            return valid.takeIf { it.isNotEmpty() }?.joinToString(":")
        }

        // 1. Explicit applicationInfo.sourceDir (+ splitSourceDirs) passed from RootService / ShizukuService
        if (explicitClasspath.isNotBlank()) {
            filterExistingApks(explicitClasspath.split(':'))?.let { return it }
        }

        // 2. ART BaseDexClassLoader.toString() always exposes DexPathList zip file paths
        runCatching {
            val dump = RevDaemonImpl::class.java.classLoader?.toString().orEmpty()
            filterExistingApks(extractApkPathsFromClassLoaderDump(dump))?.let { return it }
        }

        // 3. System property / CLASSPATH environment variable
        runCatching {
            val propCp = System.getProperty("java.class.path").orEmpty()
            filterExistingApks(propCp.split(':'))?.let { return it }
        }
        val envCp = System.getenv("CLASSPATH").orEmpty()
        filterExistingApks(envCp.split(':'))?.let { return it }

        // 4. PackageManager lookup for host RevBackup APK path
        runCatching {
            val res = RevDaemonSystemOps.runFixedProcess(
                listOf("pm", "path", RevSecurityGuards.SELF_PACKAGE),
                8
            )
            if (res.first == 0) {
                filterExistingApks(parsePmPathOutput(res.second))?.let { return it }
            }
        }

        // 5. Legacy JVM codeSource fallback
        runCatching {
            val codeSrc = RevDaemonImpl::class.java.protectionDomain?.codeSource?.location?.path
            if (!codeSrc.isNullOrBlank() && File(codeSrc).isFile) return codeSrc
        }

        return null
    }

    private fun shellSingleQuote(s: String): String =
        "'" + s.replace("'", "'\"'\"'") + "'"

    private fun resolveAppProcessBinary(): String {
        val candidates = listOf("/system/bin/app_process", "/system/bin/app_process64", "/system/bin/app_process32")
        return candidates.firstOrNull { File(it).canExecute() } ?: "/system/bin/app_process"
    }

    private fun buildMergedEnvArray(classpath: String): Array<String> {
        val merged = LinkedHashMap<String, String>()
        runCatching { System.getenv() }.getOrNull()?.forEach { (k, v) ->
            if (!k.isNullOrBlank() && v != null) merged[k] = v
        }
        merged["CLASSPATH"] = classpath
        merged.putIfAbsent("TMPDIR", "/data/local/tmp")
        return merged.entries.map { "${it.key}=${it.value}" }.toTypedArray()
    }

    private fun launchAppProcessAsUid(
        installerUid: Int,
        classpath: String,
        proxyArgs: List<String>,
        timeoutSec: Int
    ): Pair<Int, String> {
        val appProcessBin = resolveAppProcessBinary()
        val argv = buildList {
            add(appProcessBin)
            add("/")
            add(InstallerSourceProxy::class.java.name)
            addAll(proxyArgs)
        }

        // Primary path: native fork() -> setgroups(0) -> setresgid -> setresuid -> execve(app_process)
        // Guarantees kernel f_cred == installerUid BEFORE app_process opens /dev/binder and works
        // identically across Magisk, KernelSU, and APatch without shell quoting or su CLI quirks.
        if (RevNativeBridge.isAvailable && installerUid >= 10_000) {
            val raw = runCatching {
                RevNativeBridge.nativeExecAppProcessAsUid(
                    uid = installerUid,
                    gid = installerUid,
                    execPath = appProcessBin,
                    argv = argv.toTypedArray(),
                    envp = buildMergedEnvArray(classpath),
                    timeoutSec = timeoutSec
                )
            }.getOrNull()
            if (raw != null) {
                val nl = raw.indexOf('\n')
                val exitCode = if (nl >= 0) raw.substring(0, nl).toIntOrNull() ?: -1 else raw.trim().toIntOrNull() ?: -1
                val output = if (nl >= 0) raw.substring(nl + 1).trim() else ""
                return exitCode to output
            }
        }

        // Fallback path: `su <uid> -c ...` (also switches UID BEFORE app_process opens /dev/binder)
        val cmdLine = buildString {
            append("CLASSPATH=").append(shellSingleQuote(classpath))
            append(" TMPDIR=/data/local/tmp ")
            append(shellSingleQuote(appProcessBin))
            append(" / ")
            append(shellSingleQuote(InstallerSourceProxy::class.java.name))
            for (arg in proxyArgs) {
                append(' ').append(shellSingleQuote(arg))
            }
        }
        return RevDaemonSystemOps.runFixedProcess(
            argv = listOf("su", installerUid.toString(), "-c", cmdLine),
            timeoutSec = timeoutSec
        )
    }

    fun tryInstallAsInstallerUid(
        packageName: String,
        apkFiles: List<File>,
        installerPackage: String,
        userId: Int,
        allowDowngrade: Boolean,
        grantRuntimePermissions: Boolean,
        hostApkClasspath: String = ""
    ): ProxyAttemptResult {
        if (!RevSecurityGuards.isValidPackageName(installerPackage)) {
            return ProxyAttemptResult.Fallback("Invalid installer package")
        }
        val installerState = RevDaemonSystemOps.queryPackageState(installerPackage, userId)
        val installerInstalled = installerState.optBoolean("installed", false)
        val installerUid = installerState.optInt("uid", -1)
        if (!installerInstalled || installerUid < 10_000) {
            return ProxyAttemptResult.Fallback(
                "$installerPackage is not installed for user $userId (uid=$installerUid); falling back to standard installer"
            )
        }
        val classpath = resolveHostClasspath(hostApkClasspath)
            ?: return ProxyAttemptResult.Fallback("Could not resolve host APK classpath for installer proxy")

        val stageDir = File("/data/local/tmp/revbackup-install-${System.nanoTime()}")
        try {
            if (!stageDir.mkdirs()) {
                return ProxyAttemptResult.Fallback("Could not create installer proxy staging directory")
            }
            runCatching { Os.chmod(stageDir.absolutePath, 0b111_101_101) } // 0755

            val stagedPaths = ArrayList<String>(apkFiles.size)
            for ((idx, src) in apkFiles.withIndex()) {
                val safeName = src.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .ifBlank { if (idx == 0) "base.apk" else "split_$idx.apk" }
                val dst = File(stageDir, safeName)
                FileInputStream(src).use { inp ->
                    FileOutputStream(dst).use { out ->
                        inp.copyTo(out, 256 * 1024)
                        out.flush()
                    }
                }
                if (dst.length() != src.length() || dst.length() <= 0L) {
                    return ProxyAttemptResult.Fallback("Staged APK size mismatch for ${src.name}")
                }
                runCatching { Os.chmod(dst.absolutePath, 0b110_100_100) } // 0644
                stagedPaths.add(dst.absolutePath)
            }

            val proxyArgs = buildList {
                add(packageName)
                add(installerPackage)
                add(installerUid.toString())
                add(userId.toString())
                add(allowDowngrade.toString())
                add(grantRuntimePermissions.toString())
                addAll(stagedPaths)
            }
            val (exitCode, output) = RevDaemonSystemOps.withInstallVerifierGuard {
                launchAppProcessAsUid(
                    installerUid = installerUid,
                    classpath = classpath,
                    proxyArgs = proxyArgs,
                    timeoutSec = 200
                )
            }
            val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val okLine = lines.lastOrNull { it == InstallerSourceProxy.TOKEN_OK }
            if (exitCode == 0 && okLine != null) {
                return ProxyAttemptResult.Success(
                    message = "Installed $packageName via $installerPackage proxy (uid $installerUid, user $userId)",
                    installerUid = installerUid
                )
            }
            val piErrLine = lines.lastOrNull { it.startsWith(InstallerSourceProxy.TOKEN_PI_ERR) }
            if (piErrLine != null) {
                return ProxyAttemptResult.PackageInstallerFailure(
                    piErrLine.removePrefix(InstallerSourceProxy.TOKEN_PI_ERR).trim()
                        .ifBlank { "PackageInstaller rejected proxy install" }
                )
            }
            val envErrLine = lines.lastOrNull { it.startsWith(InstallerSourceProxy.TOKEN_ENV_ERR) }
            val reason = envErrLine?.removePrefix(InstallerSourceProxy.TOKEN_ENV_ERR)?.trim()
                ?: output.takeLast(240).ifBlank { "exit $exitCode" }
            return ProxyAttemptResult.Fallback("Installer proxy failed ($reason); falling back")
        } catch (t: Throwable) {
            return ProxyAttemptResult.Fallback("Installer proxy error (${t.javaClass.simpleName}: ${t.message}); falling back")
        } finally {
            runCatching { stageDir.deleteRecursively() }
        }
    }
}
