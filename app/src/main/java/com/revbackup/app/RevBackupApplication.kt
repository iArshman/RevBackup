package com.revbackup.app

import android.app.Application
import android.os.Build
import android.util.Log
import com.topjohnwu.superuser.Shell
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@HiltAndroidApp
class RevBackupApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        RevFeatureFlags.configure(
            cloudEnabled = BuildConfig.ENABLE_CLOUD,
            channel = BuildConfig.RELEASE_CHANNEL,
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            bundledRclone = BuildConfig.BUNDLED_RCLONE
        )
        RevPlatformBridge.registerPinShortcutHandler { context, shortcutId, shortLabel, kind, targetId ->
            ShortcutsActivity.requestPinShortcut(
                context = context,
                shortcutId = shortcutId,
                shortLabel = shortLabel,
                kind = kind,
                targetId = targetId
            )
        }
        installCrashRecorderIfNeeded()
    }

    private fun installCrashRecorderIfNeeded() {
        if (!crashHandlerInstalled.compareAndSet(false, true)) return
        val appCtx = applicationContext
        val crashFile = File(appCtx.filesDir, CRASH_FILE_NAME)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val version = runCatching {
                    appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).versionName
                }.getOrNull() ?: "unknown"
                crashFile.writeText(
                    "RevBackup $version Android ${Build.VERSION.SDK_INT} " +
                        "${Build.MANUFACTURER} ${Build.MODEL}\n" +
                        "thread=${thread.name}\n" +
                        Log.getStackTraceString(throwable)
                )
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        const val CRASH_FILE_NAME = "last_crash.txt"
        private val crashHandlerInstalled = AtomicBoolean(false)

        init {
            runCatching {
                Shell.enableVerboseLogging = false
                Shell.setDefaultBuilder(
                    Shell.Builder.create()
                        .setFlags(Shell.FLAG_MOUNT_MASTER)
                        .setTimeout(15)
                )
            }
        }
    }
}
