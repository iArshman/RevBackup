package com.revbackup.core.installer

import java.io.File
import java.util.zip.ZipFile

/**
 * Pure helper utilities for split APK resilience and ABI diagnostics during restore.
 */
object ApkRestoreDiagnostics {
    private val SPLIT_TOKEN_REGEX = Regex("([A-Za-z0-9._-]+\\.apk)", RegexOption.IGNORE_CASE)

    /**
     * Filters out split APKs whose archive `versionCode` is readable, positive, and differs from
     * [baseVersionCode]. Returns `(keptSplits, warningMessages)`.
     */
    fun filterMismatchedVersionSplits(
        baseVersionCode: Long,
        splitEntries: List<Pair<String, File>>,
        readVersionCode: (File) -> Long?
    ): Pair<List<Pair<String, File>>, List<String>> {
        if (baseVersionCode <= 0L || splitEntries.isEmpty()) {
            return splitEntries to emptyList()
        }
        val kept = mutableListOf<Pair<String, File>>()
        val warnings = mutableListOf<String>()
        for (entry in splitEntries) {
            val vc = runCatching { readVersionCode(entry.second) }.getOrNull()
            if (vc != null && vc > 0L && vc != baseVersionCode) {
                warnings.add("Excluded split ${entry.first}: versionCode $vc != base $baseVersionCode")
            } else {
                kept.add(entry)
            }
        }
        return kept to warnings
    }

    /**
     * Attempts to identify a specific failing non-base split APK mentioned in a PackageInstaller
     * error message (e.g. `INSTALL_FAILED_INVALID_APK` / `INSTALL_PARSE_FAILED` naming `split_config.en.apk`).
     */
    fun extractFailingSplitName(
        errorMessage: String,
        stagedSplitNames: List<String>
    ): String? {
        if (errorMessage.isBlank() || stagedSplitNames.isEmpty()) return null
        val lowerToOriginal = stagedSplitNames
            .filter { !it.equals("base.apk", ignoreCase = true) }
            .associateBy { it.lowercase() }
        if (lowerToOriginal.isEmpty()) return null
        val lowerErr = errorMessage.lowercase()

        // 1. Direct filename token match
        for (match in SPLIT_TOKEN_REGEX.findAll(errorMessage)) {
            val candidate = match.groupValues[1].lowercase()
            lowerToOriginal[candidate]?.let { return it }
        }
        // 2. Substring match on split base name without extension (e.g. "split_config.arm64_v8a")
        for ((lowerName, origName) in lowerToOriginal) {
            val stem = lowerName.removeSuffix(".apk")
            if (stem.length >= 6 && lowerErr.contains(stem)) {
                return origName
            }
        }
        return null
    }

    /**
     * Lists distinct native ABI directories present under `lib/<abi>/` inside an APK zip.
     */
    fun extractAbisFromApk(apkFile: File): List<String> {
        if (!apkFile.isFile) return emptyList()
        return runCatching {
            ZipFile(apkFile).use { zip ->
                val abis = sortedSetOf<String>()
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name
                    if (name.startsWith("lib/")) {
                        val parts = name.split('/')
                        if (parts.size >= 3 && parts[1].isNotBlank()) {
                            abis.add(parts[1])
                        }
                    }
                }
                abis.toList()
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Builds an ABI mismatch diagnostic comparing all APKs' `lib/<abi>/` entries against [supportedAbis].
     */
    fun formatAbiMismatchDetail(apkFiles: List<File>, supportedAbis: List<String>): String? {
        val apkAbis = apkFiles.flatMap { extractAbisFromApk(it) }.distinct().sorted()
        if (apkAbis.isEmpty() || supportedAbis.isEmpty()) return null
        return "APK ABIs: [${apkAbis.joinToString(", ")}] vs device ABIs: [${supportedAbis.joinToString(", ")}]"
    }
}
