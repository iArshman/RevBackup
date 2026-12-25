-keep class com.revbackup.core.crypto.** { *; }
-keep class com.revbackup.core.sba.RevNativeBridge { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
