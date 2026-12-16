# CineStream v1.48 Safe R8 / ProGuard Rules
# Preserves 100% of Android 9 ART compatibility, Coil ImageLoaderFactory (10% RGB_565 TV cap),
# Coroutines MainDispatcher, AndroidX Startup, DataStore Protobuf, Media3 1.11.1, NextLib FFmpeg JNI,
# WireGuard GoBackend JNI, Play Services Cronet, and Room v4.

-repackageclasses 'o'
-dontoptimize

# Keep BuildConfig flags read dynamically (version & optional token)
-keep class com.example.BuildConfig { *; }

# Keep Android app launch entry points, Coil ImageLoaderFactory, ViewModel reflection constructor, and Media3 views
-keep class com.example.CineStreamApplication { *; }
-keep interface coil.ImageLoaderFactory { *; }
-keep class * implements coil.ImageLoaderFactory { public coil.ImageLoader newImageLoader(); }
-keep class com.example.MainActivity { public <init>(); }
-keep class com.example.player.MediaPlaybackService { public <init>(); }
-keep class com.example.viewmodel.CineStreamViewModel { public <init>(android.app.Application); }
-keep class androidx.media3.ui.PlayerView { public <init>(...); }
-keep class androidx.media3.ui.SubtitleView { public <init>(...); }

# Keep Coroutines ServiceLoader providers & AndroidX Startup initializers intact for Android 9 ART
-keep class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keep class kotlinx.coroutines.android.AndroidExceptionPreHandler { *; }
-keep class * implements androidx.startup.Initializer { <init>(); }

# Keep all app enums used with valueOf()/DataStore/Watchdog
-keepclassmembers enum com.example.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.example.player.VideoDecoderMode {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.example.player.NetworkTransportMode {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.example.player.PrivateDnsMode {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.example.player.VideoFreezeRecoveryAction {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.example.player.VideoFreezeStatus {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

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

# AndroidX Media3 reflection entry points & video frame metadata callback
-keep class androidx.media3.exoplayer.hls.HlsMediaSource$Factory { <init>(...); }
-keep class androidx.media3.exoplayer.dash.DashMediaSource$Factory { <init>(...); }
-keep class androidx.media3.exoplayer.source.DefaultMediaSourceFactory { <init>(...); }
-keep class androidx.media3.extractor.DefaultExtractorsFactory { <init>(...); }
-keep class androidx.media3.extractor.text.DefaultSubtitleParserFactory { <init>(...); }
-keep class androidx.media3.datasource.cronet.CronetDataSource$Factory { <init>(...); }
-keep class androidx.media3.datasource.okhttp.OkHttpDataSource$Factory { <init>(...); }
-keep interface androidx.media3.exoplayer.video.VideoFrameMetadataListener { *; }
-keep class com.example.player.SpeechVadAudioProcessor { *; }
-keep enum com.example.player.AutoSyncStatus { *; }
-keep enum com.example.player.AudioOutputRoute { *; }
-keep enum com.example.player.FpsDriftKind { *; }
-keep enum com.example.player.MkvTrackKind { *; }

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

# Room v4 & DataStore Preferences Protobuf Lite
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class com.example.data.AppDatabase_Impl { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keepclassmembers class * extends com.google.protobuf.** { *; }
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite { *; }

# Keep WebView @JavascriptInterface bridge methods for YouTube IFrame Player playback events & auto-next
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# OkHttp / Conscrypt optional platform suppressions
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
