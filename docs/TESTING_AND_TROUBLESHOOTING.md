# Testing & Troubleshooting Playbook

Run `./gradlew :app:testDebugUnitTest :app:lintDebug` from the repository root. The authoritative totals and skips are in `app/build/reports/tests/testDebugUnitTest/index.html`. The S3 and YouTube live tests require opt-in service configuration. See [release checks](RELEASE.md) for the full build, report generator and device tests.

---

## 1. Automated Test Suite

CineStream uses **JUnit 4**, **Robolectric (`4.16.1`)**, and **Jetpack Compose UI Test (`createComposeRule`)** so pure engines, HTTP/API flows, Room/DataStore logic, offline downloads, direct signed-CDN & Multi-CDN failover, external audio pipelines, **HDR10/Dolby Vision SDR Tone Mapping (`HdrToneMappingEngineTest`)**, **Android TV Multi-Codec & ABR Stability (`TvMultiCodecStabilityTest`)**, **v1.51 `VideoFreezeWatchdog`** (3s silent freeze, 0.5 fps slideshow choke, callback-masked drop-choke, 6s buffered decoder deadlock, forward keyframe hop, 3-tier HW→FFmpeg escalation, 90s/seek budget forgiveness & manual Unfreeze UI), **v1.49–v1.50 `AutoSyncEngine` / `MkvSyncInspector` / `SpeechVadAudioProcessor` / `AutoSyncAlertPolicy`**, **v1.48 `MainActivityLaunchTest`**, `SubtitlePlacementEngine`, `VideoResizeEngine`, Netflix-style transport & `AudioQualitySheet`, and Compose UI/TV focus interactions verify rapidly on the JVM without an emulator.

### Running Tests
```bash
# Run all unit & Robolectric UI tests
./gradlew :app:testDebugUnitTest

# Select one or more suites by class name. Restore the full suite before generating a release report.
./gradlew :app:testDebugUnitTest \
  --tests com.example.MainActivityLaunchTest \
  --tests com.example.StreamRecoveryTest \
  --tests com.example.ExternalAudioUrlSyncTest \
  --tests com.example.TvMultiCodecStabilityTest
```

### Newer regression suites and checks (`app/src/test/java/com/example/`)

- `MainActivityLaunchTest`: cold launch, invalid URL → clear, invalid URL → replace.
- `StreamRecoveryTest`: bounded TS peeking, split delimiters, sample boundaries, seek resets, failed range probes, HTTP retries, mirror switching and observed protocols.
- `ExternalAudioUrlSyncTest`: identification of external tracks in merged Media3 groups.
- `EditionMixTest`: timing rules, catalog subtitles, 120 Media3 picture/audio/text combinations, nested imports, group reordering, per-edition Auto, restoration and badges.
- `EditionControlsTest`: URL correction, live rejection, file and catalog actions, duplicate languages, independent subtitle rows, Off, the footer shortcut and quality selection.
- `HlsSubtitleTranscodingTest`: extractor formats, real ExoPlayer caption reselection during the final cue, cutoff when a B cue spans A's end, and HLS switching while an existing audio or WebVTT rendition stays selected. `hlsCaptionsStillLoadAfterMovingPictureAndThenSoundToTheOtherMovie` uses one second each of generated black H.264 and silent AAC under `app/src/test/resources/hls-cc/` and decodes the expected WebVTT cue at each handover.
  `enablingBCaptionsAfterSoundHasBufferedPastAsEndStillDeliversTheCue` keeps B audio active across a subtitle switch in the clipped movie and requires the new cue to load without seeking.
- `YouTubePlaylistIntegrationTest` and `S3StorageIntegrationTest`: local tests plus optional live checks.
- `ReleaseMetadata.kt`: shared version and package expectations.

### Historical suite inventory (v1.51)

These counts describe the earlier release. Use `scripts/release_report.py` after a full build for current totals.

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

---

## 2. Reading "Stats for Nerds" Telemetry

Open **Stats** in the player or **Tracks → Stats for Nerds** during playback:

