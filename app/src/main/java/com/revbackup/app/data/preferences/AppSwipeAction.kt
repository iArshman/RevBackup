package com.revbackup.app.data.preferences

enum class AppSwipeAction(val label: String) {
    NONE("None"),
    LAUNCH("Launch"),
    ENABLE_DISABLE("Enable/Disable apps"),
    UNINSTALL("Uninstall"),
    FORCE_STOP("Force stop"),
    PLAY_STORE("Play store"),
    CLEAR_DATA("Clear data"),
    APP_INFO("App info"),
    SHARE_APK("Share APK"),
    BACKUP("Backup"),
    RESTORE("Restore"),
    LABELS("Labels"),
    FAVORITE("Favorite"),
    DETAILS("Details");

    companion object {
        fun fromNameOrDefault(name: String, fallback: AppSwipeAction): AppSwipeAction =
            entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) } ?: fallback
    }
}
