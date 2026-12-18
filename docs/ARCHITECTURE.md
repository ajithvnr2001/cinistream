# CineStream Architecture & Codebase Guide (v1.57)

CineStream uses a single Compose activity. The view model owns navigation, playlist state and the playback session. `CinePlayerManager` coordinates Media3, decoders and networking. The YouTube host uses the official iframe player instead of Media3. See [release instructions](RELEASE.md) for packages, signing and runtime checks.

On a cold `ACTION_VIEW`, a buffered channel keeps navigation events until the UI collects them. For native video, the manager prepares on a sized surface or after 1,500 ms if no surface arrives. Background playback can start immediately. A decoder counter can advance even when the display stays black; verify the displayed picture as well as Stats.

---

## 1. High-Level System Architecture

CineStream uses **MVVM with Unidirectional Data Flow (UDF)**, **constructor dependency wiring**, and **strict state-frequency isolation**:

```text
┌───────────────────────────────────────────────────────────────────────────────────────┐
│                                CineStreamApplication                                  │
│  • Async Play Services Cronet HTTP/3 (QUIC + TLS 1.3 + BBR) init off main thread      │
│  • Shared HTTP/2 OkHttpClient (Dispatcher 32/12, Pool(12, 5m), FastDnsResolver/DoH)   │
│  • DynamicSocksProxyManager + NordLynxEngine (embedded WireGuard GoBackend)           │
│  • Bounded RGB_565 Coil ImageLoader (10% JVM heap cap, 24 MB disk cache)              │
│  • onTrimMemory / onLowMemory -> evicts Coil bitmaps, prefetch RAM, sockets & DNS     │
└──────────────────────────────────────────┬────────────────────────────────────────────┘
                                           │
┌──────────────────────────────────────────▼────────────────────────────────────────────┐
│                                   MainActivity                                        │
│  • enableEdgeToEdge() + orientation, PiP (Android 8+), TV configChanges handling      │
│  • Navigation Compose: ROUTE_HOME <──> ROUTE_PLAYER                                   │
│  • Handles ACTION_VIEW media links, WireGuard VpnService consent, SAF backup/restore  │
│  • Hosts modal sheets (Privacy/VPN, Web Remote, Local Network, Offline Downloads)     │
└──────────────────────────────────────────┬────────────────────────────────────────────┘
                                           │
┌──────────────────────────────────────────▼────────────────────────────────────────────┐
│                               CineStreamViewModel                                     │
│  • Coordinates CinePlayerManager, Room v4 repos, DataStore prefs, Parsers & Engines   │
│  • Drives MultiJsonPlaylistReducer, GlobalSearchEngine, SmartVpnFailoverCoordinator   │
│  • Manages SubtitleMediaSourceBuilder (HLS cue transcoding) & SecondarySubtitleEngine │
│  • Hosts LocalWebRemoteServer (LAN HTTP + QR + Sync), OfflineDownloadManager, WebDAV  │
│  • Exposes frequency-isolated StateFlows:                                             │
│      1. uiState / jsonPlaylistState / v24 states (low frequency)                      │
│      2. playbackState               (medium frequency: play/pause, tracks, decoder)   │
│      3. progressState               (high frequency: 500 ms timeline ticks ONLY)      │
│      4. networkStats                (on-demand 1 s ticks ONLY when Stats HUD open)    │
└───────────┬──────────────────────────────┬─────────────────────────────┬──────────────┘
            │                              │                             │
┌───────────▼──────────────┐  ┌────────────▼──────────────┐  ┌───────────▼──────────────┐
│  Playback & Net Engines  │  │  Ecosystem & Parsers      │  │   Persistence & Crypto   │
│ • CinePlayerManager      │  │ • JsonPlaylistParser      │  │ • Room v4 (AppDatabase)  │
│ • VideoFreezeWatchdog    │  │ • M3uPlaylistParser       │  │   - media_history        │
│ • AutoSyncEngine         │  │ • XmltvEpgParser          │  │   - favorites            │
│ • MkvSyncInspector       │  │ • ImdbMetadataClient      │  │   - offline_downloads    │
│ • SpeechVadAudioProc.    │  │ • SubtitleMediaSourceBld  │  │   - network_servers      │
│ • StreamingNetworkEngine │  │ • SecondarySubtitleEngine │  │ • DataStore Prefs        │
│ • ParallelPrefetchEngine │  │ • SubtitlePlacementEngine │  │   (SubtitlePrefsRepo:    │
│ • NordLynxEngine         │  │ • LocalNetworkClient      │  │    autoSyncEnabled, etc.)│
│ • NordVpnApiClient       │  │ • OfflineDownloadManager  │  │ • CredentialVault        │
│ • PrivateDnsAndVpnEngine │  │ • DownloadDiagnostics     │  │   (Keystore AES-256-GCM) │
│ • SmartVpnFailoverCoord. │  │ • LocalWebRemoteServer    │  │ • DeviceSyncCodec        │
│ • FrameDropAnalyzer      │  │ • QrCodeMatrixGenerator   │  └──────────────────────────┘
│ • AudioSyncMediaSource   │  │ • MediaFormatDetector     │
│ • ExternalAudioMediaSrc  │  │ • SubtitleHelper          │
│ • AudioVolumeBooster     │  └───────────────────────────┘
│ • VideoResizeEngine      │
│ • CdnMirrorResolver      │
│ • MediaEdgeCache         │
│ • MediaPlaybackService   │
└──────────────────────────┘
```

