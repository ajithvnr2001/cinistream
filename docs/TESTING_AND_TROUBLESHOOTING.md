# Testing & Troubleshooting Playbook (v1.51)

This document covers CineStream v1.51's **233-test automated JVM & Robolectric test suite (31 suites)**, how to read every indicator in **Stats for Nerds**, and actionable troubleshooting playbooks.

---

## 1. Automated Test Suite (233 Tests Across 31 Suites)

CineStream uses **JUnit 4**, **Robolectric (`4.16.1`)**, and **Jetpack Compose UI Test (`createComposeRule`)** so pure engines, HTTP/API flows, Room/DataStore logic, offline downloads, direct signed-CDN & Multi-CDN failover, external audio pipelines, **HDR10/Dolby Vision SDR Tone Mapping (`HdrToneMappingEngineTest`)**, **Android TV Multi-Codec & ABR Stability (`TvMultiCodecStabilityTest`)**, **v1.51 `VideoFreezeWatchdog`** (3s silent freeze, 0.5 fps slideshow choke, callback-masked drop-choke, 6s buffered decoder deadlock, forward keyframe hop, 3-tier HW→FFmpeg escalation, 90s/seek budget forgiveness & manual Unfreeze UI), **v1.49–v1.50 `AutoSyncEngine` / `MkvSyncInspector` / `SpeechVadAudioProcessor` / `AutoSyncAlertPolicy`**, **v1.48 `MainActivityLaunchTest`**, `SubtitlePlacementEngine`, `VideoResizeEngine`, Netflix-style transport & `AudioQualitySheet`, and Compose UI/TV focus interactions verify rapidly on the JVM without an emulator.

### Running Tests
```bash
# Run all 233 unit & Robolectric UI tests across 31 suites
gradle :app:testDebugUnitTest

# Run HDR10 / Dolby Vision SDR Tone Mapping tests (9 tests)
gradle :app:testDebugUnitTest --tests "com.example.HdrToneMappingEngineTest"

# Run Android TV Multi-Codec, NextLib HW-first, ABR Cap & Watchdog Stability tests (11 tests)
gradle :app:testDebugUnitTest --tests "com.example.TvMultiCodecStabilityTest"

# Run v1.51 Video Freeze Watchdog (slideshow, drop-choke, buffered deadlock, 3-tier recovery, forgiveness & UI — 13 tests)
gradle :app:testDebugUnitTest --tests "com.example.VideoFreezeWatchdogTest"

# Run v1.49-v1.50 Auto-Sync Detector (MKV EBML audit, PCM VAD correlation, embedded subtitle shift & AlertPolicy — 7 tests)
gradle :app:testDebugUnitTest --tests "com.example.AutoSyncEngineTest"

# Run v1.48 Cold-Launch Safety tests (API 24, API 28 Android 9 Leanback TV w/ persisted state & API 36 — 4 tests)
gradle :app:testDebugUnitTest --tests "com.example.MainActivityLaunchTest"

# Run Subtitle Anywhere Placement (9-zone + X/Y + Alignment), Dual Text/Box Opacity & Non-Dimming Position Panel tests (8 tests)
gradle :app:testDebugUnitTest --tests "com.example.SubtitlePlacementOpacityTest"

# Run Netflix-Style Center Transport, Cumulative Seek HUD, Prev/Next Playlist & Unified Audio/Subtitles/Resolution Sheet tests (9 tests)
gradle :app:testDebugUnitTest --tests "com.example.NetflixPlayerControlsTest"

# Run Direct Signed CDN (TorBox 64KB Range probe, 4x->1x strict-206/429 fallback, StatFs >8GB, Content-Disposition MKV) & Multi-CDN failover tests (8 tests)
gradle :app:testDebugUnitTest --tests "com.example.DirectCdnAndMultiCdnDownloadTest"

# Run Auto SurfaceView/TextureView VideoResizeEngine, GPU Matrix, Smart Cinema, TV Resize & Zoom Bar & Subtitle-Safe tests (10 tests)
gradle :app:testDebugUnitTest --tests "com.example.VideoResizeEngineTest"

# Run External Audio URLs, Unbounded ±60 min Sync, JSON Playlist Auto-Audio & Web Remote tests (10 tests)
gradle :app:testDebugUnitTest --tests "com.example.ExternalAudioUrlSyncTest"

# Run Movie Collections, Flat Grouping, Per-Movie IMDb & CollectionDetailSheet UI tests (6 tests)
gradle :app:testDebugUnitTest --tests "com.example.MovieCollectionsTest"

# Run 8× HLS / 4× Multi-Chunk Resumable Offline Downloads, External Audio Bundling (MP3/AC3/FLAC/WAV/M4A/HLS), Multi-Quality/Audio Picker & Mobile Player tests (20 tests)
gradle :app:testDebugUnitTest --tests "com.example.MobilePlayerDownloadTest"

# Run Multi-Account WebDAV, Room v4, PROPFIND Redirect/Auth & UI tests (6 tests)
gradle :app:testDebugUnitTest --tests "com.example.MultiAccountWebDavTest"

# Run HLS-segment AudioSyncMediaSource & SampleStream tests (4 tests)
gradle :app:testDebugUnitTest --tests "com.example.HlsAudioSyncSampleStreamTest"

# Run Direct ms/s/m Audio & Subtitle Sync Input UI + Math tests (5 tests)
gradle :app:testDebugUnitTest --tests "com.example.AudioSyncNumericInputTest"

# Run Mobile Vertical Brightness HUD & Android TV Brightness Control tests (5 tests)
gradle :app:testDebugUnitTest --tests "com.example.BrightnessControlTest"

# Run Media3 1.11.1 HLS external subtitle transcoding tests (6 tests)
gradle :app:testDebugUnitTest --tests "com.example.HlsSubtitleTranscodingTest"

# Run Ecosystem, Web Remote, Local Sync, EPG & Dual Subtitle tests (15 tests)
gradle :app:testDebugUnitTest --tests "com.example.CineStreamV24FeaturesTest"

# Run Frame-Drop, Continue Watching, Audio Delay & Auto-VPN tests (11 tests)
gradle :app:testDebugUnitTest --tests "com.example.CineStreamV23FeaturesTest"

# Run Private DNS, NordVPN WireGuard & CredentialVault tests (14 tests)
gradle :app:testDebugUnitTest --tests "com.example.PrivateDnsAndNordVpnTest"
```

