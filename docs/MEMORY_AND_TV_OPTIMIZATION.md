# Memory Management, Cold-Launch Safety, APK Sizing & Android TV Optimization (v1.51)

CineStream v1.51 is engineered to launch cleanly and run stall-free with **zero `OutOfMemoryError` crashes** on **32-bit Android 9 TVs** (1 GB RAM, `80 MB` default heap / `384 MB` `largeHeap`) while supporting **v1.51 Silent/Slideshow Freeze & Buffered-Deadlock Auto-Recovery** (including automatic `TextureView` escape from deadlocked TV `SurfaceView` HWC overlays), **HDR10/Dolby Vision SDR Tone Mapping**, **TV Multi-Codec & ABR Oscillation Prevention**, **v1.49–v1.50 Zero-Allocation Auto-Sync Detection** (toggleable ON/OFF), **Anywhere Subtitle Placement & Dual Opacity**, **Auto-Switching `SurfaceView` ↔ GPU-Matrix `TextureView` Video Resizing**, **Netflix-Style Center Transport & Unified `AudioQualitySheet`**, **Direct Signed CDN & Active-Mirror-First Multi-CDN Failover**, **fast `1.25s` TTFF**, **37+ Mbps 4K 10-bit HDR10 playback**, and **8× HLS / 4×→1× multi-chunk resumable offline downloads** on modern 64-bit smartphones—all from one compact **14.15 MB** combined ARM sideload APK (`cinistream-v51.apk`).

---

## 1. Root Causes of TV Cold-Launch Crashes, Buffering, Freezes & OOMs (and How v1.51 Solves Them)

| Bottleneck | Stock / Prior Behavior | CineStream v1.51 Fix |
| :--- | :--- | :--- |
| **1. Unbounded ExoPlayer Heap Buffers** | `DefaultLoadControl` buffers 50s up to **137.5 MB** on Java Heap—guaranteed OOM on 80 MB heaps. | Dynamic heap-capped `LoadControl` (`20%` of `maxMemory`, clamped **12–40 MB**), 20–45s window (`1.25s` TTFF / `3.5s` rebuffer), `prioritizeTimeOverSizeThresholds = false`, `DefaultAllocator(trimOnReset = true)` + explicit `allocator.trim()`. |
| **2. `largeHeap` Disabled** | 32-bit Android 9 TVs cap apps at `80 MB` by default. | Enabled `android:largeHeap="true"` in `AndroidManifest.xml` (`384 MB` ceiling). |
| **3. Android 9 TV Cold-Launch Hazards (v1.48)** | Attaching `VideoFrameMetadataListener` inside `CinePlayerManager.init` before media loads or using mismatched v3/recompressed APK signatures broke cold launch on older TV boxes. | Defers `player.setVideoFrameMetadataListener(...)` lazily into `loadMedia()` (cleaned up on `release()`), keeps `SpeechVadAudioProcessor.captureEnabled = false` until playback starts, ships clean AGP v2-only APK signing (`v2=true, v3=false`) with exact 4B + 16KB page alignment, and enforces cold-launch regression tests across API 24, API 28 Leanback TV, and API 36 (`MainActivityLaunchTest`). |
| **4. HTTP/1.1, TLS 1.2 & UDP-443 Throttling** | Android 9 `HttpURLConnection` stalls at ~3.95 Mbps over high-RTT Wi-Fi; some ISPs throttle QUIC UDP-443. | Play Services Cronet HTTP/3 (QUIC + TLS 1.3 + BBR) + `QuicThroughputWatchdog` instant HTTP/2 TCP demotion + `ParallelPrefetchEngine` (`2×` TV / `3×` Mobile, resume-aware `#EXTINF`, zero-wait `206 Range`) + IPv4-first DoH `FastDnsResolver`. |
| **5. TV `SurfaceView` HWC Deadlocks & Frame Freezes (v1.51)** | MediaTek/Amlogic/Realtek Hardware Composer overlays can silently freeze while audio plays, or reset races decode into a null/placeholder surface and seek back into the same bad GOP. | `VideoFreezeWatchdog` catches 0-frame freezes, `< 2 fps` slideshows, drop-chokes, and buffered deadlocks; recovery waits `140 ms` for fresh surface binding, switches automatically to `TextureView` on Tier 2/3 (`forceTextureView = true`), hops forward (`NEXT_SYNC`), and preserves `lastKnownHwVideoDecoderName` for reliable FFmpeg fallback. |
| **6. Software 7.1 AAC Underruns & ABR Oscillation** | Auto-selecting 7.1 surround forces software AAC on Cortex-A53 CPUs (`50,000+` underruns); aggressive ABR bounces `1080p ↔ 480p` on Amlogic 720p TVs (`codec_reset`). | Android TV `DefaultTrackSelector` prioritizes **2-channel Stereo** hardware DSP (`maxAudioChannelCount = 2`, `exceedAudioConstraintsIfNecessary = true`), caps auto video to native TV panel / `1080p / 9.5 Mbps`, seeds `6 Mbps` Wi-Fi cold start, and holds ABR steady (`minDurationForQualityIncreaseMs = 25_000`, `bandwidthFraction = 0.65f`). |
| **7. Slow TV eMMC Flash Contention** | Synchronous `SimpleCache` writes & SQLite fsyncs stall ExoPlayer's loader thread on shared TV eMMC. | TV / low-RAM devices (`FEATURE_LEANBACK || isLowRamDevice || maxMemory <= 400 MB`) run **RAM-Direct** (0 eMMC writes); phones use a `128 KB`-buffered 128 MB LRU disk cache. |
| **8. SW-Decode CPU Starvation & Retained Surfaces** | Parallel prefetch during CPU-heavy FFmpeg decode causes dropped frames; leaving player leaks 4K ION surfaces. | Prefetch automatically throttles during SW decode; `stopAndTrimBuffers()` clears video surface, trims allocator, clears primary & external audio prefetch RAM, cancels pending surface recovery runnables, and releases AudioFX before popping to Home. |
| **9. Large Audio Sync Offsets & Auto-Sync Overhead** | PCM ring buffers scale linearly with delay; heavy audio DSP would burden 1 GB TVs. | `AudioSyncMediaSource` & `ExternalAudioSyncMediaSource` shift compressed sample PTS timestamps at the `SampleStream` boundary (**0 extra PCM ring-buffer RAM** even at `±60 min`); `SpeechVadAudioProcessor` is zero-allocation read-only and stays completely off when Auto-Sync is toggled OFF. |

