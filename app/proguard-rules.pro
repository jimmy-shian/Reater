# ==============================================================================
# Reater ProGuard / R8 Rules
# ==============================================================================

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# ------------------------------------------------------------------------------
# 1. Room 3, Room 2 (WorkManager) & Bundled SQLite
# ------------------------------------------------------------------------------
-keep class * extends androidx.room3.RoomDatabase { <init>(); *; }
-keep class * extends androidx.room.RoomDatabase { <init>(); *; }
-keep @androidx.room3.Entity class * { *; }
-keep @androidx.room3.Database class * { *; }
-keep @androidx.room3.Dao class * { *; }
-keep class androidx.room3.** { *; }
-keep class androidx.room.** { *; }
-keep class androidx.sqlite.driver.bundled.** { *; }
-dontwarn androidx.room3.**
-dontwarn androidx.room.**
-dontwarn androidx.sqlite.**

# ------------------------------------------------------------------------------
# 2. Hilt / Dagger
# ------------------------------------------------------------------------------
-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }
-keep @dagger.hilt.android.AndroidEntryPoint class * { *; }
-keep @dagger.hilt.android.HiltAndroidApp class * { *; }
-keep @dagger.hilt.android.lifecycle.HiltViewModel class * { *; }
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper { *; }
-dontwarn dagger.hilt.**
-dontwarn javax.annotation.**

# ------------------------------------------------------------------------------
# 3. Kotlinx Serialization & Coroutines
# ------------------------------------------------------------------------------
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep @kotlinx.serialization.Serializable class * { *; }
-keepclassmembers class * {
    static ** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    static ** $serializer;
}
-keepclassmembers class **$serializer {
    *;
}

-dontwarn kotlinx.coroutines.**

# ------------------------------------------------------------------------------
# 4. OkHttp / Okio
# ------------------------------------------------------------------------------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# ------------------------------------------------------------------------------
# 5. Google Tink Crypto
# ------------------------------------------------------------------------------
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.errorprone.annotations.**

# ------------------------------------------------------------------------------
# 6. Google Play Billing
# ------------------------------------------------------------------------------
-keep class com.android.vending.billing.** { *; }
-keep class com.android.billingclient.** { *; }
-dontwarn com.android.billingclient.**

# ------------------------------------------------------------------------------
# 7. Google Mobile Ads (AdMob)
# ------------------------------------------------------------------------------
-keep public class com.google.android.gms.ads.** { public *; }
-keep public class com.google.ads.** { public *; }
-keep class com.google.android.gms.common.annotation.KeepName
-keepnames @com.google.android.gms.common.annotation.KeepName class *
-keepclassmembernames class * {
    @com.google.android.gms.common.annotation.KeepName *;
}
-dontwarn com.google.android.gms.**

# ------------------------------------------------------------------------------
# 8. Glance AppWidget, WorkManager & AndroidX Startup
# ------------------------------------------------------------------------------
-keep class * extends androidx.glance.appwidget.GlanceAppWidget { <init>(); *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver { <init>(); *; }
-keep class androidx.glance.** { *; }
-dontwarn androidx.glance.**

-keep class androidx.work.impl.** { <init>(); *; }
-keep class * implements androidx.startup.Initializer { <init>(); *; }
-keep class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# ------------------------------------------------------------------------------
# 9. Jetpack Compose (including DialogLayout reflection in SafeBarModifiers)
# ------------------------------------------------------------------------------
-keep class androidx.compose.ui.window.DialogLayout {
    boolean usePlatformDefaultWidth;
    void setUsePlatformDefaultWidth(boolean);
}
-dontwarn androidx.compose.**

# ------------------------------------------------------------------------------
# 10. Reater App Models, Entities, DAOs, Backup, Remote & Receivers
# ------------------------------------------------------------------------------
-keep class com.reater.app.data.local.AppDatabase** { *; }
-keep class com.reater.app.data.local.dao.** { *; }
-keep class com.reater.app.data.local.entity.** { *; }
-keep class com.reater.app.data.backup.** { *; }
-keep class com.reater.app.data.remote.** { *; }
-keep class com.reater.app.domain.** { *; }
-keep class com.reater.app.notify.** { *; }
-keep class com.reater.app.widget.** { *; }