### Complete Test Coverage Matrix (`app/src/test/java/com/example/`)

| Test Suite | Tests | Coverage |
| :--- | :---: | :--- |
| `MobilePlayerDownloadTest.kt` | 20 | `OfflineDownloadManager` 8× parallel HLS video+audio+subtitle downloads, 4× HTTP `Range` chunked progressive downloads, pause/resume checkpointing, Wi-Fi ↔ Cellular seamless handoff, HLS master variant × `#EXT-X-MEDIA` audio track inspection & picker dialog, loaded external audio offline bundling (`.mp3`, `.ac3`, `.flac`, `.wav`, `.m4a` & HLS `.m3u8` + `offline_audio.json` sidecar + `Loaded` badge UI), foreground service notification actions, and mobile player gesture/HUD ergonomics. |
| `CineStreamV24FeaturesTest.kt` | 15 | `QrCodeMatrixGenerator`, `LocalWebRemoteServer` (PIN auth, push, `/api/sync`), `DeviceSyncCodec` (credential exclusion), `SleepTimer`, `SecondarySubtitleEngine`, `XmltvEpgParser` (`.xml` + `.xml.gz`), `OfflineDownloadManager` basics, `LocalNetworkClient` (WebDAV/Jellyfin), `GlobalSearchEngine`, and Compose UI tests for overlays & sheets. |
| `PrivateDnsAndNordVpnTest.kt` | 14 | `DohDnsClient` (`1.1.1.1`/`8.8.8.8`), `FastDnsResolver` DoH routing, `CredentialVault` Keystore encryption, `NordVpnApiClient` key exchange + 118+ country/city search, `NordLynxEngine` WireGuard config builder, `NetworkPrivacySheet` UI & compact 360dp zero-overlap layout. |
| `CineStreamV23FeaturesTest.kt` | 11 | `FrameDropAnalyzer` (Healthy / Seek Burst / Stream PTS / SW CPU Load), `MediaCodecQueueingPolicy`, `ContinueWatchingHelper`, `DelayAudioProcessor` PCM ring buffer, `SmartVpnFailoverCoordinator`, and `ContinueWatchingRow` UI. |
| `AudioBoostAndOptimizationTest.kt` | 15 | `AudioBoostMath` (0–200% / +20 dB), heap-capped `LoadControl` (`1.25s` TTFF / `3.5s` rebuffer), `largeHeap`, HTTP/2 pool, `FastDnsResolver`, `FastStreamingLoadErrorHandlingPolicy`, `MediaEdgeCache` TV RAM-Direct, `ParallelPrefetchEngine` (resume-aware `#EXTINF` HLS jump, `#EXT-X-MAP`/`#EXT-X-KEY` warm-up, zero-wait chunk 0 streaming + lazy `256 KB` `206 Range` lookahead, extensionless signed-CDN detection, isolated `4 MB` external audio HLS config), `StreamingNetworkEngine.prewarmMediaManifest()` debounce, `QuicThroughputWatchdog`, and `TracksSheet` UI. |
| `JsonPlaylistAndImdbTest.kt` | 11 | Unified Movie + Series JSON parsing, flat episodes, header inheritance, `CdnMirrorResolver` swaps & cache rules, `ImdbMetadataClient`, `SeriesDetailSheet`, `JsonPlaylistSheet`, and `TracksSheet` CDN controls. |
| `ExternalAudioUrlSyncTest.kt` | 10 | `ExternalAudioMediaSource` (`AudioOnlyFilteringMediaSource` + `ExternalAudioSyncMediaSource` track stripping & timeline-safe PTS shifting), `AudioDelayMath` unbounded `±60 min` parsing (`ms`/`s`/`m`/`min`), `PlaylistAudioResolver` (`default: true` / implicit first / all `default: false` / deduplication / `delayMs` clamping), `JsonPlaylistParser` array/object/shorthand `audios` parsing on Movies, Collections & Series (including `eg-playlist-v3.json`), `LocalWebRemoteServer` `load_audio`, `TracksSheet` external audio URL composer + sync UI, and `BuildConfig` v1.51. |
| `NetflixPlayerControlsTest.kt` | 9 | `SeekAccumulationState` same-direction stacking & reversal reset, `PlaylistTransportResolver` & `findPreviousEpisode`/`findPreviousCollectionMovie` across Series/Collections/M3U/standalone, `AudioQualityBadgeFormatter` (`EN · 1080p`, `EN · CC · 1080p`, `EN · 4K`, `EXT · 720p`, `Audio · CC · HD`), `NetflixCenterTransport` dynamic seek-interval icons (`15s`/`30s`), buffering-safe interactivity + orbiting progress ring, narrow 320dp portrait 5-button layout fit, `NetflixSideSeekHud` cumulative counter, `PlayerBottomBar` combined pill (`EN · CC · 1080p`), `AudioQualitySheetContent` side-by-side Audio + Subtitles (`Off`, tracks, empty-state hint, `Import & Style` handoff) & Resolution landscape selection/scrolling, and `BuildConfig` v1.51. |
| `DirectCdnAndMultiCdnDownloadTest.kt` | 8 | `DownloadDiagnostics` (`Content-Disposition` RFC 5987 & MIME sniffing, dynamic `StatFs` > 8 GB storage validation, plain-English HTTP/multi-mirror error classification), `CdnMirrorResolver` active-mirror-first ordering & mixed-format failover resolution, live local `HttpServer` bounded `64 KB` `Range` probing on TorBox JWT links, `4× → 1×` automatic fallback on `HTTP 429` & non-206 `HTTP 200` without corruption, Multi-CDN HLS inspection & mixed HLS→MKV download failover, and fail-fast insufficient storage handling. |
| `VideoResizeEngineTest.kt` | 10 | `VideoResizeEngine.resolveSurfaceBackend` auto `SurfaceView` ↔ `TextureView` switching (HW Fit, active modes, zoom `>1.01×`, FFmpeg SW, PiP), `computeTextureTransformSpec` GPU Matrix math across native `2.40:1`, baked `2.39:1`-in-`16:9`, `4:3`, non-square SAR, and `100%–160%` TV zoom, real inflated `player_view_texture.xml` `TextureView` matrix + unclipped `SubtitleView`, `TvResizeControlPanel` mode/zoom/preset/reset UI, legacy `SurfaceView` layout specs, smart TV HUD hint, and `BuildConfig` v1.51. |
| `SubtitlePlacementOpacityTest.kt` | 8 | `SubtitlePlacementEngine` 9-zone preset anchor/alignment/safe-width math, fine `(X%, Y%)` nudging & `CUSTOM` clamping, independent Text (`20%–100%` + proportional shadow) & Background Box (`0%–100%`) ARGB opacity blending, text/bitmap PGS cue transformation + live preview fallback, auto-flip floating bar & dual-subtitle collision avoidance, `SubtitlePrefsRepository` DataStore persistence round-trip, `SubtitlePositionPanel` UI, `AudioQualitySheet` shortcut, and `BuildConfig` v1.51. |
| `VideoFreezeWatchdogTest.kt` | 13 | `VideoFreezeWatchdog` 3s silent freeze detection, 0.5 fps stray-frame slideshow detection, callback-masked drop-choke detection, 6s buffered decoder deadlock detector (ignoring low-buffer network stalls), 3-tier recovery escalation (`SOFT_SURFACE_RESYNC` → `HARD_HARDWARE_RESET` → `FALLBACK_TO_SOFTWARE` → `SOFTWARE_HARD_RESET` → `EXHAUSTED` loop guard), false-positive guards, 90s healthy playback & user-seek consecutive budget forgiveness, `computeRecoveryResumePositionMs` VOD/EOF/live forward keyframe nudge math, dual-signal rendered FPS, Stats for Nerds Video Health + Unfreeze pill UI, More Options Unfreeze Video card UI, and `BuildConfig` v1.51. |
| `TvMultiCodecStabilityTest.kt` | 11 | `EXTENSION_RENDERER_MODE_ON` HW-first ordering (preventing `FfmpegVideoRenderer` `BufferQueueProducer` contention on Amlogic/MediaTek TVs), stabilized TV ABR (`25 s` quality-increase hold, `0.65f` bandwidth fraction, HD panel cap), watchdog non-false-trigger stability during healthy TV playback, clean surface handoff, and `BuildConfig` v1.51. |
| `HdrToneMappingEngineTest.kt` | 9 | Display HDR capability evaluation (`HDR10`/`HLG`/`Dolby Vision` vs SDR panels), PQ/HLG/BT.2020 color-info classification, Dolby Vision HEVC base-layer + SDR tone-map activation rules, and `HdrToneMapGlEffect` shader policy verification. |
| `AutoSyncEngineTest.kt` | 7 | `MkvSyncInspector` EBML/Matroska binary parsing (`24.000 vs 23.976 fps` + `25.000 PAL` + track duration mismatch), `SpeechVadAudioProcessor` zero-alloc 50 ms speech-band RMS & passthrough bypass, `AutoSyncEngine` speech-to-subtitle cross-correlation, `AudioSyncMediaSource` embedded `C.TRACK_TYPE_TEXT` subtitle shifting, `AutoSyncAlertPolicy` strict non-sticky banner gating & persistent ON/OFF toggle, and `BuildConfig` v1.51. |
| `MainActivityLaunchTest.kt` | 4 | Cold-launch safety & async startup drain across API 36 phone, API 28 Android 9 phone/box, API 28 Android 9 Leanback TV with seeded persisted v46 DataStore + Room v4 state, and API 24 minSdk (verifies zero uncaught background thread exceptions or fatal logs). |
| `DecoderFallbackTest.kt` | 6 | Qualcomm HEVC detection, `.low_latency` exclusion, `SmartMediaCodecSelector` FFmpeg delegation, H.264/lower-res track fallback, `PlayerErrorCard` actions, and `PlayerStatsCard` decoder telemetry. |
| `MultiAccountWebDavTest.kt` | 6 | Room v4 multi-account persistence on identical WebDAV URLs (`upsert`/`update`/`deleteById`), strict HTTP(S) normalization, byte-for-byte special-character UTF-8 Basic Auth, bracket/space href encoding, live local `HttpServer` `PROPFIND` `301` redirect + cross-origin `302` `Authorization` stripping + sibling `.srt` discovery + `testConnection()`, and `LocalNetworkSheet` TorBox preset / edit / quick switcher UI. |
| `HlsSubtitleTranscodingTest.kt` | 6 | `SubtitleMediaSourceBuilder` `ProgressiveMediaSource` + `SubtitleExtractor` wrapping for SRT/VTT/ASS/TTML, CEA-608 fallback, `application/x-media3-cues` cue sample verification, local sidecar file merging, and `formatSubtitleCodecLabel()`. |
| `MovieCollectionsTest.kt` | 6 | Explicit `"type": "collection"` (`movies[]`) and flat `"collection"` tag auto-grouping (`part`/`order` sorting), `eg-playlist-v2.json` & `eg-playlist-v3.json` validation, per-movie IMDb enrichment preservation, Global Search collection-film preservation (including `externalAudios`), and `CollectionDetailSheet` UI (zero `S/E` labels, Play/Resume Next, per-film downloads). |
| `BrightnessControlTest.kt` | 5 | `PlayerGestureMath` TV brightness clamping (`10%–150%`) + dim/boost overlay alphas, mobile vertical `BrightnessHudOverlay` gauge geometry (`height > width`), Android TV `PlayerTopBar` brightness pill placement before `Stats` (with standalone top `Sub` chip removed), and `TvBrightnessControlPanel` (`−`/`+`/presets/reset/done). |
| `AudioSyncNumericInputTest.kt` | 5 | `AudioDelayMath.parseDelayInputMs` (`ms`/`s`/`m` units, decimals, inline suffixes, clamping `-3,600,000..+3,600,000 ms`, invalid rejection) and `TracksSheet` & `SubtitleSheet` numeric input + `±` sign toggle UI. |
| `HlsAudioSyncSampleStreamTest.kt` | 4 | `AudioOffsetSampleStream` bidirectional PTS shifting & sub-zero drop, `skipData` reverse translation, `AudioSyncMediaPeriod` audio-only wrapping + unwrap/rewrap on track switch, `discardBuffer` protection, negative-delay `getBufferedPositionUs` prefetch preservation, and `computeRealignSeekPositionMs`. |
| `LocalFilePickerTest.kt` | 4 | Zero-permission SAF local video, M3U, JSON, and subtitle picker URI handling. |
| `SeekBarScrubEngineTest.kt` | 4 | Precision scrub step calculation and progressive D-pad hold acceleration (`±1m` to `±10m`). |
| `HlsAndAppCheckTest.kt` | 3 | `MediaFormatDetector` format/MIME detection and `PlayerStatsCard` rendering & close action. |
| `MultiJsonPlaylistTest.kt` | 3 | `MultiJsonPlaylistReducer` multi-URL aggregation, ID namespacing, `"All"` vs single-list filtering, and removal. |
| `CinemaSeekBarRobolectricTest.kt` | 2 | Buffered seekbar rendering, touch drag scrubbing, and TV focus state. |
| `FocusHighlightRobolectricTest.kt` | 2 | Android TV `tvFocusHighlight` focus ring and scale behavior. |
| `ExampleRobolectricTest.kt` | 1 | App name resource verification (`CineStream`). |
| `ExampleUnitTest.kt` | 1 | Baseline JVM sanity check. |
| **Total** | **233** | **100% passing on local JVM (`gradle :app:testDebugUnitTest`).** |

