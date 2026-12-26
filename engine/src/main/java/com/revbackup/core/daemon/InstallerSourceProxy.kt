package com.revbackup.core.daemon

import android.content.pm.PackageManager
import android.os.Build
import android.os.Looper
import android.system.Os
import com.revbackup.core.security.RevSecurityGuards
import java.io.File
import kotlin.system.exitProcess

/**
 * Pure verification helper for Android install source attribution (`InstallSourceInfo` on API 30+,
 * legacy `getInstallerPackageName` on older versions).
 */
object InstallSourceVerifier {
    const val PLAY_STORE_PACKAGE = "com.android.vending"

    fun evaluateSourceMatch(
        expectedInstaller: String,
        initiatingPackage: String?,
        installingPackage: String?,
        legacyInstaller: String?
    ): String? {
        if (expectedInstaller.isBlank()) return null
        val mismatches = buildList {
            if (!initiatingPackage.isNullOrBlank() && initiatingPackage != expectedInstaller) {
                add("initiating=$initiatingPackage")
            }
            if (!installingPackage.isNullOrBlank() && installingPackage != expectedInstaller) {
                add("installing=$installingPackage")
            }
            if (initiatingPackage.isNullOrBlank() && installingPackage.isNullOrBlank() && legacyInstaller != expectedInstaller) {
                add("installer=${legacyInstaller ?: "null"}")
            }
        }
        return if (mismatches.isEmpty()) null
        else "Install source mismatch (expected $expectedInstaller; actual ${mismatches.joinToString(", ")})"
    }

    @Suppress("DEPRECATION")
    fun verifyInstalledSource(
        pm: PackageManager,
        packageName: String,
        expectedInstaller: String
    ): String? {
        if (expectedInstaller.isBlank() || !RevSecurityGuards.isValidPackageName(packageName)) return null
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val info = pm.getInstallSourceInfo(packageName)
                val legacy = runCatching { pm.getInstallerPackageName(packageName) }.getOrNull()
                evaluateSourceMatch(
                    expectedInstaller = expectedInstaller,
                    initiatingPackage = info.initiatingPackageName,
                    installingPackage = info.installingPackageName,
                    legacyInstaller = legacy
                )
            } else {
                val legacy = pm.getInstallerPackageName(packageName)
                evaluateSourceMatch(
                    expectedInstaller = expectedInstaller,
                    initiatingPackage = null,
                    installingPackage = null,
                    legacyInstaller = legacy
                )
            }
        }.getOrNull()
    }
}

/**
 * Standalone `app_process` entry point executed by the root daemon to commit a
 * `PackageInstaller.Session` under the target installer's UID (e.g. `com.android.vending`).
 *
 * Output protocol (last matching line on stdout):
 * - `REVPROXY_OK` — session committed with `STATUS_SUCCESS`
 * - `REVPROXY_PI_ERR:<message>` — genuine PackageInstaller failure (do not blindly retry proxy)
 * - `REVPROXY_ENV_ERR:<message>` — UID drop / Binder / environment failure (caller should fall back)
 */
object InstallerSourceProxy {
    const val TOKEN_OK = "REVPROXY_OK"
    const val TOKEN_PI_ERR = "REVPROXY_PI_ERR:"
    const val TOKEN_ENV_ERR = "REVPROXY_ENV_ERR:"

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.size < 6) {
            println("${TOKEN_ENV_ERR}Invalid proxy arguments")
            exitProcess(2)
        }
        val targetPkg = args[0].trim()
        val installerPkg = args[1].trim()
        val installerUid = args[2].toIntOrNull() ?: -1
        val userId = args[3].toIntOrNull() ?: 0
        val allowDowngrade = args[4].toBooleanStrictOrNull() ?: false
        val grantPerms = args[5].toBooleanStrictOrNull() ?: false
        val apkFiles = args.drop(6).map { File(it) }

        if (installerUid <= 0 ||
            !RevSecurityGuards.isValidPackageName(installerPkg) ||
            (targetPkg.isNotBlank() && !RevSecurityGuards.isValidPackageName(targetPkg)) ||
            userId < 0 || userId > 9999 ||
            apkFiles.isEmpty()
        ) {
            println("${TOKEN_ENV_ERR}Invalid proxy parameters")
            exitProcess(2)
        }

        val currentUid = android.os.Process.myUid()
        if (currentUid == 0) {
            try {
                // Legacy fallback only: normally RevDaemonInstallerProxyHelper already dropped UID
                // BEFORE execve("/system/bin/app_process") so /dev/binder opens with installerUid.
                Os.setgid(installerUid)
                Os.setuid(installerUid)
            } catch (t: Throwable) {
                println("${TOKEN_ENV_ERR}setuid($installerUid) failed: ${t.message}")
                exitProcess(2)
            }
        }
        val effectiveUid = android.os.Process.myUid()
        if (effectiveUid != installerUid) {
            println("${TOKEN_ENV_ERR}UID mismatch (actual=$effectiveUid, expected=$installerUid)")
            exitProcess(2)
        }

        try {
            if (Looper.getMainLooper() == null) {
                @Suppress("DEPRECATION")
                Looper.prepareMainLooper()
            }
        } catch (_: Throwable) {
        }

        val diag = StringBuilder()
        val res = runCatching {
            RevDaemonBinderFastOps.installApksViaBinderFast(
                packageName = targetPkg,
                apkFiles = apkFiles,
                installerPackage = installerPkg,
                userId = userId,
                allowDowngrade = allowDowngrade,
                grantRuntimePermissions = grantPerms,
                strictInstallerCaller = true,
                diagnosticOut = diag
            )
        }.getOrElse { err ->
            println("${TOKEN_ENV_ERR}${err.javaClass.simpleName}: ${err.message}")
            exitProcess(2)
        }

        when {
            res == null -> {
                val detail = diag.toString().replace('\n', ' ').trim()
                    .ifBlank { "PackageInstaller session unavailable under uid $effectiveUid" }
                println("${TOKEN_ENV_ERR}$detail")
                exitProcess(2)
            }
            res.first -> {
                println(TOKEN_OK)
                exitProcess(0)
            }
            else -> {
                println("${TOKEN_PI_ERR}${res.second.replace('\n', ' ').trim()}")
                exitProcess(3)
            }
        }
    }
}