---

## 2. End-to-End Request, Prefetch, External Audio & Playback Pipeline

```text
Catalog Loaded / Collection or Series Opened / Up-Next Countdown / Next Item Queued
  └─► StreamingNetworkEngine.prewarmMediaManifest(url, headers) [v1.40]
        • Debounced 60 s per origin (HEAD) + bounded <=64 KB GET on upcoming .m3u8/.mpd manifests
        • Warms FastDnsResolver (IPv4-first / DoH), TLS/QUIC sockets, CDN POP & external audio URLs

User Taps Play (or JSON Playlist Item / Collection Movie / Series Episode with External Audios)
  ├─► PlaylistAudioResolver.resolve(externalAudios) [v1.38]
  │     • Validates http(s):// URLs, deduplicates, assigns stable IDs (pl_audio_*)
  │     • Picks autoSelectAudioId ("default": true → first track, or null if all default: false)
  │     • Extracts clamped initialDelayMs (±60 min) when no saved Room history offset overrides it
  │
  └─► CinePlayerManager.loadMedia(initialExternalAudios, autoSelectAudioId, initialAudioDelayMs)
        │  • Sets targetStartPositionMs on primary & external audio prefetchers before prepare()
        │  • Pre-warms primary origin + every remote external audio manifest in parallel
        │
        ├──[Primary Video + Embedded Audio Lane]───────────────────────────────────────────────┐
        │   ├─► AdaptiveHttpDataSourceFactory                                                  │
        │   │     ├── Primary: CronetDataSource (Play Services HTTP/3 QUIC + TLS 1.3 + BBR)    │
        │   │     │     (Auto-bypassed on Private DoH/SOCKS5 or QuicThroughputWatchdog)        │
        │   │     └── Fallback: OkHttpDataSource (HTTP/2 multiplexed + FastDnsResolver + DoH)  │
        │   ├─► ParallelPrefetchDataSource (ParallelPrefetchEngine — v1.40)                    │
        │   │     ├── Resume-aware #EXTINF HLS jump + #EXT-X-MAP init & #EXT-X-KEY warm-up     │
        │   │     ├── StreamingPrefetchEntry: 0 ms mid-download live handoff in 32 KB chunks   │
        │   │     ├── Dedicated non-blocking audio lane + foreground-first anti-starvation     │
        │   │     └── Zero-wait chunk 0 streaming + lazy 256 KB 206 Range lookahead (incl.     │
        │   │         extensionless signed-CDN video/* & large octet-stream responses)         │
        │   ├─► MediaEdgeCache.createSmartDataSourceFactory()                                  │
        │   │     ├── Android TV / Low-RAM (<=400 MB heap): RAM-Direct (0 eMMC writes)         │
        │   │     └── Phones / Tablets: 128 MB SimpleCache w/ 128 KB CacheDataSink             │
        │   ├─► HlsMediaSource.Factory / DefaultMediaSourceFactory                             │
        │   │     ├── Non-IDR keyframes; slice detection only for undelimited AVC              │
        │   │     ├── FastStreamingLoadErrorHandlingPolicy (bounded status retries, mirrors)    │
        │   │     └── EditionHlsMediaSource for mixed HLS (before any sidecar merge)             │
        │   └─► AudioSyncMediaSource (AudioSyncMediaPeriod + AudioOffsetSampleStream)          │
        │         └── Shifts embedded C.TRACK_TYPE_AUDIO (±60m) & C.TRACK_TYPE_TEXT PTS        │
        │             natively at the SampleStream boundary + records first-track PTS skew     │
        │                                                                                      │
        ├──[External Audio Lane(s) — v1.37–v1.40] (online URLs OR local file:// offline sidecar)
        │   ├─► Isolated externalAudioPrefetchManager (4 MB RAM cap, 2× HLS lookahead, 1 worker)
        │   │     + Direct DefaultDataSource.Factory (HTTP/3 + HTTP/2 online; file:// offline)
        │   ├─► AudioOnlyFilteringMediaSource
        │   │     └── Strips VIDEO/TEXT tracks from muxed .m3u8/.mp4/.mkv external audio URLs,
        │   │         exposes unique external track IDs + language/label metadata
        │   └─► ExternalAudioSyncMediaSource (ExternalAudioSyncMediaPeriod)
        │         └── Independent sample-level PTS shifting (±60 min), timeline-safe clamping
        │                                                                                      │
        ├──[Sidecar Subtitles Lane] (SubtitleMediaSourceBuilder)                               │
        │   └─► ProgressiveMediaSource + SubtitleExtractor -> application/x-media3-cues        │
        │                                                                                      │
        ▼                                                                                      │
  A = mergePlaybackSidecars(adjust offsets, keep A's full timeline) ◄─────────────────────────┘
        │
        ├── Optional B: independent DataSource + extractors → EditionHlsMediaSource if HLS
        │   → video/audio/text + optional playlist subtitle → audio/text delay → clip to A
        │   mergeMovieEditions(A, B): adjustPeriodTimeOffsets = true, clipDurations = false
        ▼
  Media3 ExoPlayer (1.11.1)
        ├── DefaultBandwidthMeter (Smart cold-start: 6 Mbps TV / 10 Mbps Phone / 12 Mbps Eth/5G)
        ├── EditionTrackSelector (DefaultTrackSelector with source-scoped Auto and manual picks)
        ├── DefaultLoadControl (1.25s TTFF / 3.5s rebuffer, 20–45 s window, 12–40 MB heap cap)
        ├── VideoFreezeWatchdog (v1.51: synced DecoderCounters + callback + drops + buffered
        │     deadlock -> 140 ms surface-safe Tier 1/2/3 recovery w/ TextureView & NEXT_SYNC)
        ├── AutoSyncEngine + MkvSyncInspector + SpeechVadAudioProcessor (optional, ON/OFF toggle)
        ├── FrameDropAnalyzer + seamless display refresh-rate matching
        └── CineRenderersFactory extends NextRenderersFactory (EXTENSION_RENDERER_MODE_ON)
              ├── Captions: Media3 TextRenderer with final-period cutoff
              ├── Video: MediaCodec (HW, .low_latency blocked) ──fallback──► NextLib FFmpeg
              └── Audio: MediaCodec / HDMI Passthrough / NextLib FFmpeg
                    └── DefaultAudioSink [SpeechVadAudioProcessor (read-only)] -> AudioVolumeBooster
```