---

## 2. Reading "Stats for Nerds" Telemetry

Toggle **Stats for Nerds** from **Tracks → Stats for Nerds** during playback (0% overhead when hidden):

| Metric | What It Shows & Healthy Ranges |
| :--- | :--- |
| **Header Pills** | State (`PLAYING`/`BUFFERING`/`PAUSED`), transport (`HTTP/3` emerald Cronet QUIC vs `HTTP/2` blue OkHttp), active Private DNS (`1.1.1.1`/`8.8.8.8`), and active VPN (`NORD` WireGuard / `VPN` system). |
| **Stream** | Format (`HLS`, `M3U8`, `DASH`, `MKV`, `MP4`, `LOCAL`) and active origin host. |
| **Conn Speed** | Live `DefaultBandwidthMeter` estimate (should be ≥1.3× video bitrate). |
| **Net Activity** | 24-second live throughput sparkline + session bytes downloaded. Spikes followed by `0 KB/s` are normal once the 40 MB / 45s buffer is full. |
| **Buffer Health** | Seconds buffered ahead + stall count. Healthy: **15s–37s** on 1080p (**7s–9s** on 35+ Mbps 4K due to the 40 MB OOM cap). |
| **Buffer / Heap** | ExoPlayer allocator usage vs `targetBufferBytes` cap (12–40 MB) + live JVM heap vs max heap. |
| **CDN / Cache** | Active mirror (`Node 1/3`), **`RAM Direct`** (TV) or `Edge used / 128 MB` (Mobile), and **`2×`/`3× Prefetch (hit%)`**. |
| **Video / Codecs** | Resolution, FPS, video bitrate, and audio codec/channels/sample rate (`Stereo` preferred on TV). |
| **Decoder** | Active engine (`HW · c2.*` / `SW · FFmpeg`) + queueing mode (`Async` / `Sync`). |
| **Video Health** | Live rendered FPS, freeze watchdog state (`OK · 24 fps`, `Frozen 2.1s`, `Recovering…`, `Recovered ×1`), and 1-tap **Unfreeze** pill. |
| **Auto-Sync / Route** | Live Auto-Sync status (`Off`, `In Sync`, `Sync Drift Detected`, `Track Mismatch Detected`), live A/V clock skew (`ms`), and active audio output route (`HDMI`, `Bluetooth A2DP`, `Speaker`, etc.). |
| **Dropped** | Total drops + rolling `drops/sec` + diagnosis: **Healthy**, **Seek Burst**, **Stream PTS / Re-Sync** (URL-side), or **SW CPU Load** (player-side). |