---

## 2. Exact Memory & Storage Budgets

### A. Heap-Capped Media3 `LoadControl`
- `MIN_TARGET_BUFFER_BYTES = 12 MB`, `MAX_TARGET_BUFFER_BYTES = 40 MB` (`20%` of `Runtime.getRuntime().maxMemory()`).
- `MIN_BUFFER_MS = 20_000`, `MAX_BUFFER_MS = 45_000`, `BUFFER_FOR_PLAYBACK_MS = 1_250` (v1.40), `BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 3_500` (v1.40).
- `backBuffer = 5_000 ms` on `>= 256 MB` heaps (`0 ms` on `< 256 MB` heaps).
- `prioritizeTimeOverSizeThresholds = false` strictly enforces the byte ceiling even on 37+ Mbps 4K remuxes.

### B. Bounded Parallel Prefetch RAM (`ParallelPrefetchEngine` — v1.40)
- **Android TV:** `<= 14 MB` total prefetch ceiling, `12 MB` single-segment cap, `2×` focused concurrency + dedicated audio lane.
- **Mobile / Tablet:** `<= 28 MB` total prefetch ceiling, `16 MB` single-segment cap, `3×` focused concurrency + dedicated audio lane.
- **External Audio HLS Lane (`forExternalAudio()`):** `<= 4 MB` hard RAM cap, `2 MB` single-segment cap, `2×` lookahead, 1 worker—completely isolated from primary video prefetch state.
- Every prefetched entry is **consume-once** (freed immediately when ExoPlayer finishes reading) and evicted instantaneously on `onTrimMemory` / `onLowMemory` / `stopAndTrimBuffers()`.