| Metric | What It Shows & Healthy Ranges |
| :--- | :--- |
| **Header Pills** | Playback state, observed protocol and client, Private DNS and VPN. A client name alone does not establish a protocol. Local playback doesn't negotiate HTTP. |
| **Stream** | Format (`HLS`, `M3U8`, `DASH`, `MKV`, `MP4`, `LOCAL`) and active origin host. |
| **Conn Speed** | Live `DefaultBandwidthMeter` estimate (should be ≥1.3× video bitrate). |
| **Net Activity** | 24-second live throughput sparkline + session bytes downloaded. Spikes followed by `0 KB/s` are normal once the 40 MB / 45s buffer is full. |
| **Buffer Health** | Seconds buffered ahead + stall count. Healthy: **15s–37s** on 1080p (**7s–9s** on 35+ Mbps 4K due to the 40 MB OOM cap). |
| **Buffer / Heap** | ExoPlayer allocator usage vs `targetBufferBytes` cap (12–40 MB) + live JVM heap vs max heap. |
| **CDN / Cache** | Active mirror (`Node 1/3`), **`RAM Direct`** (TV) or `Edge used / 128 MB` (Mobile), and **`2×`/`3× Prefetch (hit%)`**. |
| **Video / Codecs** | Resolution, FPS, video bitrate, and audio codec/channels/sample rate (`Stereo` preferred on TV). |
| **Decoder** | Active engine (`HW · c2.*` / `SW · FFmpeg`) + queueing mode (`Async` / `Sync`). |
| **Video Health** | Rendered buffers and FPS, watchdog state and **Unfreeze**. A time counter or even a renderer callback alone cannot prove visible motion. Check a moving picture, preferably with a burned-in clock. |
| **Auto-Sync / Route** | Live Auto-Sync status (`Off`, `In Sync`, `Sync Drift Detected`, `Track Mismatch Detected`), live A/V clock skew (`ms`), and active audio output route (`HDMI`, `Bluetooth A2DP`, `Speaker`, etc.). |
| **Dropped** | Total drops + rolling `drops/sec` + diagnosis: **Healthy**, **Seek Burst**, **Stream PTS / Re-Sync** (URL-side), or **SW CPU Load** (player-side). |

---

## 3. Troubleshooting Playbook

### 1. Dropped Frames Showing in Stats for Nerds
- **If badge says `Seek Burst`:** Normal transient drops during seek/start—no action needed.
- **If badge says `SW CPU Load` (Red):** Software FFmpeg is saturating CPU (common on 4K 10-bit HEVC). Open **Tracks → Video Decoder** and try **Hardware (HW)** or select a **1080p / H.264** quality track.
- **If badge says `Stream PTS / Re-Sync` (Amber):** Hardware decoding is fine, but the stream URL/origin has uneven PTS timestamps or bad segment splices. Try switching **CDN Mirror** or using **Skip Segment (+5s)** if it occurs at a single point.

### 2. Slow Speed or Stalling on ISP Wi-Fi (QUIC UDP-443 Throttling)
- In Auto, repeated slow segments or stalls can trigger a switch from Cronet to OkHttp. **Tracks → Network Transport** chooses a preferred client. A server may still negotiate HTTP/1.1. Check the protocol in Stats and the active mirror before diagnosing a transport issue.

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
- Try a lower resolution or AVC variant. Video fallback to FFmpeg is available on newer phones and supported x86_64 TVs. ARM TVs and Android 10 or older use platform video decoders. Include the decoder name, device model and Android version in a report.

### 9. Playback Freezes at One Specific Timestamp in HLS
- CineStream bypasses the disk cache automatically on the first decode error. If the upstream `.ts`/`.m4s` segment itself is corrupt, tap **`Skip Segment (+5s)`** on the error card to jump cleanly past the bad GOP.

### 10. Phone-to-TV Web Remote Cannot Connect
- Confirm both phone and Android TV are on the same local Wi-Fi subnet (disable AP/client isolation on guest routers), scan the QR code or type the displayed `http://<lan-ip>:<port>` URL, and enter the current 6-digit session PIN.

### 11. Black Bars on Android TV Movies or Stretched/Squished Video (v1.45)
- **Top & Bottom Black Bars on a 16:9 TV:** Press `OK` on the bottom **Resize / Aspect** pill to open the non-dimming **TV Resize & Zoom bar**, then select **`Cinema`** (or nudge fine zoom `100%–160%`). CineStream automatically switches onto a screen-bounded GPU-matrix `TextureView` that cannot be clamped by Android TV HWC overlays while keeping subtitles unclipped inside the bottom TV safe area.
- **Mis-Flagged Anamorphic / Classic 4:3 Broadcasts:** Select **`16:9`** or **`4:3`** in the Resize bar to lock exact geometry across ABR changes and next-episode transitions.

### 12. Video Frame Freezes While Audio Keeps Playing (or Stuck Buffering With Full Buffer) (v1.51)
- **Automatic recovery:** `VideoFreezeWatchdog` compares decoder counters, callbacks, playback progress and buffer health. It can resynchronize, reset the decoder or request a supported fallback. Recovery on legacy and ARM TV devices keeps a stationary surface.
- **Manual recovery:** Open **Tracks → Unfreeze Video** or tap **Unfreeze** in Stats. For repeatable TS freezes, compare the same stream in standalone TS, HLS and fragmented MP4. Record whether the picture moves after pause, rewind and resume.