---

## 3. Troubleshooting Playbook

### 1. Dropped Frames Showing in Stats for Nerds
- **If badge says `Seek Burst`:** Normal transient drops during seek/start—no action needed.
- **If badge says `SW CPU Load` (Red):** Software FFmpeg is saturating CPU (common on 4K 10-bit HEVC). Open **Tracks → Video Decoder** and try **Hardware (HW)** or select a **1080p / H.264** quality track.
- **If badge says `Stream PTS / Re-Sync` (Amber):** Hardware decoding is fine, but the stream URL/origin has uneven PTS timestamps or bad segment splices. Try switching **CDN Mirror** or using **Skip Segment (+5s)** if it occurs at a single point.

### 2. Slow Speed or Stalling on ISP Wi-Fi (QUIC UDP-443 Throttling)
- `QuicThroughputWatchdog` automatically demotes throttled HTTP/3 QUIC to IPv4-first HTTP/2 TCP after repeated slow segments or stalls.
- You can also force **HTTP/2** permanently in **Tracks → Network Transport → HTTP/2**, enable **Cloudflare 1.1.1.1 DoH**, or enable **Auto-VPN Failover** in **DNS & VPN**.

### 3. External Audio URLs (`.m3u8` / Direct Audio Formats) & Multi-Minute Sync
- **Adding at Runtime:** Open **Tracks → Audio → Add External Audio URL** (or push via **Web Remote → External Audio URL** on TV) and paste any `.m3u8`, **`.mp3`, `.ac3`, `.eac3`, `.flac`, `.wav`, `.m4a`**, `.aac`, `.dts`, `.opus`, `.ogg`, or muxed `.mp4`/`.mkv` URL. `ExternalAudioUrlInspector` detects both extensions and `Content-Type` headers on extensionless URLs, while `AudioOnlyFilteringMediaSource` strips any video stream automatically and exposes only the external audio track.
- **Mismatched Intros / Cuts (`±60 min` Sync):** Open **Tracks → Audio Sync**, tap coarse (`−5s`, `−1s`, `+1s`, `+5s`) or fine (`−50ms`, `−25ms`, `+25ms`, `+50ms`) steppers, or enter any exact offset in **`ms`**, **`s`**, **`m`**, or **`min`** (e.g. `1.5m`, `-45.5s`, `2.25min`, `-1250ms`) up to **`±60 minutes`** (`±3,600,000 ms`). Sample-level PTS shifting realigns immediately in-buffer with zero extra PCM RAM and persists per video (including inside `offline_audio.json` when downloaded offline).
- **If an External Audio URL Fails (404 / Expired Token / CORS):** CineStream automatically drops only the failed external audio source, retains surviving tracks (and any surviving `autoSelectAudioId`), and continues video playback without interruption.