### C. Zero-PCM-Buffer Audio Sync & Isolated External Audio Lane (v1.37–v1.40)
- `AudioSyncMediaSource` (primary media) and `ExternalAudioSyncMediaSource` (external audio URLs) operate on compressed encoded samples before decoding—consuming **0 bytes of extra PCM ring buffer RAM** regardless of whether the offset is `50 ms` or `±60 minutes`.
- `AudioOnlyFilteringMediaSource` strips unneeded `VIDEO`/`TEXT` track groups from muxed external `.m3u8`/`.mp4`/`.mkv` URLs before ExoPlayer selects tracks, preventing duplicate video decoding and extra ION surface allocation.
- External HLS audio runs on its own `4 MB`-capped `externalAudioPrefetchManager` so primary video lookahead RAM stays dedicated to video segments while external dubs still start and stream without stalls.

### D. Bounded Parallel Resumable Offline Downloads & External Audio Sidecars (Mobile & Tablet — v1.33–v1.39)
- `OfflineDownloadManager` streams segments and external audio sidecars (`.mp3`, `.ac3`, `.eac3`, `.flac`, `.wav`, `.m4a`, or external HLS `.m3u8` into `<download_folder>/ext_audio/`) directly to app-private atomic `.part` files on disk (`8×` concurrent HLS segment workers with a 32 KB streaming buffer per worker; `4×` concurrent `Range`-chunk workers for progressive MP4/MKV) rather than holding full media files in JVM heap.
- Pause/resume state is persisted atomically in Room v4 (`offline_downloads`) and `download_state.json`, while completed external audio metadata (`offline_audio.json`) lives in the same download folder with canonical path-traversal validation so zero Room schema migration is needed and `deleteDownload()` cleans up all video, audio, and sidecar files atomically.

### E. Coil Image Loader & System Memory Pressure (`CineStreamApplication.kt`)
- **10% JVM heap** memory cache cap + **24 MB** disk cache (`cacheDir/imdb_poster_cache`).
- `allowRgb565(true)` (halves bitmap RAM vs ARGB_8888), `crossfade(false)` (no double bitmap allocation), bounded `320 × 480` decode sizing with remembered `ImageRequest`.
- `onTrimMemory` / `onLowMemory` simultaneously clears Coil bitmaps, prefetch RAM, idle OkHttp sockets, and `FastDnsResolver` entries.

---

## 3. Combined ARM Sideload APK Size Engineering (14.15 MB — `cinistream-v51.apk`)

CineStream packs Media3 `1.11.1`, NextLib FFmpeg (`libffmpeg`), embedded WireGuard (`libwg-go.so`), Room v4, Compose M3, and bundled **Fraunces + DM Sans + JetBrains Mono** fonts into a single **14.15 MB (`14,832,781` bytes)** combined `arm64-v8a` + `armeabi-v7a` sideload APK via seven deliberate optimizations:
1. **R8 Code & Resource Shrinking (`isMinifyEnabled = true`, `isShrinkResources = true` on `release` & `sideload`):** Removes dead DEX classes and unused resources while `app/proguard-rules.pro` preserves NextLib JNI symbols, WireGuard `GoBackend` callbacks, Media3 reflection factories, Play Services Cronet, Room v4, and `com.example.model.**`. The `debug` buildType remains unminified for fast incremental development builds.
2. **Real-Hardware ARM ABI Targeting (`arm64-v8a` + `armeabi-v7a`):** The `sideload` distribution APK bundles **64-bit ARM** (modern Android phones/tablets/TV boxes) and **32-bit ARMv7** (older Android 9 TVs & Fire TV sticks) in one universal sideload file while excluding desktop-emulator-only `x86_64` native libraries (~6 MB saved).
3. **Clean AGP Packaging, 4B + 16KB Alignment & v2-Only APK Signature (v1.48+):** Ships the untouched Gradle-packaged `app-sideload.apk` directly (verified with `zipalign -c -p 4`, `zipalign -c -P 16 4`, `apksigner verify` `v2=true, v3=false`, and `dexdump -c` across all 3 DEX files) with zero post-build zip recompression so Android 9 TVs and Android 15/16 16 KB page-size devices install and launch cleanly.
4. **WireGuard CLI Stripping (`excludes += setOf("**/libwg-quick.so", "**/libwg.so")`):** CineStream uses `GoBackend` (`libwg-go.so`), so root-only CLI binaries are stripped cleanly.
5. **Compact Local Vector Icons (`ui/icons/ExtendedRoundedIcons.kt`, `ExtendedOutlinedIcons.kt`, `ExtendedAutoMirroredIcons.kt`):** Replaces the ~15 MB `material-icons-extended` DEX dependency with lightweight local Compose `ImageVector` definitions.
6. **Play Services Cronet:** Loads Chromium's QUIC binary dynamically from Google Play Services (~150 KB client shim instead of embedding a 12+ MB Cronet `.so`).
7. **Zero Bundled Large Media/Model Assets:** All UI artwork and glyphs are lightweight vector/Compose primitives; posters load lazily on demand into the bounded Coil cache.