### 13. Auto-Sync Notifications or MKV / Lip-Sync Drift (v1.49–v1.50)
- **Turning Auto-Sync Off or On:** Open **Tracks → Auto-Sync** or **Subtitles → Auto-Sync** and toggle **Auto-Sync Detector** OFF (or tap **Turn Off** on any alert banner). When OFF, background MKV header inspection and PCM speech VAD are completely disabled and persisted across restarts.
- **Fixing Detected Drift:** When enabled, tap **Scan** or play dialogue with subtitles active; if reliable drift (`>= 500 ms` at `>= 80%` confidence) or an MKV `24.000 vs 23.976 fps` / track length mismatch is found, apply the 1-tap fix to Audio Delay, Embedded/External Subtitle Sync, or 24↔23.976 fps playback speed.

### 14. YouTube Shows a Title but Won't Start
- A title, duration or successful playlist import confirms metadata only. **Retry** recreates the embedded player. For an embedding refusal (101/150) or timeout, use **Open in YouTube**. On TVs without a suitable handler, use the QR code or the displayed link. Access decisions remain with YouTube.

### 15. Mixing two movie editions

- **“The two running times differ”:** This message is from 1.55. Install **1.57 Preview** and confirm version code 57. A and B may differ by seconds or hours. Start the movie whose full duration you want as A.
- **Can't attach B:** Start A first. Use a direct movie link, a file with read permission or an individual movie from a loaded playlist. Both movies need a known duration and seekable, single-period VOD. If B fails or takes longer than 25 seconds to prepare, check that it plays independently.
- **Which English or 720p track is playing?** The badge shows audio, optional CC and video. **A:EN · B:CC · B:720p** is A's English audio, B's captions and B's picture. Auto follows the ladder of the chosen edition only. Same-name subtitles within one edition are numbered; the selected row identifies the exact track.
- **Where are B's subtitles?** Install 1.57. After combining the movies, select **Subtitles** next to **Remove B**. Pick any available row, even if both other tracks are from the opposite movie. Check that B has a supported embedded or HLS subtitle, or supply a JSON `subtitleUrl`. A bad optional subtitle URL can be dropped on retry. Use **Load File** or **Subtitle URL** to import another track on A.
- **HLS stalls when switching pictures:** Try `cA88.m3u8` with `cB.m3u8` from the [1.57 tests](RELEASE-v1.57.md#verification). Select A English captions. Switch the picture to B, then the sound to B English. **ALPHA** should stay visible as the counter advances and the tone changes from 440 to 880 Hz. Switch to B captions for **BRAVO**. Repeat with the lengths reversed. See [HLS track changes](DECODER_AND_PLAYBACK_ENGINE.md#mix-editions) for the renderer handover fix.
- **B subtitles only appear after rewinding:** On `cA88.m3u8` with `cB.m3u8`, choose A Auto, B Hindi and A English captions. Let B audio buffer through A's 88-second end while playback is still around 00:50. Change only the subtitles to B. Look for **BRAVO** over the moving blue picture with the 1100 Hz tone before touching the seek controls. The [buffering fix](DECODER_AND_PLAYBACK_ENGINE.md#mix-editions) lets the first WebVTT cue load even if B's audio is fully buffered.
- **Captions out of sync or still visible:** Use **Subtitle Delay** for a fixed text offset. Check **Dual Subtitles** if a line remains at the top after selecting **Off**; that overlay has its own remove button.
- **Audio out of sync:** Use **Sync** for a constant delay. A changing offset suggests a different edit or speed. The player cannot reconstruct edits. If the connection struggles to load both copies, try a lower quality or a local file.
- **B ended:** A continues on its own tracks if available. Rewind before the displayed end of B to restore the mix, or choose **Remove B**. If B is longer, the player stops at A's end. To watch the extra part, start B as the first movie.
- **A paused preview looks slightly early:** The 1.56 phone emulator showed a seven-frame shortfall in two 20-second HLS seek measurements at 24 fps. The player clock moved exactly and the correct tracks resumed. Check the moving picture and sound after pressing Play; do not use the paused frame alone to judge sync. See [the measurements](RELEASE-v1.56.md#verification).
- **B disappeared after closing the player:** Use **Resume** for the existing session. Starting another movie or reopening history after an app restart uses A alone. Add B again to access its tracks.

For unequal durations, try a 125-second A with a 28-second B. Let playback cross 00:28 with just B captions and with all three tracks from B. Confirm moving pictures, A audio and the previous A captions or Off after 00:28. Repeat with a paused seek past that time and then rewind. Also attach B after its end, rewind and select it. Reverse the lengths, select all B tracks and verify playback ends at 00:28 with no extra B audio or stuck caption. Replay and remove B.

For a device regression, use two matching 24 fps movies with visible counters, distinct picture labels, different test tones and distinct caption words even on same-language tracks. Pair each picture with every tone and every caption including Off. Inspect rendered text, compare all four quadrants of the picture after switching resolutions and measure the recorded output frequency. Compare timestamped audio pulses against a direct control before and after rewinding. Confirm Off → On during a long caption and playback past a short final cue. On TV switch to D-pad mode **before** opening the catalog. Reach the subtitle shortcut, change the track and return using only the remote.
