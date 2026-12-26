package com.revbackup.core.daemon

import android.content.Intent
import android.os.IBinder
import com.topjohnwu.superuser.ipc.RootService

/**
 * Persistent libsu RootService hosting RevDaemonImpl inside uid 0,
 * locked strictly to the calling RevBackup app UID.
 */
class RevRootService : RootService() {
    override fun onBind(intent: Intent): IBinder {
        val appUid = runCatching { applicationInfo.uid }.getOrDefault(-1)
            .takeIf { it > 0 }
            ?: RevDaemonImpl.resolveRevBackupUidFromPackagesList()
        val hostClasspath = runCatching {
            buildList {
                applicationInfo.sourceDir?.takeIf { it.isNotBlank() }?.let(::add)
                applicationInfo.splitSourceDirs?.forEach { p ->
                    if (!p.isNullOrBlank()) add(p)
                }
            }.joinToString(":")
        }.getOrDefault("")
        return RevDaemonImpl("root", appUid, hostClasspath)
    }
}
