# Project-specific R8/ProGuard rules for the release (obfuscated, minified) build.
# Applied together with proguard-android-optimize.txt from AGP.

# Keep source file / line info so release crash stack traces stay readable,
# and apply the R8 mapping file when deobfuscating (see mapping/release/mapping.txt).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ---------------------------------------------------------------------------
# Gson
# ---------------------------------------------------------------------------
# Song is (de)serialized with Gson by class name + field names, so its
# constructors/fields must survive shrinking and obfuscation.
-keep class com.android.musicplayer.data.model.Song { *; }
-keep class com.android.musicplayer.data.model.CloudProfile { *; }
-keep class com.android.musicplayer.data.model.CloudDownload { *; }
-keepclassmembers class com.android.musicplayer.data.model.CloudDownload { <fields>; }
-keep class com.android.musicplayer.data.source.remote.baidu.** { *; }
-keepclassmembers class com.android.musicplayer.data.source.remote.baidu.** { <fields>; }
-keepclassmembers class com.android.musicplayer.data.model.Song {
    <fields>;
}
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken { *; }
-keepattributes Signature,*Annotation*,EnclosingMethod,InnerClasses
-dontwarn com.google.gson.**
-dontwarn sun.misc.**

# ---------------------------------------------------------------------------
# Room
# ---------------------------------------------------------------------------
# Room instantiates <Database>_Impl reflectively; keep database classes and
# entity constructors used by generated code.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keepclassmembers @androidx.room.Entity class * { <init>(); }
-dontwarn androidx.room.paging.**

# ---------------------------------------------------------------------------
# Koin
# ---------------------------------------------------------------------------
# Koin resolves definitions by KClass; keep its internals stable.
-keep class org.koin.** { *; }
-dontwarn org.koin.**

# ---------------------------------------------------------------------------
# Parcelable / @Parcelize
# ---------------------------------------------------------------------------
# The framework reads Parcelable.Creator reflectively.
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator *;
}

# ---------------------------------------------------------------------------
# AndroidX Media3 / ExoPlayer
# ---------------------------------------------------------------------------
-dontwarn androidx.media3.**

# ---------------------------------------------------------------------------
# Coil / OkHttp / Okio
# ---------------------------------------------------------------------------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**

# ---------------------------------------------------------------------------
# Entry points referenced from the manifest (kept defensively for R8 full mode)
# ---------------------------------------------------------------------------
-keep class com.android.musicplayer.MainApplication { *; }
-keep class com.android.player.service.SongPlayerService { *; }
-keep class com.android.musicplayer.playback.ListeningProgressReceiver { *; }
-keep class com.android.musicplayer.download.CloudDownloadService { *; }
-keep class com.android.musicplayer.presentation.cloud.BaiduOAuthCallbackActivity { *; }

# The app targets API 23+ but still references some deprecated/optional classes.
-dontwarn android.support.**
-dontwarn androidx.**


# ---------------------------------------------------------------------------
# Video learning account / sync / AI wire models (Gson)
# ---------------------------------------------------------------------------
-keep class com.android.musicplayer.learning.account.** { *; }
-keep class com.android.musicplayer.learning.model.WordbookItem { *; }
-keep class com.android.musicplayer.learning.model.RewardItem { *; }
-keep class com.android.musicplayer.learning.model.SubtitleCue { *; }
-keep class com.android.musicplayer.learning.model.WordLearningState { *; }