---

### Two editions, one player

`PlayerSheetsHost` opens `EditionPicker` from the audio and resolution sheet. The picker lists movies from the loaded catalogs, accepts a direct URL, or launches the system picker through `MainActivity`. The view model remembers the initiating session and its play/pause state while the file picker is open. TV uses `GetContent` for devices without a working `OpenDocument` picker.

`CinePlayerManager` holds B in memory and exposes its title, loading state, error and any earlier end to the UI. It prepares the combined source at the current position, with A as the first child. A keeps the timeline and history. `EditionSession` stores separate picture, audio and text choices, plus the latest choices on A. Beyond a shorter B it selects A, retaining the mix for a rewind. **Remove B** detaches the second source. Same-session Resume and sidecar changes keep the mix. Loading another session clears it. Generation checks discard late duration, boundary and failure callbacks from superseded loads.

Each movie may contain an inner merge: A with its manual imports and playlist sidecars, B with its own optional playlist subtitle. The outer merge distinguishes A from B. All use `adjustPeriodTimeOffsets = true` and `clipDurations = false`. Only B has a clip ending at A's duration. Text identity includes the edition; an imported subtitle keeps its own ID even when audio imports change the inner indices. Both track sheets use the same selection and expose Off. The independent secondary overlay is separate from Media3's selected text renderer. See [playback details](DECODER_AND_PLAYBACK_ENGINE.md#mix-editions) for validation and track selection.

## 3. Complete Package & Module Inventory

### Application & Entry (`com.example`)
| File | Responsibility |
| :--- | :--- |
| `CineStreamApplication.kt` | Initializes Play Services Cronet HTTP/3 off the main thread, builds shared HTTP/2 `OkHttpClient` (`Dispatcher(32, 12)`, `ConnectionPool(12, 5m)`, `FastDnsResolver`, `DynamicSocksProxyManager`), configures Coil RGB_565 `ImageLoader`, and hooks `onTrimMemory` / `onLowMemory` to evict bitmaps, prefetch RAM, idle sockets, and DNS entries. |
| `MainActivity.kt` | Edge-to-edge Compose host managing Navigation Compose (`ROUTE_HOME`, `ROUTE_PLAYER`), Android 8+ Picture-in-Picture (`onUserLeaveHint`, `PictureInPictureParams` with `-10s`/`Play-Pause`/`+10s` `RemoteAction`s), WireGuard `VpnService.prepare()` consent, SAF JSON sync export/import, external `ACTION_VIEW` video/M3U8 routing, and modal sheets. |

### ViewModel Layer (`com.example.viewmodel`)
| File | Responsibility |
| :--- | :--- |
| `CineStreamViewModel.kt` | Central coordinator wiring `CinePlayerManager`, Room v4 repositories, DataStore preferences, multi-JSON & M3U playlists, XMLTV EPG, external/dual subtitles, offline downloads (forwarding loaded `DownloadExternalAudioCandidate`s from active player sessions & `CollectionDetailSheet` into `DownloadQualitySheet`, and auto-reattaching saved `offline_audio.json` sidecars on `playOfflineDownload` / `playHistoryItem`), multi-account WebDAV/Jellyfin browser, LAN Web Remote server, local Wi-Fi/SAF sync, Sleep Timer, Up-Next countdown, A-B loop, and Smart Auto-VPN failover. |
| `MultiJsonPlaylistState.kt` | Pure `MultiJsonPlaylistReducer` handling multi-feed JSON aggregation, collision-free item ID namespacing, `"All"` vs single-playlist selection, refresh, and removal. |
| `NetworkPrivacyState.kt` | `NetworkPrivacyUiState` modeling Private DNS mode, NordVPN login/key status, 118+ searchable locations, NordLynx WireGuard tunnel state, Smart Auto-VPN Failover, and live Cloudflare route probe results. |
| `V24UiStates.kt` | Immutable UI states for `SecondarySubtitleUiState`, `EpgUiState`, `ChannelZapBannerState`, `WebRemoteUiState`, `LocalNetworkUiState`, `DownloadsUiState`, and `SyncBackupUiState`. |

### Playback, Network, VPN & Ecosystem Engines (`com.example.player`)
| File | Responsibility |
| :--- | :--- |
| `EditionMediaSource.kt` | Validates B, builds its independent video, audio and subtitle sources, limits B to A's duration and merges it with A. `ClippedEditionLoaders` counts pending HLS captions and playlist files when determining whether B has reached that limit. |
| `EditionHlsMediaSource.kt` | Resets a mixed movie's HLS streams when a retained rendition takes over timestamp adjustment, including when only its subtitles remain selected. |
| `EditionTrackSelector.kt` | Resolves stable picture, audio and subtitle identities, preserves Off, scopes Auto to one edition and restores A's choices when B ends or is removed. |
| `CinePlayerManager.kt` | Media3 `ExoPlayer` (`1.11.1`) wrapper owning `NextRenderersFactory` (`EXTENSION_RENDERER_MODE_ON`), `AudioSyncMediaSource`, `ExternalAudioMediaSource`, `AdaptiveHttpDataSourceFactory`, `ParallelPrefetchDataSource`, `MediaEdgeCache`, `AudioVolumeBooster`, `FrameDropAnalyzer`, `VideoFreezeWatchdog`, `HdrToneMappingEngine` + `HdrToneMapGlEffect`, `AutoSyncEngine`, `SpeechVadAudioProcessor`, `QuicThroughputWatchdog`, stabilized TV ABR (`25 s` quality-increase hold, `0.65f` bandwidth fraction, HD panel cap), multi-tier HW↔FFmpeg recovery, `TextureView` HWC deadlock fallback, Multi-CDN failover, and `AnalyticsListener` telemetry. |
| `HdrToneMappingEngine.kt` | Inspects display HDR capabilities (`HDR10`, `HLG`, `Dolby Vision`) and incoming video color info (`BT.2020`, `ST2084` PQ, `HLG`, Dolby Vision) to decide when to engage native HDR passthrough vs SDR tone mapping so non-HDR TVs and phones render natural colors without washed-out highlights or green/purple Dolby Vision tint. |
| `HdrToneMapGlEffect.kt` | OpenGL ES 3.0 Media3 `GlEffect` / `BaseGlShaderProgram` performing real-time PQ/HLG EOTF linearization, BT.2020 → BT.709 gamut conversion, and Reinhard/ACES-style luminance tone mapping directly on the GPU frame pipeline when SDR tone mapping is active. |
| `VideoFreezeWatchdog.kt` | **v1.51** dual-signal video freeze & buffered-deadlock detector plus 3-tier HW (+ SW) recovery state machine evaluated on the `500 ms` progress loop. Verifies synced `videoDecoderCounters.ensureUpdated()` rendered/dropped counts alongside `VideoFrameMetadataListener` callbacks, catches `>= 3 s` silent freezes (`minAudioProgressMs = 2 s`), `< 2.0 × speed` fps stray-frame slideshows, callback-masked drop-chokes, and `>= 6 s` buffered decoder deadlocks (`>= 5 s` buffered in RAM), and escalates `SOFT_SURFACE_RESYNC` (`+500 ms` `NEXT_SYNC`) → `HARD_HARDWARE_RESET` (`TextureView` + cache bypass + `+1 s`) → `FALLBACK_TO_SOFTWARE` (blocklist `lastKnownHwVideoDecoderName` + NextLib FFmpeg + `+1 s`), plus `SOFTWARE_HARD_RESET` (`+2 s`), `140 ms` surface-ready wait, `4.5 s` cooldown, 4-attempt consecutive budget (forgiven after `90 s` healthy playback or user seek), and 16-recovery lifetime cap. |
| `AutoSyncEngine.kt` | **v1.49–v1.50** automatic Audio/Subtitle/Lip-Sync engine combining container MKV inspection (`MkvSyncInspector`), live `±15 s` speech-to-subtitle Pearson cross-correlation (`SpeechVadAudioProcessor`, `90 s` / `1,800 × 50 ms` bin ring buffer, `MIN_ANALYZE_SECONDS = 16`, `MIN_SUBTITLE_CUES = 4`, `MIN_ACTIONABLE_OFFSET_MS = 300 ms`), live A/V clock skew, and Bluetooth A2DP/LE Audio latency detection. Includes `AutoSyncAlertPolicy` (`AUTO_DISMISS_MS = 6_000L`, `BANNER_MIN_DRIFT_MS = 500L`, `BANNER_MIN_CONFIDENCE = 80`, `BANNER_MIN_CORRELATION_R = 0.35f`, `BANNER_MIN_CUES = 6`, `BANNER_MIN_MKV_DELTA_MS = 5_000L`, stable `"DRIFT_DETECTED"` / `"CONTAINER_WARNING"` keys), persistent `autoSyncEnabled` toggle, and one-tap **Apply** / **Dismiss** / **Turn Off** actions. |
| `MkvSyncInspector.kt` | Pure-Kotlin HTTP `206 Range` (or local file) EBML/Matroska head + tail-tag auditor (reads only the first 64 KB `Info`/`Tracks` and final 64 KB `Tags` = 128 KB total) parsing `TimecodeScale`, `Duration`, `DefaultDuration`, `CodecDelay`, `Language`, `Name`, and `mkvmerge` `DURATION`/`NUMBER_OF_FRAMES` tags to detect `24.000 vs 23.976 fps`, `23.976 vs 24.000 fps`, `25.000 PAL vs 23.976 fps` drift, and track duration deltas before playback stalls. |
| `SpeechVadAudioProcessor.kt` | Zero-allocation, read-only Media3 `BaseAudioProcessor` computing `50 ms` pre-emphasized speech-band RMS energy (`x[n] - x[n-1]`, targeting `300–3400 Hz` voice formants while suppressing LFE rumble) on `PCM_16BIT`/`PCM_FLOAT`, automatically bypassing compressed passthrough (`AC-3`/`E-AC-3`/`DTS`/`TrueHD`) and staying inactive when `captureEnabled = false`. |
| `VideoResizeEngine.kt` | **v1.45** auto-switching `SurfaceView` ↔ GPU-matrix `TextureView` video resize & zoom engine (`resolveSurfaceBackend`, `computeTextureTransformSpec`, `buildTextureMatrix`, `computeSurfaceLayoutSpec`, `applyToPlayerView`). Keeps default HW `Fit` (`100%`) and PiP on zero-copy `SurfaceView`, and routes `Crop`, smart `Cinema` (`max(crop, fit × 1.34)`), `Stretch`, `16:9`, `4:3`, custom zoom (`100%–160%` TV / `1.0×–2.5×` mobile pinch), and Software FFmpeg to a strictly screen-bounded `TextureView` (`player_view_texture.xml`, `MATCH_PARENT` + `RESIZE_MODE_FILL` + `TextureView.setTransform(Matrix)`) immune to Android TV HWC clamping while keeping sibling `exo_subtitles` unclipped. |
| `SubtitlePlacementEngine.kt` | **v1.46** anywhere subtitle placement & dual-opacity engine (`resolveCuePlacement`, `resolveColors`, `buildCaptionStyle`, `applyToSubtitleView`). Transforms Media3 text and bitmap (PGS/VobSub) cues across `4%..96%` X and `6%..94%` Y (9-zone presets, `±2%` nudging, `Left`/`Center`/`Right` alignment, edge-safe `maxWidthFraction`), applies independent foreground text opacity (`20%..100%` with proportional `80%` drop-shadow alpha) and background box opacity (`0%..100%`), and provides live sample preview fallback when silent. |
| `ExternalAudioMediaSource.kt` | Complete external audio URL engine containing `ExternalAudioUrlInspector` (strict `http(s)://` validation, `.m3u8`/`.mpd`/direct extension detection, `Content-Type` sniffing for `.mp3`, `.ac3`, `.eac3`, `.flac`, `.wav`, `.m4a`, and 2 KB `#EXTM3U` peek), `PlaylistAudioResolver` (resolves JSON playlist `PlaylistAudioSpec` lists, deduplicates, selects `default: true` or first track, and extracts initial `delayMs`), `AudioOnlyFilteringMediaSource` (strips foreign video/text tracks from muxed `.m3u8`, tags audio formats with `ext_audio_<id>`), and `ExternalAudioSyncMediaSource` (independent `prepare`/`seekToUs`/`continueLoading`/`discardBuffer`/`bufferedPositionUs` delay translation + `MergingMediaPeriod`-safe `readDiscontinuity()`). |
| `AudioSyncMediaSource.kt` | Container- and codec-agnostic `WrappingMediaSource` (`AudioSyncMediaPeriod` + `OffsetSampleStream`) shifting both embedded `C.TRACK_TYPE_AUDIO` and embedded `C.TRACK_TYPE_TEXT` timestamps across HLS muxed `.ts` segments, HLS demuxed `#EXT-X-MEDIA:TYPE=AUDIO` segments, DASH, MKV, MP4, PCM, FFmpeg, and HDMI passthrough. |
| `StreamingNetworkEngine.kt` | Asynchronous Play Services Cronet HTTP/3 builder (rejecting `PROVIDER_NAME_FALLBACK`), `AdaptiveHttpDataSourceFactory`, `QuicThroughputWatchdog`, `FastDnsResolver` (IPv4-first 5-min cache + DoH), `FastStreamingLoadErrorHandlingPolicy`, and debounced `HEAD` origin + bounded `<= 64 KB` manifest pre-warming (`prewarmMediaManifest`). |
| `ParallelPrefetchEngine.kt` | `HlsSegmentIndex` (resume-aware `#EXTINF` binary search, `#EXT-X-MAP` init + `#EXT-X-KEY` warm-up, extensionless CDN response detection), `StreamingPrefetchEntry`, `ParallelHlsPrefetchManager` (including `forExternalAudio()` 4 MB lane), and `ParallelPrefetchDataSource` (zero-wait chunk 0 streaming + lazy `256 KB` `206 Range` lookahead). |
| `DecoderEngine.kt` | `VideoDecoderMode` (`AUTO`, `HARDWARE`, `SOFTWARE`), `DecoderFallbackHelper`, `.low_latency` WebRTC exclusion, Dolby Vision → HEVC fallback, H.264/lower-res track fallback picker, and `SmartMediaCodecSelector`. |
| `FrameDropAnalyzer.kt` | Rolling 3s `drops/sec` analyzer classifying frame drops into `HEALTHY`, `SEEK_BURST`, `STREAM_PTS_OR_RESYNC`, or `SW_CPU_LOAD`, plus `MediaCodecQueueingPolicy` (selective Android 12+ async vs sync queueing). |
| `NordLynxEngine.kt` | Embedded WireGuard (`com.wireguard.android:tunnel`, `GoBackend`) NordLynx VPN engine with per-app scoping (`includeApplication`), Cloudflare `1.1.1.1`/`1.0.0.1` tunnel DNS, and live Curve25519 peer negotiation. |
| `PrivateDnsAndVpnEngine.kt` | `PrivateDnsMode` (`SYSTEM`, `CLOUDFLARE_1111`, `GOOGLE_8888`), `DohDnsClient` (RFC 8484 wire/JSON over bootstrap IPs), `DynamicSocksProxyManager`, `CredentialVault` (Android Keystore AES-256-GCM encryption), and Cloudflare `/cdn-cgi/trace` probe. |
| `NordVpnApiClient.kt` | Real `api.nordvpn.com` client exchanging Access Tokens for NordLynx private keys + SOCKS5 service credentials, syncing 118+ countries/cities, and selecting lowest-load WireGuard/SOCKS5 endpoints. |
| `SmartVpnFailoverCoordinator.kt` | Pure state coordinator triggering opt-in NordLynx auto-connect only when direct ISP streams hit repeated stalls or fatal network blocks. |
| `CdnMirrorResolver.kt` | Candidate URL builder (explicit mirrors + path-preserving host swaps), disk cache eligibility filter, and device-tier storage caps. |
| `MediaEdgeCache.kt` | Routes Android TV / low-RAM devices to **RAM-Direct** (zero eMMC writes) and phones/tablets to a 128 MB LRU `SimpleCache` with 128 KB buffered `CacheDataSink`. |
| `AudioVolumeBooster.kt` | `AudioBoostMath` (`0%–200%`, `+20 dB`), `LoudnessEnhancer`, and API 28+ `DynamicsProcessing` soft-limiter + Night Mode 4-band dialogue boost Pre-EQ/MBC. |
| `DelayAudioProcessor.kt` | `AudioDelayMath` (unbounded `±60 min` / `±3,600,000 ms` clamping, `ms`/`s`/`m`/`min` numeric parsing, multi-scale label formatting, external-audio anchor-pinned seek realignment math), `SyncTimeUnit`, and legacy `DelayAudioProcessor` PCM helper. |
| `MediaPlaybackService.kt` | Play-compliant `mediaPlayback` foreground service keeping audio alive with lock-screen media controls when Background Audio is toggled on mobile. |
| `SecondarySubtitleEngine.kt` | Parses `.srt` and `.vtt` caption files into timestamped cue lists and renders synchronized dual subtitles at the top of the player. |
| `SubtitleHelper.kt` | Resolves local/remote `.srt`, `.vtt`, `.ass`, `.ssa`, `.ttml` URIs, shifts timestamps, and exposes `SubtitleMediaSourceBuilder` (`ProgressiveMediaSource` + `SubtitleExtractor` → `application/x-media3-cues`) for HLS sidecar subtitles. |
| `JsonPlaylistParser.kt` | Streaming 4 MB-capped JSON catalog parser supporting Movies, **Movie Collections** (nested `movies[]` & flat `"collection"` grouping), nested/flat Series, categories, mirrors, inherited HTTP headers, subtitles, **external audio URLs (`PlaylistAudioSpec`)**, and IMDb IDs. |
| `M3uPlaylistParser.kt` | `#EXTM3U` / `#EXTINF` parser supporting `tvg-logo`, `tvg-id`, `group-title`, and `#EXTM3U url-tvg` EPG auto-discovery. |
| `XmltvEpgParser.kt` | Counts each accepted programme once. The separate lookup index includes channel IDs and display aliases. Channel rows observe guide changes and a shared one-second clock. |
| `TransportStreamExtractors.kt` | Peeks up to 128 TS packets without consuming input. For undelimited AVC, enables slice detection and attaches non-picture prefixes to the following picture. Used by standalone TS and the primary and external HLS sources. |
| `TransportObservations.kt` | Associates a negotiated protocol with the current media origin. Resets on source change. |
| `YouTubePlayerSurfaceHost.kt`, `YouTubeHandoff.kt` | Distinguish readiness from playback. On provider error or startup timeout, release the WebView; Retry creates a fresh player. Offer a YouTube link or QR when the OS has no working handler. |
| `ImdbMetadataClient.kt` | Extracts `tt\d+` IMDb IDs and hydrates poster artwork, ratings, and release years asynchronously (including every individual film inside Movie Collections). |
| `LocalNetworkClient.kt` | Multi-account cloud/LAN media browser implementing RFC 4918 WebDAV `PROPFIND` (with same-origin redirect preservation, cross-origin `Authorization` stripping, XXE-disabled multi-`propstat` XML parsing, byte-for-byte UTF-8 Basic Auth, sibling subtitle auto-discovery, and connection testing) plus Jellyfin REST API browsing. |
| `OfflineDownloadManager.kt` | Zero-permission app-private downloader (`filesDir/offline_downloads/`) with **8× parallel HLS** (AES-128, `#EXT-X-MAP`, `#EXT-X-BYTERANGE`, separate `#EXT-X-MEDIA:TYPE=AUDIO`) and **4× multi-chunk `206` progressive** engines, `download_state.json` checkpoint resume, automatic network-off & Wi-Fi ↔ Cellular recovery, Multi-Quality × Multi-Audio probing (`inspectDownloadOptions` + `mergeExternalAudioOptions`), and resumable external audio sidecar bundling (`ext_audio/` + canonical-path-checked `offline_audio.json`). |
| `DownloadDiagnostics.kt` | Classifies offline download failures (HTTP status, TLS/DNS/socket errors, disk space, manifest parse errors) into actionable user-facing diagnostics and retry hints. |
| `MediaFormatDetector.kt` | Format detection, URL validation, title inference, and Media3 MIME mapping. |
| `PlayerNetworkStats.kt` | Immutable telemetry snapshot (`PlayerNetworkStats`) including `VideoHealth`, `VideoFreezeWatchdog` recovery tier/count, and `AutoSync` status plus human-readable formatters (`PlayerStatsFormatter`). |
| `SeekBarScrubEngine.kt` | Touch drag and progressive D-pad hold scrubbing math (`±1m → ±2m → ±5m → ±10m`). |

### Phone-to-TV Web Remote (`com.example.remote`)
| File | Responsibility |
| :--- | :--- |
| `LocalWebRemoteServer.kt` | Embedded LAN HTTP server (`ServerSocket`) with constant-time 6-digit session PIN authentication, mobile web UI, push endpoints (stream URL, JSON/M3U playlist, **external audio URL `load_audio`**, subtitle, EPG URL, NordVPN key), and local Wi-Fi Sync (`/api/sync/export`, `/api/sync/import`). |
| `QrCodeMatrixGenerator.kt` | Pure-Kotlin QR code generator rendering scannable `http://<lan-ip>:<port>` pairing matrices on Canvas with zero external barcode dependencies. |

### Data Persistence (`com.example.data` — 9 files)
| File | Responsibility |
| :--- | :--- |
| `AppDatabase.kt` | **Room v4** SQLite database with automatic migrations (`MIGRATION_1_2`, `MIGRATION_2_3`, `MIGRATION_3_4`) containing `media_history`, `favorites`, `offline_downloads`, and multi-account `network_servers` (non-unique `(baseUrl, serverType)` index). |
| `MediaHistoryEntity.kt` / `MediaHistoryDao.kt` / `MediaHistoryRepository.kt` | Stores watch history, exact resume timestamps, series/collection/episode keys, audio/subtitle delay offsets per video, and pinned streams. |
| `ContinueWatchingHelper.kt` | Deduplicates in-progress items per series/collection, filters finished/unstarted entries, formats `S1 E3` codes, remaining minutes, and `Watched` status. |
| `FavoriteAndSearch.kt` | `FavoriteRepository` and `GlobalSearchEngine` unifying instant search across Watchlist, JSON Catalogs (including individual Collection films with preserved `externalAudios`), M3U Live TV, Offline Downloads, and History. |
| `V24EntitiesAndDaos.kt` | Room entities & DAOs for `FavoriteItemEntity`, `OfflineDownloadEntity`, and `NetworkServerEntity` (NAS credentials encrypted via `CredentialVault`). |
| `DeviceSyncSnapshot.kt` | `DeviceSyncCodec` serializing/deserializing credential-free JSON snapshots for Phone ↔ TV Wi-Fi sync and SAF backup/restore (explicitly excluding VPN keys and NAS passwords). |
| `SubtitlePrefsRepository.kt` | Jetpack DataStore (`Preferences`) storing subtitle appearance (size, color, background, 9-zone preset, `X%`/`Y%`, horizontal alignment, independent text & box opacity), multi-JSON URLs, volume boost, aspect ratio, Stats toggle, decoder/transport modes, DNS/VPN settings (Keystore-encrypted), background audio, Night Mode, preferred audio/subtitle languages, seek interval, EPG URL, Up-Next auto-play, and `autoSyncEnabled`. |

### UI & Editorial Design System (`com.example.ui`)
- **Theme (`ui/theme/`):**
  - `Color.kt`: Warm carbon surfaces (`#09090B`, `#121215`, `#1A1A1F`, `#24242A`), hairline outlines (`#2C2C34`, `#1F1F26`), warm ivory ink (`#F4F1EA`), stone secondary (`#A09D96`), projector tungsten gold (`#E8A435`), steel cyan (`#7CB7E8`), sage emerald (`#47B881`), and vermilion (`#E05252`).
  - `Type.kt`: Local bundled **Fraunces** (`R.font.fraunces`) for display/headlines, **DM Sans** (`R.font.dm_sans`) for titles/body/actions, and **JetBrains Mono** (`R.font.jetbrains_mono`) for telemetry/tags/timestamps.
  - `Theme.kt`: Material 3 `CineStreamDarkColorScheme` + crisp editorial `CineStreamShapes` (`4dp` / `8dp` / `12dp` / `16dp` / `22dp`).
- **Home (`ui/home/`):** `HomeScreen.kt` (editorial hero reading `BuildConfig.VERSION_NAME`, unified hairline-divided Stream Dock, adaptive 2-column TV vs single-column phone layout), `ContinueWatchingRow.kt` (16:9 cinema stills), `HomeV24Sections.kt` (Quick Tools, Global Search, poster-backed Watchlist), `JsonPlaylistUi.kt`.
- **Player (`ui/player/` — 26 files):** `PlayerScreen.kt` (orchestrates player lifecycle, key events, and state wiring), `PlayerVideoSurfaceHost.kt` (lifecycle-managed `SurfaceView` ↔ GPU-matrix `TextureView` `PlayerView` host applying `VideoResizeEngine` transforms & `SubtitlePlacementEngine`), `PlayerHudOverlays.kt` (top/bottom bars, gesture HUDs, non-sticky 6s `AutoSyncBanner`, aspect HUD, stats overlay), `PlayerSheetsHost.kt` (modal sheet host for `AudioQualitySheet`, `TracksSheet`, `SubtitleSheet`, `TvResizeControlPanel`, `SubtitlePositionPanel`, and `DownloadQualitySheet`), `AutoSyncSection.kt`, `SubtitlePositionPanel.kt`, `TvResizeControlPanel.kt`, `NetflixPlayerTransport.kt`, `AudioQualitySheet.kt`, `NetflixPlayerHelpers.kt`, `PlayerControlsOverlay.kt`, `PlayerOverlaysV24.kt`, `PlayerStatsOverlay.kt`, `CinemaSeekBar.kt`, `PlayerGestures.kt`, `VolumeBoostUi.kt`, `TracksSheet.kt`, `SubtitleSheet.kt`, `CollectionDetailSheet.kt`, `DownloadQualitySheet.kt`, `SeriesDetailSheet.kt`, `JsonPlaylistSheet.kt`, `M3uPlaylistSheet.kt`, `NetworkPrivacySheet.kt`, `DownloadsSheet.kt`, `LocalNetworkSheet.kt`.
- **Remote & Shared (`ui/remote/`, `ui/components/`, `ui/icons/`):** `WebRemoteDialog.kt`, `PosterMediaCard.kt`, `FormatBadge.kt`, `LocalFilePicker.kt`, `TvUtils.kt`, and 3 compact local vector icon sets (`ExtendedRoundedIcons.kt`, `ExtendedOutlinedIcons.kt`, `ExtendedAutoMirroredIcons.kt` replacing the ~15 MB `material-icons-extended` DEX).

---

## 4. State-Frequency Isolation Pattern

To keep Compose frame times under 4 ms on low-RAM Android TVs:
1. **`CinePlayerManager.state: StateFlow<PlayerPlaybackState>`** — Emits only on discrete transitions (play/pause, buffering, tracks, decoder, error, `surfaceResetToken`).
2. **`CinePlayerManager.progressState: StateFlow<PlaybackProgressState>`** — Emits every 500 ms and is collected **only** inside leaf timeline composables (`PlayerTimestampBadge`, `PlayerIsolatedSeekBar`, `DualSubtitleOverlay`).
3. **`CinePlayerManager.networkStats: StateFlow<PlayerNetworkStats>`** — Polled **only** when Stats for Nerds is enabled (strictly 0% overhead when hidden).

---

## 5. Deterministic Resource Lifecycle

When leaving native playback without background audio:
1. Persist exact playback position + per-video audio/subtitle delay to Room v4.
2. Execute `CinePlayerManager.stopAndTrimBuffers()`:
   - Cancel deferred preparation and pending recovery, save the last progress sample and reset both prefetch sessions.
   - Set `player.playWhenReady = false` and detach frame metadata callbacks.
   - Call `player.stop()` **before** `player.clearVideoSurface()` to stop the decoder while its output is still valid.
   - Call `player.clearMediaItems()`, `allocator.trim()` and `volumeBooster.release()`.
3. Return to `HomeScreen`. For an in-player decoder change, retain the stationary surface on ARM TVs, low-RAM TVs and API 29 or older. Modern native x86_64 TVs with sufficient memory can also register NextLib video.