### 4. JSON Playlist External Audio Not Auto-Loading
- **Check URL Scheme:** Only valid `http://` and `https://` audio URLs are accepted by `PlaylistAudioResolver`. Relative paths or `file://` URIs in remote JSON feeds are skipped.
- **Check `default` Flag Behavior:** If every entry in `audios[]` explicitly sets `"default": false` (or `audioDefault: false`), tracks are pre-loaded into **Tracks → Audio** without overriding the primary embedded audio on start. Set `"default": true` on the preferred dub—or omit `"default"` to auto-select the first valid track.
- **Check Initial `delayMs` vs Saved History:** A JSON `delayMs` seeds the initial Audio Sync offset on first play. If you previously adjusted Audio Sync manually on that same video URL, your saved Room history offset takes precedence so your manual adjustment isn't lost on resume.

### 5. Offline Downloads Stalling, Switching Networks, or Including Loaded External Audio
- **Multi-Quality, Embedded Audio & Loaded External Audio Selection (v1.39):** Tapping **Download** on mobile/tablet inspects HLS `#EXT-X-STREAM-INF` × `#EXT-X-MEDIA:TYPE=AUDIO` renditions *and* merges all loaded external audio tracks (from v3 JSON playlists, Tracks → Audio, or Web Remote) with a cyan **`Loaded`** pill and combined estimated file sizes—even for single-variant HLS or progressive MP4/MKV streams. Supported offline external audio formats include **`.mp3`, `.ac3`, `.eac3`, `.flac`, `.wav`, `.m4a`** (plus `.aac`, `.opus`, `.ogg`, `.dts`, `.mka`, `.weba`) and external **HLS `.m3u8`** (audio-only or master playlists).
- **Automatic Offline Re-Attachment:** Downloaded external audio is stored in `<download_folder>/ext_audio/` alongside an atomic `offline_audio.json` sidecar preserving track label, language, format badge, and `delayMs`. Opening the saved video from **Downloads** or **Continue Watching** re-attaches the offline external audio automatically (and keeps the original embedded audio switchable inside **Tracks → Audio**).
- **Pause / Resume & Network Handoff:** Tap **Pause** anytime inside `DownloadsSheet` (or from the foreground notification) and **Resume** later—completed HLS segments, progressive `Range` chunks, and external audio state are checkpointed in `download_state.json` and never re-fetched. Switching between Wi-Fi and cellular automatically resumes in-flight transfers.
- **Note:** Offline Downloads are intentionally hidden on Android TV (`!isTvDevice`) to protect constrained TV eMMC storage.

