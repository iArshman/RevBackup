package com.revbackup.core.store

import android.content.Context
import java.io.File

/**
 * Keeps a copy of RevBackup's own APK inside the backup folder, so it can be installed on a new
 * phone straight from the copied folder.
 */
object SelfApkExporter {
    const val DIR_NAME = "revbackup_apk"

    @Synchronized
    fun export(context: Context, backupsRoot: File) {
        if (!backupsRoot.isDirectory || !backupsRoot.canWrite()) return
        val info = context.applicationInfo
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
        val dir = File(backupsRoot, DIR_NAME)
        if (!dir.isDirectory && !dir.mkdirs()) return

        val sources = buildList {
            add(File(info.sourceDir) to "RevBackup-v$version.apk")
            info.splitSourceDirs.orEmpty().forEach { path ->
                val split = File(path)
                add(split to "RevBackup-v$version-${split.name}")
            }
        }
        for ((source, name) in sources) {
            val target = File(dir, name)
            if (target.length() == source.length() && target.lastModified() >= source.lastModified()) continue
            val tmp = File(dir, "$name.tmp")
            source.copyTo(tmp, overwrite = true)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
        val keep = sources.map { it.second }.toSet()
        dir.listFiles()?.filter { it.isFile && it.name.startsWith("RevBackup-") && it.name !in keep }
            ?.forEach { it.delete() }
    }
}
