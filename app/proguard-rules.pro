# Preserve Shizuku AIDL stubs, proxies, and Binder provider across R8 shrinking
-keep class moe.shizuku.** { *; }
-keep class rikka.shizuku.** { *; }
-dontwarn moe.shizuku.**
-dontwarn rikka.shizuku.**
-dontwarn android.app.IActivityManager**
-dontwarn android.content.pm.IPackageManager**
-dontwarn hidden.**

# Keep launcher Activities
-keep class com.btmy.wifi7hotspot.ComposeMainActivity { *; }
-keep class com.btmy.wifi7hotspot.MainActivity { *; }

# Keep readable stack traces without retaining unused classes
-keepattributes SourceFile,LineNumberTable