### 6. Movie Collections & Per-Movie IMDb Metadata
- **Flat `"collection"` Tag Grouping:** Ensure every film in a franchise uses the exact same `"collection"` string (case-insensitive matching is supported, and optional `"part"`/`"order"` integers guarantee exact trilogy ordering).
- **Per-Movie Posters & Ratings:** Provide `"imdbId": "tt..."` on each film inside `movies[]` (or each flat film) so `ImdbMetadataClient` enriches every film individually inside `CollectionDetailSheet`.

### 7. External Subtitles on HLS Streams (Media3 `1.11.1`)
- `CinePlayerManager` builds sidecar subtitle sources through `SubtitleMediaSourceBuilder` (`ProgressiveMediaSource` + `SubtitleExtractor` → `application/x-media3-cues`) and sets `experimentalParseSubtitlesDuringExtraction(true)` on `DefaultHlsExtractorFactory`, supporting `.srt`, `.vtt`, `.ass`/`.ssa`, `.ttml`, and Dual Subtitles seamlessly across HLS, MKV, and MP4 streams.

### 8. `c2.qti.hevc.decoder` Crash on 4K 10-Bit HDR10
- CineStream automatically excludes `.low_latency` codecs and fails over to **NextLib native FFmpeg (`FfmpegVideoRenderer`)** with a clean `surfaceResetToken` surface reset. You can also choose **Tracks → Video Decoder → Software (FFmpeg)** directly.

