package com.revbackup.app

object RevFeatureFlags {
    @Volatile var isCloudEnabled: Boolean = true
        private set
    @Volatile var channelName: String = "beta"
        private set
    @Volatile var versionName: String = "1.0"
        private set
    @Volatile var versionCode: Int = 100
        private set
    @Volatile var hasBundledRclone: Boolean = false
        private set

    val channelDisplayLabel: String
        get() = if (isCloudEnabled) "Beta · Cloud Enabled" else "Stable · Local Only"

    fun configure(
        cloudEnabled: Boolean,
        channel: String,
        versionName: String,
        versionCode: Int,
        bundledRclone: Boolean
    ) {
        isCloudEnabled = cloudEnabled
        channelName = channel
        this.versionName = versionName
        this.versionCode = versionCode
        hasBundledRclone = bundledRclone
    }
}
