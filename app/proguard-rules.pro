# Project-specific R8/ProGuard rules for MedLog Android app
# These supplement the consumer rules bundled with each library's AAR.

# ── Keep line numbers for crash stack traces ──────────────────────────────────
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ── Annotations (required by many frameworks) ─────────────────────────────────
-keepattributes *Annotation*
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# ── Room: preserve entity field names (used as SQLite column names) ────────────
# Room's consumer rules handle DAOs/generated code, but entity fields without
# explicit @ColumnInfo(name=...) must be preserved to match generated SQL.
-keepclassmembers @androidx.room.Entity class * {
    <fields>;
}
-keepclassmembers @androidx.room.Embedded class * {
    <fields>;
}

# ── kotlinx.serialization (Navigation type-safe routes) ──────────────────────
# The Kotlin Serialization plugin adds its own consumer rules for @Serializable,
# but explicitly keeping them here documents intent and provides a safety net.
-keep @kotlinx.serialization.Serializable class * { *; }
-keepclassmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class kotlinx.serialization.json.** { *; }

# ── Hilt / Dagger: entry points must be kept ─────────────────────────────────
-keep @dagger.hilt.android.AndroidEntryPoint class * { *; }
-keep @dagger.hilt.android.HiltAndroidApp class * { *; }
-keep @javax.inject.Singleton class * { *; }

# ── WorkManager: Worker subclasses need public constructor ────────────────────
-keep class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# ── Glance AppWidget: widget receivers and widgets must be found by the system ─
-keep class * extends androidx.glance.appwidget.GlanceAppWidget { *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver { *; }
-keep class * extends android.appwidget.AppWidgetProvider { *; }

# ── BroadcastReceivers used for alarms/boot ───────────────────────────────────
-keep class * extends android.content.BroadcastReceiver { *; }

# ── Kotlin coroutines ────────────────────────────────────────────────────────
-dontwarn kotlinx.coroutines.debug.**
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}

# ── ML Kit (Text Recognition / Barcode) ──────────────────────────────────────
# ML Kit AAR 附带 consumer-rules，但 R8 aggressive 优化仍会裁剪内部反射类，
# 导致 NullPointerException: getClass() on null (obfuscated init)。
# 保留所有 ML Kit 公共 API + 内部依赖的 GMS Vision 模块。
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_** { *; }
-dontwarn com.google.mlkit.**

# ── ONNX Runtime (JNI native bridge) ─────────────────────────────────────────
# ONNX Runtime 的 AAR 不包含 consumer ProGuard 规则，R8 会裁剪 JNI 桥接类，
# 导致 UnsatisfiedLinkError 或 NullPointerException 在 release 构建中。
-keep class ai.onnxruntime.** { *; }
-keepclassmembers class ai.onnxruntime.** {
    native <methods>;
}
-dontwarn ai.onnxruntime.**

# ── Suppress warnings for optional dependencies ───────────────────────────────
-dontwarn org.slf4j.**
-dontwarn java.lang.instrument.**

# ── Dead-code report (R8 usage.txt) ───────────────────────────────────────────
# Emits app/build/outputs/mapping/release/usage.txt listing stripped classes,
# methods, and fields so cross-module unused public APIs can be audited.
-printusage

# ── Strip verbose/debug/info logs in release builds ───────────────────────────
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