### 9. Playback Freezes at One Specific Timestamp in HLS
- CineStream bypasses the disk cache automatically on the first decode error. If the upstream `.ts`/`.m4s` segment itself is corrupt, tap **`Skip Segment (+5s)`** on the error card to jump cleanly past the bad GOP.

### 10. Phone-to-TV Web Remote Cannot Connect
- Confirm both phone and Android TV are on the same local Wi-Fi subnet (disable AP/client isolation on guest routers), scan the QR code or type the displayed `http://<lan-ip>:<port>` URL, and enter the current 6-digit session PIN.

### 11. Black Bars on Android TV Movies or Stretched/Squished Video (v1.45)
- **Top & Bottom Black Bars on a 16:9 TV:** Press `OK` on the bottom **Resize / Aspect** pill to open the non-dimming **TV Resize & Zoom bar**, then select **`Cinema`** (or nudge fine zoom `100%–160%`). CineStream automatically switches onto a screen-bounded GPU-matrix `TextureView` that cannot be clamped by Android TV HWC overlays while keeping subtitles unclipped inside the bottom TV safe area.
- **Mis-Flagged Anamorphic / Classic 4:3 Broadcasts:** Select **`16:9`** or **`4:3`** in the Resize bar to lock exact geometry across ABR changes and next-episode transitions.

