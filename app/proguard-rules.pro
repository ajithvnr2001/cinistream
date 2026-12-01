# CineStream v1.40 Surgical R8 / ProGuard Rules
# Preserves 100% of Media3 1.11.1, NextLib FFmpeg JNI, WireGuard GoBackend JNI,
# Play Services Cronet, and Room v4 while enabling full R8 dead-code elimination,
# class merging, and method inlining (single-DEX + faster ART execution).

-repackageclasses 'o'
-allowaccessmodification

# Keep BuildConfig flags read dynamically (version & optional token)
-keep class com.example.BuildConfig { *; }

# NextLib FFmpeg JNI native bindings (FfmpegLibrary / FfmpegVideoRenderer / FfmpegAudioRenderer)
-keep class io.github.anilbeesetti.nextlib.media3ext.ffdecoder.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# WireGuard GoBackend JNI callbacks & Config/Tunnel runtime (drops unused WgQuickBackend/root shell)
-keep class com.wireguard.android.backend.GoBackend { *; }
-keep class com.wireguard.android.backend.GoBackend$* { *; }
-keep class com.wireguard.android.backend.Tunnel { *; }
-keep class com.wireguard.android.backend.Tunnel$* { *; }
-keep class com.wireguard.android.backend.BackendException { *; }
-keep class com.wireguard.config.** { *; }
-dontwarn com.wireguard.**

# AndroidX Media3 reflection entry points (AARs also supply their own exact consumer rules)
-keep class androidx.media3.exoplayer.hls.HlsMediaSource$Factory { <init>(...); }
-keep class androidx.media3.exoplayer.dash.DashMediaSource$Factory { <init>(...); }
-keep class androidx.media3.exoplayer.source.DefaultMediaSourceFactory { <init>(...); }
-keep class androidx.media3.extractor.DefaultExtractorsFactory { <init>(...); }
-keep class androidx.media3.extractor.text.DefaultSubtitleParserFactory { <init>(...); }
-keep class androidx.media3.datasource.cronet.CronetDataSource$Factory { <init>(...); }
-keep class androidx.media3.datasource.okhttp.OkHttpDataSource$Factory { <init>(...); }

# Play Services Cronet dynamically loaded GMS provider
-keep class com.google.android.gms.net.CronetProviderInstaller { *; }
-keep class com.google.android.gms.net.PlayServicesCronetProvider { *; }
-keep class org.chromium.net.CronetProvider { *; }
-keep class org.chromium.net.CronetEngine { *; }
-keep class org.chromium.net.CronetEngine$Builder { *; }
-keep class org.chromium.net.ExperimentalCronetEngine { *; }
-keep class org.chromium.net.ExperimentalCronetEngine$Builder { *; }
-keep class org.chromium.net.ICronetEngineBuilder { *; }
-keep class org.chromium.net.UrlRequest { *; }
-keep class org.chromium.net.UrlRequest$* { *; }
-keep class org.chromium.net.UrlResponseInfo { *; }
-keep class org.chromium.net.UploadDataProvider { *; }
-keep class org.chromium.net.UploadDataSink { *; }
-keep class org.chromium.net.CronetException { *; }
-keep class org.chromium.net.NetworkException { *; }
-dontwarn org.chromium.net.**
-dontwarn com.google.android.gms.net.**

# Room v4 generated implementations, entities, and DAOs (no need to keep helper/search classes)
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class com.example.data.AppDatabase_Impl { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keepclassmembers class * extends com.google.protobuf.** { *; }

# OkHttp / Conscrypt optional platform suppressions
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
