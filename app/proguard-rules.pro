# RevBackup R8 / ProGuard keep rules

# Keep line numbers for crash diagnostics
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Keep Kotlin metadata and Compose/Room annotations
-keep class kotlin.Metadata { *; }
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Shizuku binder API & provider
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }

# libsu root shell & IPC service
-keep class com.topjohnwu.superuser.** { *; }

# Zstandard & TDLib MTProto JNI native bridges
-keep class com.github.luben.zstd.** { *; }
-keep class org.drinkless.tdlib.** { *; }
-keepclassmembers class org.drinkless.tdlib.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Android manifest components, WorkManager workers, & custom tabs
-keep class com.revbackup.app.service.** { *; }
-keep class * extends androidx.work.ListenableWorker { *; }
-keep class * extends androidx.work.WorkerParameters { *; }
-keep class androidx.browser.customtabs.** { *; }

# Room database & DAOs
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }

# RevCore daemon, AIDL IPC, & crypto models
-keep class com.revbackup.core.** { *; }

# Data models & preferences serialization
-keep class com.revbackup.app.data.model.** { *; }
-keep class com.revbackup.app.data.privilege.** { *; }
-keep class com.revbackup.app.ui.viewmodel.** { *; }

# Ignore missing optional refs from transitive deps
-dontwarn org.jetbrains.annotations.**
-dontwarn javax.annotation.**
-dontwarn sun.misc.Unsafe
-dontwarn java.lang.invoke.StringConcatFactory