---

## 4. Android TV 10-Foot Ergonomics & 35mm Editorial UI

- **Dual-Form-Factor Layout (`HomeScreen.kt`):** Switches automatically to an overscan-safe **2-Column 10-Foot Dashboard** on Android TV (`FEATURE_LEANBACK`) or wide screens (`>= 840.dp`), with brand hero + Stream Dock on the left and Quick Tools, Search, Watchlist, Continue Watching, Catalogs (Movies, Collections, Series), Samples, and Recent on the right.
- **35mm Screening Room Palette for Living-Room Screens:** Warm carbon matte surfaces (`#09090B` / `#121215`) and warm archival ivory ink (`#F4F1EA`) eliminate cold blue backlight bloom and harsh white glare in dark rooms.
- **Auto `SurfaceView` ↔ GPU-Matrix `TextureView` Video Resize & Non-Dimming TV Resize & Zoom Bar (`VideoResizeEngine.kt`, `TvResizeControlPanel.kt` — v1.45):** Keeps default HW `Fit` (`100%` zoom) on zero-copy `SurfaceView` (zero extra TV GPU texture memory for 4K HDR10 on 1 GB Android 9 TVs) and switches automatically to a screen-bounded GPU-matrix `TextureView` (`MATCH_PARENT` + `RESIZE_MODE_FILL`, zero negative HWC coordinates) whenever `Crop`, smart `Cinema` (`max(crop, fit × 1.34)`), `Stretch`, `16:9`, `4:3`, custom zoom (`100%–160%`), or Software FFmpeg decoding is active—immune to MediaTek/Amlogic/Realtek HWC clamping while keeping `exo_subtitles` pinned safely inside the 10% TV overscan-safe area. Pressing `OK` on the bottom Aspect pill opens a non-dimming floating bar with live `Surface`/`GPU Matrix` telemetry, 6 mode chips, `−5%`/`+5%` zoom steps, and `100%`/`135%`/`145%`/`155%` presets.
- **Android TV Brightness Control (`PlayerControlsOverlay.kt` & `PlayerGestures.kt`):** Dedicated D-Pad Brightness pill (`player_brightness_button`, positioned directly before `Stats` in the TV top bar) opening a non-dimming popover (`−`/`+` 10% steps, slider, and `30%–150%` presets) backed by both `WindowManager.LayoutParams.screenBrightness` and a live software dim/boost video filter so brightness visibly responds even on HDMI TV boxes.
- **TV-Friendly External Audio & Movie Collections:**
  - `CollectionDetailSheet` and `SeriesDetailSheet` use clean D-pad focus chains (`tvFocusHighlight`), showing `CC` and cyan `AUDIO` badges and launching auto-attached JSON external audio tracks with a single OK/Select click.
  - To attach an ad-hoc external audio URL on Android TV without typing on a remote, push it directly from a phone browser via **TV Web Remote (`load_audio`)**, or adjust `±60 min` Audio Sync directly inside `TracksSheet` using D-pad steppers (`−5s`, `−1s`, `+1s`, `+5s` coarse and `−50ms`, `−25ms`, `+25ms`, `+50ms` fine) or exact `ms`/`s`/`m`/`min` input.
- **TV-Only Guardrails:** Mobile-only features (PiP button, Background Audio foreground service, Offline Downloads pill & per-film download buttons, touch swipe/pinch gestures) are automatically hidden on Android TV (`!isTvDevice`), while TV-first tools (**TV Web Remote QR**, `CH-`/`CH+` remote key zapping, `1.35×` enlarged living-room subtitles, visible `tvFocusHighlight` focus borders, and predictable `FocusRequester` modal entry) are front and center.


