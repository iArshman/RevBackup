package com.revbackup.core.store

import android.content.Context
import android.os.UserManager
import com.revbackup.core.model.BackupRecord

/** Limits app backups to one Android user; user 0 also keeps backups of users that no longer exist here. */
object BackupUserFilter {
    fun filter(context: Context, all: List<BackupRecord>, userId: Int): List<BackupRecord> {
        val profileIds = runCatching {
            val um = context.getSystemService(Context.USER_SERVICE) as UserManager
            um.userProfiles.map { it.hashCode() }.toSet() // UserHandle.hashCode() is the user id
        }.getOrDefault(emptySet())
        return all.filter { it.userId == userId || (userId == 0 && it.userId !in profileIds) }
    }
}
