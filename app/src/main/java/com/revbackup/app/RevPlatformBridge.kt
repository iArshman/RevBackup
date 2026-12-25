package com.revbackup.app

import android.app.AlarmManager
import android.content.Context
import android.os.Build

object RevPlatformBridge {
    const val KIND_SCHEDULE = "schedule"
    const val KIND_APP_CONFIG = "app_config"
    const val KIND_QUICK_ACTION = "quick_action"
    const val KIND_MESSAGES_BACKUP = "messages_backup"

    @Volatile
    private var pinShortcutHandler: ((Context, String, String, String, String) -> Boolean)? = null

    fun registerPinShortcutHandler(
        handler: (context: Context, shortcutId: String, shortLabel: String, kind: String, targetId: String) -> Boolean
    ) {
        pinShortcutHandler = handler
    }

    fun requestPinShortcut(
        context: Context,
        shortcutId: String,
        shortLabel: String,
        kind: String,
        targetId: String
    ): Boolean = pinShortcutHandler?.invoke(context, shortcutId, shortLabel, kind, targetId) ?: false

    fun canScheduleExactAlarms(context: Context): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.canScheduleExactAlarms() else true
    }
}