### 12. Video Frame Freezes While Audio Keeps Playing (or Stuck Buffering With Full Buffer) (v1.51)
- **Automatic Recovery:** `VideoFreezeWatchdog` detects 0-frame freezes, `< 2 fps` stray-frame slideshows, and callback-masked drop-chokes within **3 seconds** (and buffered decoder deadlocks with `>= 5s` already buffered in RAM within **6 seconds**). It waits `140 ms` for a rebuilt video surface before resuming, hops forward (`NEXT_SYNC`) past the corrupt GOP, switches onto **`TextureView`** on Tier 2 to escape Android TV `SurfaceView` HWC deadlocks, and blocklists the hung HW codec (`lastKnownHwVideoDecoderName`) to switch to **Software FFmpeg** on Tier 3.
- **Manual 1-Tap Unfreeze:** Open **Tracks → Unfreeze Video** (or tap **Unfreeze** in **Stats for Nerds**). If a hardware decoder was already stalled, manual Unfreeze escalates immediately onto **Software FFmpeg + TextureView** just ahead of the frozen frame.

### 13. Auto-Sync Notifications or MKV / Lip-Sync Drift (v1.49–v1.50)
- **Turning Auto-Sync Off or On:** Open **Tracks → Auto-Sync** or **Subtitles → Auto-Sync** and toggle **Auto-Sync Detector** OFF (or tap **Turn Off** on any alert banner). When OFF, background MKV header inspection and PCM speech VAD are completely disabled and persisted across restarts.
- **Fixing Detected Drift:** When enabled, tap **Scan** or play dialogue with subtitles active; if reliable drift (`>= 500 ms` at `>= 80%` confidence) or an MKV `24.000 vs 23.976 fps` / track length mismatch is found, apply the 1-tap fix to Audio Delay, Embedded/External Subtitle Sync, or 24↔23.976 fps playback speed.



