# From database
-keep class com.revbackup.core.index.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }

# From privilege
-keep class com.revbackup.core.privilege.** { *; }
-keep class com.revbackup.core.security.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class com.topjohnwu.superuser.** { *; }

# From archive
-keep class com.github.luben.zstd.** { *; }

# From daemon
-keep class com.revbackup.core.ipc.** { *; }
-keep class com.revbackup.core.daemon.RevRootService { *; }
-keep class com.revbackup.core.daemon.RevShizukuService { *; }
-keep class com.revbackup.core.daemon.InstallerSourceProxy { public static void main(java.lang.String[]); *; }

# From coordinator
-keep class org.drinkless.tdlib.** { *; }
-keepclassmembers class org.drinkless.tdlib.** { *; }
