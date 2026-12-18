# Decoder, transport and playback engine

## Mix editions

`CinePlayerManager` prepares one ExoPlayer with two seekable, single-period movies. The outer `MergingMediaSource` aligns period offsets; the first movie (A) owns the timeline. `FilteringMediaSource` exposes B's video, audio and text. B uses its own HTTP request properties, extractors and load policy, with the existing bandwidth meter and delay controls. A's external audio and subtitle sources stay inside A's merge.

* **Validation:** Wait for known positive durations after any placeholder timeline. Reject live, dynamic, non-seekable and multi-period sources. From 1.56, check each source independently; there is no running-time tolerance. A 25-second preparation timeout, unsupported B or a failed combined load returns to A at the current position.
* **Different lengths:** `CheckedEditionSource` reports B's own duration before `ClippingMediaSource` limits B's samples to the end of A. This also applies when all three tracks come from B. The outer merge does not clip A. For a shorter B, `EditionSession` retains the requested mix and A's latest choices separately. A repeatable `PlayerMessage` on the media clock reselects A at B's end. B remains attached, with its rows hidden until the viewer rewinds into the shared time. If A has no audio or captions, the corresponding renderer goes silent or blank.
* **Transport:** For a seek into A's remaining time, select A before seeking, so an exhausted B cannot force an earlier keyframe. Reconcile the effective tracks on discontinuities, preparation and progress updates, including paused seeks and replay. Cancel the message when the source changes. Ignore old callbacks by generation so a late timeline cannot affect another session.
* **Manual selection:** Media3 prefixes group and format IDs with a child index. Only the outer index identifies the edition. Match the original group, format and track properties again after re-preparing, rather than relying on a language, resolution or old group position. Retain A's last selections while playing B.
* **Captions:** Capture A's actual text selection on attachment. A null text pick means Off, even with forced/default tracks and language changes. `EditionTrackSelector` resolves an exact supported track or masks text scoring for that pass. It avoids a text override that Media3 would reapply after selection when B ends. Number duplicate labels in the UI. Manual imports are tagged `ext_sub_…` and stay with A. A newly imported file selects itself and resets the caption delay. B's optional JSON subtitle is merged inside B; a load error can retry once without that file. B's HLS WebVTT is transcoded during extraction. The timestamp shifter wraps B including its playlist captions, but wraps only A's embedded tracks; supported A sidecars already use a shifted copy.
* **HLS track changes:** Switching to B's picture can leave A's audio in charge of timestamps. Switching to B's sound as well may leave just A's WebVTT. Media3 1.11.1 resets the shared timestamp adjuster when the first enabled rendition changes. An already active rendition can retain an extractor or a pending wait on the old adjuster, stalling playback. `EditionHlsMediaSource` wraps each mixed HLS movie before any sidecars or outer merge. Its period follows Media3's group order, using `primaryTrackGroupId` for muxed tracks. When an already enabled rendition becomes first, it deselects that movie's streams once, then reselects at the same position. Simply clearing the stream-retention flags leaves queued HLS chunks behind. Recheck this behavior when upgrading Media3.
* **Captions selected after buffering:** When B audio has buffered through A's end, the default composite loader can report the clip complete even as a newly selected B subtitle is loading. `ClippingMediaPeriod` then turns the first empty read into a permanent end of stream. `ClippedEditionLoaders` reports the earliest buffered position of all enabled loaders that still have data to load, including text. It applies only to the HLS and playlist subtitle composites inside B. Media3 still schedules loading and A owns the clock.
* **Last cue:** Clipping B prevents samples starting after A's end, but a cue can start inside the clip and last beyond it. Media3 1.11.1 passes the final period end only to a `TextRenderer` instance. `CineRenderersFactory` exposes that renderer directly, rather than through NextLib’s offset wrapper. The upstream subtitle offsets still apply. `PlayerScreen` hides both caption layers at `STATE_ENDED` and keeps the choices for replay.
* **Auto:** `EditionTrackSelector` scopes Media3's scoring to the selected edition without hiding supported tracks in the other edition. Auto keeps the normal bitrate, codec and display constraints. The HDR classifier and decoder recovery use the selected video source. Manual selection can request a supported quality outside the Auto cap. On `c2.goldfish.h264.decoder`, changing frame dimensions requires recreating that codec to avoid partially stale pictures.
* **Sync:** A single player clock handles pause and seek. Use audio delay for a fixed timing offset. A drifting edit or a missing scene requires a matched copy. Mixing two remote movies may increase data use, especially with muxed segments.
* **Paused previews:** The API 35 Ranchu phone workaround limits NextLib's FFmpeg video decoder to two frame threads. This bounds the queue of reordered pictures left after an AVC seek. Compare the displayed counter and the playback clock separately in the [1.57 measurements](RELEASE-v1.57.md#verification).

**v1.54 changes:** A transport setting selects a preferred client. The Stats label comes from OkHttp responses or Cronet completion events at the media origin. A connection may negotiate HTTP/1.1 even with Cronet enabled. See [architecture](ARCHITECTURE.md) for the startup and teardown sequence. Older tuning notes below describe the v1.51 baseline.

CineStream v1.51 combines a self-healing **HTTP/3 (QUIC) Cronet + HTTP/2 OkHttp + Live-Streaming Parallel Prefetch + Embedded WireGuard NordLynx** networking stack with a hybrid **Hardware MediaCodec + NextLib Native FFmpeg** playback pipeline built on **AndroidX Media3 (`1.11.1`)**, **Play Services Cronet (`18.1.1`)**, **NextLib (`1.11.1-0.16.0`)**, and **`com.wireguard.android:tunnel` (`GoBackend`)**. It integrates v1.51's overhauled **Silent & Slideshow Video Freeze Auto-Recovery (`VideoFreezeWatchdog` + surface-ready sequencing + `TextureView` HWC escape + forward keyframe hop)**, **HDR10 / Dolby Vision SDR Tone Mapping (`HdrToneMappingEngine` + `HdrToneMapGlEffect`)**, **Android TV Multi-Codec & ABR Stabilization**, v1.49–v1.50's **Automatic Audio/Lip-Sync/Subtitle Drift Detector (`AutoSyncEngine`, `MkvSyncInspector`, `SpeechVadAudioProcessor`, `AutoSyncAlertPolicy`, persistent ON/OFF toggle, and embedded subtitle `SampleStream` shifting)**, v1.48's **Android 9 TV cold-launch safety**, v1.46's **Anywhere Subtitle Placement & Dual-Opacity `SubtitlePlacementEngine`**, v1.45's **Auto-Switching `SurfaceView` ↔ GPU-Matrix `TextureView` `VideoResizeEngine`**, v1.43–v1.44's **Netflix-Style Center Transport & Unified `AudioQualitySheet`**, v1.42's **Direct Signed CDN & Active-Mirror-First Multi-CDN Failover**, v1.40 speed optimizations, unbounded `±60 min` external audio sync, and an 8×/4×→1× resumable offline download engine with external audio bundling.

---

## 1. Adaptive Network Transport & Self-Healing QUIC (`StreamingNetworkEngine.kt`)

### A. Asynchronous Play Services Cronet (HTTP/3 QUIC + TLS 1.3 + BBR)
On Android 9 TVs, stock `HttpURLConnection` drops to OpenSSL TLS 1.2 + TCP CUBIC (suffering TCP Head-of-Line stalls over Wi-Fi). `CineStreamApplication.onCreate()` asynchronously initializes Chromium's Cronet engine via Google Play Services (`play-services-cronet:18.1.1`):
- **Strict `PROVIDER_NAME_FALLBACK` Exclusion:** Explicitly skips Cronet's Java `HttpURLConnection` wrapper so non-GMS devices stay on our faster **HTTP/2 `OkHttpDataSource`**.
- **Zero-Delay Dynamic Switching (`AdaptiveHttpDataSourceFactory`):** Launches immediately on HTTP/2 OkHttp and seamlessly routes new requests to Cronet HTTP/3 once ready, synchronizing all custom headers (`Referer`, `Authorization`, `Origin`, `User-Agent`) across both factories.
- **Bounded Resources:** 4-thread daemon pool (`CineStream-Net`) and `HTTP_CACHE_DISABLED` to avoid duplicate RAM/disk caching.

### B. RAM-Hit-Immune `QuicThroughputWatchdog`
Some ISPs throttle UDP port 443 (QUIC) while leaving TCP 443 (HTTP/2) fast. `QuicThroughputWatchdog`:
- Monitors pure `BandwidthMeter` socket samples (ignoring `1 ms` RAM prefetch hits) and mid-playback rebuffer stalls.
- Demotes Cronet HTTP/3 → IPv4-first **HTTP/2 TCP** after 3 slow windows (`< 2.5 Mbps`) or `>= 2` stalls at `< 2.5 Mbps` (or QUIC I/O errors), immediately reconnecting at the exact millisecond.
- Users can also override transport persistently in **Tracks → Network Transport (`Auto` / `HTTP/2` / `HTTP/3`)**.

### C. Fast IPv4-First DNS Cache + Encrypted DoH (`FastDnsResolver` + `DohDnsClient`)
- 5-minute TTL bounded DNS cache (128 hosts, cleared on `onTrimMemory`), sorting `Inet4Address` before `Inet6Address` while preserving IPv6-only networks.
- 1-tap encrypted DNS-over-HTTPS via direct bootstrap IPs (**Cloudflare `1.1.1.1` / `1.0.0.1`** or **Google `8.8.8.8` / `8.8.4.4`**) to bypass ISP DNS blocking without root.

### D. Embedded WireGuard NordLynx (`NordLynxEngine.kt`) & Smart Auto-VPN Failover
- Exchanges your NordVPN Access Key via `NordVpnApiClient` (`api.nordvpn.com`) for a Curve25519 `nordlynx_private_key`, stored encrypted in **Android Keystore AES-256-GCM** (`CredentialVault`).
- Syncs **118+ live NordVPN countries & cities**, selects the lowest-load `wireguard_udp` server + public key, and opens a per-app WireGuard tunnel (`GoBackend`, `includeApplication`) with Cloudflare `1.1.1.1` DNS inside CineStream—zero external VPN apps required.
- **`SmartVpnFailoverCoordinator`:** When enabled, plays over direct ISP first and auto-connects NordLynx only if a stream hits repeated low-bandwidth stalls or fatal network blocks.

### E. Origin + Manifest Pre-Warming & Fast Transient Recovery (v1.40)
- **Cold-Start Bitrate Seeding:** `6 Mbps` (TV Wi-Fi), `10 Mbps` (Phone Wi-Fi), `12 Mbps` (Ethernet/5G), `5 Mbps` (4G).
- **Faster Time-To-First-Frame & Rebuffer Recovery (`CinePlayerManager`):** `BUFFER_FOR_PLAYBACK_MS = 1_250` (down from `2_500`) and `BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 3_500` (down from `6_000`) cut cold-start wait in half while preserving the `20–45s` jitter cushion and strict `12–40 MB` heap cap.
- **Debounced Origin + Manifest Pre-Warming (`StreamingNetworkEngine.prewarmMediaManifest`):** Warms `scheme://host[:port]/` (60s cooldown) AND performs a bounded `<= 64 KB` background `GET` (with inherited custom headers) on upcoming `.m3u8`/`.mpd` manifests when opening Series/Collection sheets, during the 10-second Up-Next countdown, when scheduling the next episode/collection film, and for all remote external audio URLs right before `player.prepare()`.
- **`FastStreamingLoadErrorHandlingPolicy`:** Retries transient Wi-Fi/5xx errors in `500 ms → 1200 ms → 2500 ms → 4000 ms`; fails fast (`C.TIME_UNSET`) on permanent 4xx / parser errors so Multi-CDN mirror failover triggers immediately.

---

## 2. Live-Streaming Parallel Prefetch Engine (`ParallelPrefetchEngine.kt` — v1.40)

- **Resume-Aware HLS Playlist Teeing + `#EXT-X-MAP` / `#EXT-X-KEY` Prefetching (`HlsSegmentIndex`):** Intercepts `.m3u8` responses inline with 0 ms delay, parses `#EXTINF` cumulative timestamps to binary-search directly to `targetStartPositionMs` on Continue Watching resumes (skipping segments `0..N-1`), and automatically prepends fMP4 `#EXT-X-MAP` init segments and non-`NONE` `#EXT-X-KEY` encryption keys (marked auxiliary so rolling window eviction never drops them).
- **Focused Bounded Concurrency:**
  - **Android TV:** `2×` parallel lookahead, `<= 14 MB` total RAM cap, `12 MB` single-segment ceiling.
  - **Mobile / Tablet:** `3×` parallel lookahead, `<= 28 MB` total RAM cap, `16 MB` single-segment ceiling.
  - **Isolated External Audio HLS Lane (`ParallelPrefetchConfig.forExternalAudio()`):** Dedicated `externalAudioPrefetchManager` (`2×` lookahead, `<= 4 MB` RAM cap, `2 MB` single-segment cap, 1 worker) so external `.m3u8` dubs prefetch in parallel without ever colliding with the primary video's manifest index or RAM budget.
- **Streaming handoff (`StreamingPrefetchEntry`):** ExoPlayer can claim a segment and read its chunks before the entire segment has downloaded. From 1.56, a live reader and the completed cache claim the bytes under the same lock. If the reader wins, the worker leaves the chunks with it. If the worker wins, a stale reference can no longer return headers for an empty stream. `acquireSegment` checks the completed cache again, then loads directly on a miss. `AudioBoostAndOptimizationTest` exercises both orderings.
- **Dedicated Audio Lane & Anti-Starvation:** Demuxed audio segments prefetch on an isolated lane; during seeks or low buffer (`< 8s`) lookahead drops to `1×` foreground-first; during software FFmpeg decoding, prefetch concurrency throttles automatically to preserve CPU headroom.
- **Zero-Wait Progressive `206 Range` Streaming + Extensionless CDN Acceleration (v1.40):**
  - Streams chunk 0 live from the open HTTP socket with **zero blocking drain** (eliminating 1.5–2 MB synchronous waits during MP4 `moov` / MKV `Cues` header probes and rapid seeks) and lazily triggers parallel `206 Content-Range` lookahead (`2×` TV / `3×` Mobile) only after `256 KB` of sustained sequential reading.
  - Automatically promotes extensionless / signed-CDN URLs (e.g., TorBox, WebDAV redirects, R2/S3 presigned links) via query-param extension hints (`?filename=*.mkv`) OR response headers (`Accept-Ranges: bytes` + `Content-Type: video/*` or `application/octet-stream >= 8 MB`) into `confirmedRangeProgressiveUrls` for full parallel range acceleration.

---

## 3. Hybrid Hardware + Native FFmpeg Decoding (`NextRenderersFactory` & `DecoderEngine.kt`)

```kotlin
private val renderersFactory = NextRenderersFactory(context)
    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
    .setEnableDecoderFallback(true)
    .setMediaCodecSelector(smartMediaCodecSelector)
    .setAllowedVideoJoiningTimeMs(5_000L)
```

### Renderer Chain
1. **`MediaCodecVideoRenderer` (GPU Hardware):** Primary path for battery-efficient 1080p/4K60 playback.
2. **`FfmpegVideoRenderer` (NextLib Native FFmpeg):** The APK includes ARM64, ARMv7a and x86_64 native code. ARM TVs, low-RAM TVs and API 29 or older keep platform video decoding. FFmpeg audio remains available on those devices.
3. **`MediaCodecAudioRenderer` + `FfmpegAudioRenderer`:** Decodes platform AAC/Opus/MP3 plus native FFmpeg **DTS (`dca`), AC-3, E-AC-3, TrueHD, FLAC, ALAC, Vorbis, and Opus**—with bidirectional audio sync applied upstream at the `SampleStream` boundary (`AudioSyncMediaSource`) so both PCM and HDMI passthrough stay locked.

### Zero-Recreation FFmpeg Handoff (`SmartMediaCodecSelector`)
- **Explicit Software Mode (`VideoDecoderMode.SOFTWARE`):** Returns an empty platform list when `FfmpegLibrary.isAvailable()` is true so `MediaCodecVideoRenderer` yields directly to `FfmpegVideoRenderer` at the exact timestamp without recreating `ExoPlayer`.
- **`.low_latency` WebRTC Codec Exclusion:** Strips `c2.qti.hevc.decoder.low_latency` and similar low-latency call codecs that lack B-frame support and crash on VOD HDR10 streams.
- **Dolby Vision & HDR10 SDR Tone Mapping (`HdrToneMappingEngine.kt` & `HdrToneMapGlEffect.kt`):** Appends `video/hevc` decoders for `video/dolby-vision` tracks so Profile 7/8 rips play on non-DV displays via their HEVC base layer, and detects display HDR capability (`HDR10` / `HLG` / `Dolby Vision`) to engage an OpenGL ES 3.0 BT.2020/PQ/HLG → BT.709 SDR tone-mapping shader (`HdrToneMapGlEffect`) whenever an SDR TV or phone plays HDR10/DV video—eliminating washed-out gray highlights and green/purple Dolby Vision color shifts.
- **TV Multi-Codec & ABR Stability (`CinePlayerManager.kt`):** Keeps `EXTENSION_RENDERER_MODE_ON` (never `PREFER`) so Amlogic/MediaTek hardware `MediaCodec` decoders claim standard H.264/HEVC surfaces first without `FfmpegVideoRenderer` `BufferQueueProducer` contention, and stabilizes `AdaptiveTrackSelection.Factory` (`minDurationForQualityIncreaseMs = 25_000`, `bandwidthFraction = 0.65f`) plus native HD panel resolution capping on 720p TVs to eliminate rapid `1080p ↔ 480p` codec resets.
- **Surface handoff:** Stop the active decoder before clearing the surface. On devices supporting live decoder changes, `surfaceResetToken` lets `PlayerVideoSurfaceHost` create a new output. Stationary-surface devices retain their existing output during recovery.

---

## 4. Frame-Drop Diagnostics & Selective Async Queueing (`FrameDropAnalyzer.kt`)

- **Root-Cause Classification (`FrameDropAnalyzer`):** Tracks rolling 3-second `drops/sec` alongside seek/start grace windows and active decoder type:
  - **`HEALTHY`:** Steady playback with zero or negligible drops.
  - **`SEEK_BURST`:** Harmless burst during initial stream join or seeks.
  - **`STREAM_PTS_OR_RESYNC`:** Drops under hardware decoding indicating malformed origin timestamps (PTS gaps), VFR jitter, or segment discontinuities on the URL/origin side.
  - **`SW_CPU_LOAD`:** Sustained drops under software FFmpeg decoding indicating CPU saturation (resolved by switching to HW or a lower resolution/H.264 track).
- **Selective MediaCodec Queueing (`MediaCodecQueueingPolicy`):** Keeps synchronous queueing on Qualcomm Snapdragon Codec 2.0 devices prone to async race crashes, while allowing Android 12+ asynchronous queueing where safe (`Async`/`Sync` shown in Stats for Nerds).
- **Display Refresh-Rate Matching:** Uses `C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS` to reduce 24fps→60Hz pulldown judder without black-screen HDMI mode switches.

---

## 5. Multi-Tier Automatic Decoder Recovery Chain

1. **Step 0:** Set `bypassEdgeCacheForSession = true` and add the failed codec name to `sessionBlockedCodecs`.
2. **Tier 1A (HW failed in `AUTO`):** Switch to `VideoDecoderMode.SOFTWARE` (native FFmpeg 10-bit), reset `surfaceResetToken`, and resume at the exact millisecond.
3. **Tier 1B (SW failed first in `AUTO`):** Switch to `VideoDecoderMode.HARDWARE` with cache bypassed.
4. **Tier 2 (Both HW & SW failed on current adaptive track):** `DecoderFallbackHelper.pickCompatibleFallbackTrack()` prefers an untried H.264 (`video/avc`) track or the next lower resolution below the failing height.
5. **Tier 3 (`PlayerErrorCard`):** Displays the exact failing codec and offers 1-tap **Switch to Software/Hardware**, **Skip Segment (+5s)**, **Retry**, **Try as HLS**, and **Back**.

---

## 6. Audio DSP, Lip-Sync Delay, Subtitles & Playback Comfort

### A. Volume Boost (`0%–200%`) & Night Mode (`AudioVolumeBooster.kt`)
- **0%–100%:** Native `player.volume` scaling (`0.0f..1.0f`).
- **101%–200%:** `LoudnessEnhancer` (`+0` to `+2000 mB` / `+20 dB`) paired with an API 28+ `DynamicsProcessing` soft-limiter (`-1.0 dB` ceiling, `6:1` ratio) to prevent clipping.
- **Night Mode (Dialogue Boost):** API 28+ 4-band `DynamicsProcessing` Pre-EQ + multi-band compressor lifting `1–4 kHz` speech frequencies while compressing loud bass/explosions.

### B. Container- & Codec-Agnostic Unbounded Audio & Embedded Subtitle Sync (`AudioSyncMediaSource.kt`, `DelayAudioProcessor.kt`)
- **`AudioSyncMediaSource` / `AudioSyncMediaPeriod` / `AudioOffsetSampleStream`:** Wraps every primary `MediaSource` (muxed `.ts` HLS, demuxed `#EXT-X-MEDIA:TYPE=AUDIO` `.ts`/`.aac`/`.m4s` HLS segments, DASH, MKV, MP4) and shifts both embedded **`C.TRACK_TYPE_AUDIO`** (`±60 min`) and embedded **`C.TRACK_TYPE_TEXT`** subtitle (`±10s`, added in v1.49) sample timestamps (`buffer.timeUs`) directly before decoding, leaving video and the seekbar locked together, while reporting initial video/audio/subtitle PTS timestamps to `AutoSyncEngine`.
- **Unbounded Custom Range (`±60 min` / `±3,600,000 ms`):** `AudioDelayMath` supports arbitrary positive/negative sync adjustments with coarse (`-5s`, `-1s`, `+1s`, `+5s`) and fine (`-50ms`, `-25ms`, `+25ms`, `+50ms`) steppers plus direct numeric input supporting **`ms`**, **`s`**, and **`m`/`min`** inline suffixes (e.g., `5m`, `-2.25min`, `1500ms`, `-3.5s`).
- Works identically across PCM, AAC, Opus, AC-3, E-AC-3, DTS, TrueHD, HDMI/Bluetooth passthrough, hardware `MediaCodec`, and `FfmpegAudioRenderer` with zero PCM ring-buffer RAM overhead and zero silence injection.
- Applies exact in-buffer realignment (`SeekParameters.EXACT` + anchor-locking + 180 ms debounce for rapid step taps, immediate on numeric Apply), protects delayed audio buffers in `discardBuffer()`, adjusts `getBufferedPositionUs()` for negative delays so `LoadControl` fetches ahead on demuxed HLS segments, drops sub-zero leading samples cleanly, and persists per-video offsets in Room v4.

### C. External Audio URL Engine & Auto-Loaded Playlist Audio (`ExternalAudioMediaSource.kt`, `CinePlayerManager.kt`)
- **`ExternalAudioUrlInspector` (v1.37–v1.39):** Accepts remote `http://` and `https://` audio streams for online URL attachment (strictly rejecting untrusted `file://` user input / control characters) while allowing app-verified local `file://` sidecars for offline downloads. Detects HLS (`.m3u8`, `/hls/`, `format=m3u8`), DASH (`.mpd`), and direct audio formats (**`.mp3`, `.ac3`, `.eac3`, `.flac`, `.wav`, `.m4a`**, `.aac`, `.dts`, `.opus`, `.ogg`, `.mka`, `.weba`, `.ts`). For extensionless URLs, performs a bounded 2 KB `Range: bytes=0-2047` HTTP peek on `Dispatchers.IO` to detect `#EXTM3U` HLS playlists, `<MPD` DASH manifests, and `Content-Type` headers (`audio/mpeg`, `audio/mp3`, `audio/ac3`, `audio/vnd.dolby`, `audio/eac3`, `audio/ec-3`, `audio/flac`, `audio/x-flac`, `audio/wav`, `audio/x-wav`, `audio/wave`, `audio/x-m4a`, `audio/mp4`, `audio/mp4a`).
- **Dedicated Isolated External Audio Lane (v1.40):** External HLS audio sources run on a dedicated isolated `externalAudioPrefetchManager` (`ParallelPrefetchConfig.forExternalAudio()`: `4 MB` RAM cap, `2 MB` single-segment cap, `2×` lookahead, 1 worker) backed by `DefaultDataSource.Factory(context, AdaptiveHttpDataSourceFactory)`, while `StreamingNetworkEngine.prewarmMediaManifest()` pre-warms external audio origins/manifests before `player.prepare()`—delivering instant external dub startup online without touching primary video prefetch state, and natively reading local `file://` `.m3u8`/`.mp3`/`.ac3`/`.flac`/`.wav`/`.m4a` sidecars offline through NextLib FFmpeg + MediaCodec audio decoders.
- **`AudioOnlyFilteringMediaSource` & `AudioOnlyFilteringMediaPeriod`:** Wraps external sources (including muxed HLS master `.m3u8` URLs) so **only** `C.TRACK_TYPE_AUDIO` track groups are exposed to `MergingMediaSource`. Foreign video/subtitle tracks are stripped cleanly, each audio format is tagged with `ext_audio_<id>:<group>:<track>` (clearing `Format.labels` via `.setLabels(emptyList())` before `.setLabel(...)` to satisfy Media3 `1.11.1` `Format.Builder` invariants) with `[HLS]` / `[EXT]` badges, and `ExoTrackSelection` calls are transparently remapped back to the delegate's original `TrackGroup`.
- **`ExternalAudioSyncMediaSource` & `ExternalAudioSyncMediaPeriod`:** Translates `prepare`, `seekToUs`, `selectTracks`, `continueLoading`, `discardBuffer`, `reevaluateBuffer`, and `getBufferedPositionUs` independently by `audioDelayUs` (`delegatePosUs = (timelinePosUs - audioDelayUs).coerceAtLeast(0L)`) while wrapping streams in `AudioOffsetSampleStream` and returning `C.TIME_UNSET` from `readDiscontinuity()` to satisfy `MergingMediaPeriod` contracts. When an external audio track is active, `AudioDelayMath.computeRealignSeekPositionMs(..., isExternalAudioActive = true)` pins the video on its exact anchor frame while only the external audio seeks to the shifted offset (even across multi-minute offsets like `+5m` or `-5m`).
- **Duration and recovery:** `mergePlaybackSidecars()` uses `MergingMediaSource(adjustPeriodTimeOffsets = true, clipDurations = false, ...)`. A short audio file or a final subtitle cue must not shorten the movie. An external audio load failure during initial preparation can detach the failed track and retry A with the surviving tracks at the current position.
- **`PlaylistAudioResolver` (v1.38):** Automatically resolves `PlaylistAudioSpec` entries from JSON playlist items (`eg-playlist-v3.json`), deduplicates URLs, selects the entry marked `"default": true` (or the first track unless all explicitly set `"default": false`), and applies any item-level initial `delayMs` when no user-tuned delay is saved in Room.

### D. Extraction-Time Subtitle Transcoding, Anywhere Placement & Dual Subtitles (`SubtitleHelper.kt`, `SubtitlePlacementEngine.kt`, `SecondarySubtitleEngine.kt`)
- **Switching captions:** Both progressive and HLS playback use an explicit `SubtitleExtractor` with the source format. This allows switching a sidecar off and back on during the last cue without inferring that the file ended at the start of that cue. Merge the sidecar outside the embedded subtitle delay wrapper so its offset is applied only once.
- **Media3 `1.11.1` Sidecar Transcoding (`SubtitleMediaSourceBuilder`):** Media3 `1.11.1` disables legacy subtitle decoding in `TextRenderer` (`expected application/x-media3-cues`). Rather than feeding raw `SingleSampleMediaSource` bytes into `MergingMediaSource` for HLS streams, `SubtitleMediaSourceBuilder.buildMediaSource()` wraps `.srt`, `.vtt`, `.ass`/`.ssa`, and `.ttml` sidecar files in `ProgressiveMediaSource` + `SubtitleExtractor(DefaultSubtitleParserFactory().create(format), format)` so captions are transcoded to `application/x-media3-cues` during extraction.
- **Embedded HLS Subtitles:** `StreamHlsExtractors` forwards `.experimentalParseSubtitlesDuringExtraction(true)` to both Media3 factories. The factories differ only in AVC access-unit detection. Use `SubtitleMediaSourceBuilder.formatSubtitleCodecLabel()` for cue labels.
- **Anywhere Subtitle Placement & Dual Opacity (`SubtitlePlacementEngine` + `SubtitlePositionPanel` — v1.46):** Rewrites incoming Media3 `Cue` geometry (both text and bitmap PGS/VobSub) across `4%..96%` X and `6%..94%` Y via 9-zone presets, `±2%` fine nudging, touch direct-drag, and explicit `Left` / `Center` / `Right` paragraph alignment with edge-clamped `maxWidthFraction`. Resolves independent foreground text opacity (`20%..100%`, scaling drop-shadow alpha proportionally at `80%`) and background box opacity (`0%..100%`), adjustable live over full-brightness video in the non-dimming auto-flipping `SubtitlePositionPanel` (with automatic live preview text during silent scenes).
- **Dual Subtitles:** `SecondarySubtitleEngine` parses `.srt`/`.vtt` files into binary-searchable cue windows and renders a secondary caption line at the opposite vertical edge of the screen to avoid colliding with primary captions.

### E. High-Speed Parallel & Resumable Offline Download Engine, Direct Signed CDN & Loaded External Audio Bundling (`OfflineDownloadManager.kt`, `DownloadDiagnostics.kt`, `DownloadQualitySheet.kt` — v1.33–v1.42)
- **8× Parallel HLS Segment Engine:** Downloads up to 4,000 segments concurrently with per-segment retries, atomic `.part` → final file promotion, AES-128 key fetching, `#EXT-X-MAP` init segments, `#EXT-X-BYTERANGE`, and separate `#EXT-X-MEDIA:TYPE=AUDIO` audio playlists rewritten into self-contained local `.m3u8` manifests inside app-private `filesDir/offline_downloads/`.
- **Strict-`206` 4× Multi-Chunk Progressive Engine with Automatic `4× → 1×` Fallback & Direct Signed CDN Support (v1.42):**
  - Splits MP4/MKV/WebDAV/TorBox files into 4 concurrent `206 Partial Content` byte ranges with cross-origin `Authorization` redirect stripping, enforcing strict `HTTP 206` (preventing silent `HTTP 200` chunk corruption) and automatically dropping cleanly to a resumable `1×` sequential stream (honoring `Retry-After`) whenever a CDN rate-limits (`429`), rejects parallel sockets (`403`/`503`/`416`), ignores `Range` (`200`), or fails sparse pre-allocation.
  - Uses a bounded **64 KB `Range: bytes=0-65535`** probe (8s timeout) for extensionless/signed CDN URLs (short-circuiting on binary MIME types, `Content-Disposition` filenames, or `Content-Range > 8 MB`), resolves container extensions via RFC 5987 `Content-Disposition` → `Content-Type` → post-redirect URL, validates free space dynamically via `StatFs`/`usableSpace` (keeping 512 MB OS headroom, up to 64 GB sanity ceiling), starts on the active working CDN mirror first (`CdnMirrorResolver.orderActiveMirrorFirst`), fails over across backup mirrors (including mixed HLS + MKV/MP4 lists), and surfaces plain-English failure diagnostics via `DownloadDiagnostics`.
- **Multi-Quality × Multi-Audio + Loaded External Audio Picker (`inspectDownloadOptions` & `DownloadQualitySheet` — v1.39):**
  - Always opens `DownloadQualitySheet` whenever any loaded external audio tracks exist (from v3 JSON playlists, Tracks → Audio, or Web Remote)—across **multi-variant HLS**, **single-variant HLS**, and **progressive MP4/MKV/WebM** streams—as well as multi-variant/multi-audio HLS masters.
  - Merges loaded `DownloadExternalAudioCandidate` tracks alongside embedded tracks (`mergeExternalAudioOptions`), probing `Content-Length` or estimating format-aware audio bitrates (**FLAC ~900 kbps**, **WAV ~1,411 kbps**, **AC3 ~384 kbps**, **EAC3 ~640 kbps**, **MP3 ~192 kbps**, **M4A/AAC ~128 kbps**) so every combination shows an accurate combined Video + Audio estimated size.
  - Displays the Audio Track filter chip bar and a cyan **`Loaded`** pill badge on external audio rows inside a wrapping **`FlowRow`** header so badges never clip off narrow mobile screens.
- **Resumable External Audio Sidecar Bundling (`ext_audio/` + `offline_audio.json` — v1.39):**
  - Supports direct audio formats **`.mp3`, `.ac3`, `.eac3`, `.flac`, `.wav`, `.m4a`** (plus `.aac`, `.opus`, `.ogg`, `.dts`, `.mka`, `.weba`) downloaded into `<download_folder>/ext_audio/track.<ext>`, and external **HLS `.m3u8`** streams (both audio-only media playlists and master playlists—automatically selecting `#EXT-X-MEDIA:TYPE=AUDIO` or lowest-bandwidth rendition) downloaded into `<download_folder>/ext_audio/audio.m3u8` + segments.
  - Allocates clean continuous progress (`0–85%` video + `85–99%` external audio), persists external audio metadata and video-completion state inside `download_state.json` across pause/resume and Wi-Fi ↔ Cellular switches, and writes an atomic **`offline_audio.json`** sidecar (`relativePath`, `label`, `language`, `formatBadge`, `isHls`, `delayMs`) with zero Room schema migration.
  - On offline playback (`playOfflineDownload` & `playHistoryItem` for `file://` downloads), `OfflineDownloadManager.readOfflineSidecarAudio()` validates canonical path boundaries inside the download folder and automatically attaches the local `file://` external audio track + saved `delayMs`, while preserving the original embedded audio track for 1-tap switching offline. Deleting a download removes the entire folder (`video` + `ext_audio/` + `offline_audio.json`) cleanly.
- **Checkpoint Resume & Network Recovery:** Persists completed segments/chunks and ordered mirror chains in `download_state.json` and monitors `ConnectivityManager.registerDefaultNetworkCallback` to evict stale sockets across Wi-Fi ↔ Cellular switches, auto-pause cleanly on network loss (*"Paused · Waiting for network"*), and auto-resume from the exact checkpoint once connectivity returns.

### F. Playback Comfort & Background Audio
- **PiP & Background Audio (`MediaPlaybackService.kt`):** Android 8+ PiP with custom `-10s` / `Play-Pause` / `+10s` remote actions + opt-in mobile `mediaPlayback` foreground service with lock-screen controls (automatically hidden on Android TV).
- **Sleep Timer, A-B Loop & Chapters:** `15m`/`30m`/`45m`/`60m`/`End of Episode` timer with 5-second gradual audio fade-out; visual chapter ticks and cyan A-B loop range directly on `CinemaSeekBar`.

---

## 7. Android TV & Mobile Auto-Switching GPU-Matrix Video Resize & Cinema Zoom Engine (`VideoResizeEngine.kt` & `TvResizeControlPanel.kt` — v1.41–v1.45)

### Why Stock Resize Modes Fail on Android TV
1. **16:9 Stream on 16:9 TV (Including Baked-In 2.39:1 Letterbox Bars):** Unlike 20:9 phones, an Android TV panel is exact `16:9` (`1.777`). For any `1920×1080` or `3840×2160` stream—including widescreen 2.39:1 movies encoded inside a 16:9 frame with hardcoded black bars—Media3's `AspectRatioFrameLayout` sees `videoAspectRatio == screenAspectRatio`, so `RESIZE_MODE_FIT`, `RESIZE_MODE_FILL`, and `RESIZE_MODE_ZOOM` all compute the identical `1920×1080` layout box.
2. **`SurfaceView` Hardware Composer Clamping:** Applying Compose `Modifier.graphicsLayer { scaleX; scaleY }` or oversized negative-offset `SurfaceView` bounds gets clamped back to viewport edges by Android TV MediaTek/Amlogic/Realtek HWC layers—and scaling the entire `PlayerView` would push `exo_subtitles` off the bottom of the screen.

### How `VideoResizeEngine` Fixes Both Android TV and Mobile
- **Auto `SurfaceView` ↔ GPU-Matrix `TextureView` Selection (`resolveSurfaceBackend` — v1.45):**
  - Default HW **`Fit`** (`100%` zoom) and Picture-in-Picture (`isInPipMode == true`) stay on zero-copy hardware **`SurfaceView`** (full HDR10 + minimal RAM on 1 GB Android 9 TVs).
  - Any active resize mode (`Crop`, `Cinema`, `Stretch`, `16:9`, `4:3`), custom zoom (`> 1.01×`), Software FFmpeg decoding, or freeze-recovery `forceTextureView` switches automatically to a strictly screen-bounded **`TextureView`** (`res/layout/player_view_texture.xml`, `MATCH_PARENT` + `RESIZE_MODE_FILL`, zero negative HWC coordinates) driven by an exact GPU `Matrix` (`computeTextureTransformSpec` + `buildTextureMatrix` → `TextureView.setTransform(matrix)`).
- **6-Mode Cycle (`AspectRatioMode`, DataStore-Compatible) + Custom Zoom (`100%–160%` TV / `1.0×–2.5×` Mobile Pinch):**
  1. **`Fit` (`FIT`)** — Preserves original aspect ratio (`fitScaleX`/`fitScaleY`).
  2. **`Crop` (`ZOOM`)** — Fills the viewport by cropping overhanging edges (`cropScaleX`/`cropScaleY`).
  3. **`Cinema` (`CINEMA_ZOOM`)** — Smart Cinema zoom (`max(cropScale, fitScale * 1.34f)` on `TextureView`; `1.33×` on legacy `SurfaceView`) clearing baked-in 2.39:1/2.35:1 black bars inside 16:9 frames without double-zooming native 2.40:1 streams.
  4. **`Stretch` (`FILL`)** — Stretches video directly to screen edges (`1f, 1f`).
  5. **`16:9` (`RATIO_16_9`)** — Forces a centered `16:9` aspect box across ABR changes (ideal for mis-flagged anamorphic rips).
  6. **`4:3` (`RATIO_4_3`)** — Forces a centered `4:3` aspect box for classic broadcasts and stretched SD streams.
- **Subtitle-Safe Isolation, ABR/Layout Resilience & Phone Cutout Fill:** Because `exo_subtitles` (`SubtitleView`) is a sibling of `exo_content_frame` inside `PlayerView`, captions remain anchored unclipped inside the TV safe area even at `Cinema` or `2.5×` pinch zoom. `Player.Listener.onVideoSizeChanged` and `OnLayoutChangeListener` automatically recalculate the GPU `Matrix` across HLS ABR switches, non-square PAR, `90°`/`270°` rotations, and PiP exit. On Android TV, `TvResizeControlPanel` provides a non-dimming floating bar (`Fit`..`4:3`, `−5%`/`+5%` steps, `100%`/`135%`/`145%`/`155%` presets, live `Surface`/`GPU Matrix` badge); on phones, fullscreen playback automatically enables `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` / `SHORT_EDGES`.

---

## 8. Video Frame-Freeze Detection & Surface-Safe 3-Tier Recovery (`VideoFreezeWatchdog.kt` & `CinePlayerManager.kt` — v1.47 / Overhauled v1.51)

### Four Freeze Failure Modes Detected
1. **Complete Silent Freeze:** `0` rendered video frames for `>= 3,000 ms` while the audio master clock advances `>= 2,000 ms` (`minAudioProgressMs` scaled by playback speed).
2. **Stray-Frame Slideshow Choke (v1.51):** A struggling hardware decoder emitting 1 stray frame every 1.5–2.5 seconds (`< 2.0 × speed` fps) no longer resets the freeze timer — genuine healthy frame progress requires `>= 2` frames/tick or rolling FPS `>= 2.0 × speed` without drop-choke.
3. **Callback-Masked Drop-Choke (v1.51):** `CinePlayerManager.syncPlaybackProgress()` calls `player.videoDecoderCounters?.ensureUpdated()` before reading both `renderedOutputBufferCount` and `droppedBufferCount + droppedToKeyframeCount`. If MediaCodec counters previously advanced and now render `0` frames while dropping `>= 4` frames in the same tick, `VideoFrameMetadataListener` callbacks (which fire pre-release) cannot hide the stalled surface.
4. **Buffered Decoder Deadlock (v1.51):** If ExoPlayer stays stuck in `STATE_BUFFERING` (`playWhenReady == true`) for `>= 6,000 ms` with **`>= 5,000 ms` of video already buffered in RAM** (proving the network is NOT starved), the watchdog triggers recovery automatically while ignoring genuine low-buffer network stalls (`< 5,000 ms`).

### Surface-Safe Escalation Chain (Zero Null-Surface Race)
Every recovery step runs through `CinePlayerManager.schedulePostSurfaceReset()`: it detaches the deadlocked surface, increments `surfaceResetToken` (and sets `forceTextureView = true` on Tier 2/3/manual), and waits **`140 ms`** on `mainHandler` so Compose finishes attaching the fresh `PlayerView` surface **before** MediaCodec configures or executes the recovery seek (preventing `PlaceholderSurface` deadlocks). Resume timestamps are computed via `VideoFreezeWatchdog.computeRecoveryResumePositionMs()` to hop forward past the corrupt GOP instead of snapping backwards into the same bad keyframe:
- **Tier 1 (`SOFT_SURFACE_RESYNC`):** Rebuilds the video surface (`140 ms` bind wait) and jumps forward `+500 ms` using `SeekParameters.NEXT_SYNC` (then restores `CLOSEST_SYNC`).
- **Tier 2 (`HARD_HARDWARE_RESET`):** Forces GPU-composed **`TextureView`** (`forceTextureView = true`, escaping Android TV `SurfaceView` HWC overlay deadlocks), bypasses disk edge cache, stops/trims renderer, waits `140 ms`, and re-prepares `+1,000 ms` forward.
- **Tier 3 (`FALLBACK_TO_SOFTWARE`):** Blocklists the hung hardware decoder using `activeVideoDecoderName.ifBlank { lastKnownHwVideoDecoderName }` (never lost after Tier 2!), switches to `VideoDecoderMode.SOFTWARE` (**NextLib native FFmpeg**), keeps `TextureView`, waits `140 ms`, and re-prepares `+1,000 ms` forward.
- **Software Hard Reset (`SOFTWARE_HARD_RESET`):** When already on FFmpeg software decode, hops `+2,000 ms` forward past corrupt bitstream segments with a fresh surface.
- **Long-Movie Forgiveness & Manual Escalation:** The 4-attempt consecutive loop guard resets automatically after 90 seconds of healthy playback or any manual user seek (`resetConsecutiveBudget = true`), while lifetime telemetry is capped at 16 recoveries/media. Tapping **Unfreeze Video** manually while a HW decoder is already stalled/recovering escalates straight to Software FFmpeg + `TextureView`.

---

## 9. Automatic Audio, Lip-Sync & Subtitle Drift Detector (`AutoSyncEngine.kt`, `MkvSyncInspector.kt`, `SpeechVadAudioProcessor.kt` — v1.49–v1.50)

- **Layer 1 — EBML / Matroska Head + Tail-Tag Audit (`MkvSyncInspector`):** Performs two bounded `64 KB` HTTP `Range` (or local file) reads — the head `64 KB` (`Info`, `Tracks`: `TimecodeScale`, `Duration`, `DefaultDuration`, `CodecDelay`) and tail `64 KB` (`Tags`: `mkvmerge` `DURATION` / `NUMBER_OF_FRAMES` statistics, 128 KB total even on 5+ GB files) — diagnosing `24.000 vs 23.976 fps` (+0.1% progressive drift), `23.976 vs 24.000 fps` (-0.1%), `25.000 PAL vs 23.976 fps` (+4.27%), and multi-second audio/video duration mismatches.
- **Layer 2 — Read-Only PCM Speech VAD + Subtitle Cross-Correlation (`SpeechVadAudioProcessor` + `AutoSyncEngine`):** `SpeechVadAudioProcessor` sits in `DefaultAudioSink` as a zero-allocation pass-through computing `50 ms` pre-emphasized speech-band RMS energy (`x[n] - x[n-1]`, targeting `300–3400 Hz` voice formants while ignoring LFE rumble) on `PCM_16BIT`/`PCM_FLOAT` streams and automatically bypassing compressed passthrough (`AC-3`/`E-AC-3`/`DTS`/`TrueHD`). `AutoSyncEngine` maintains a `90 s` (`1,800 × 50 ms` bin, ~21 KB RAM) ring buffer and sweeps normalized Pearson cross-correlation + Peak-to-Sidelobe Ratio across `±15 s` (`MIN_ANALYZE_SECONDS = 16`, `MIN_SUBTITLE_CUES = 4`, `MIN_ACTIONABLE_OFFSET_MS = 300 ms`), plus tracks live A/V clock skew and active Bluetooth A2DP (~200 ms) / LE Audio (~60 ms) output route latency.
- **Layer 3 — Strict Non-Sticky Alert Gating & Persistent ON/OFF Toggle (`AutoSyncAlertPolicy` — v1.50):**
  - **Persistent Toggle (`autoSyncEnabled` in `SubtitlePrefsRepository`):** Users can turn Auto-Sync OFF or ON anytime in **Tracks → Auto-Sync** or **Subtitles → Auto-Sync** (or directly from the banner's **Turn Off** button). When OFF, both `SpeechVadAudioProcessor.captureEnabled` and background `MkvSyncInspector` probes stay completely disabled.
  - **Strict Banner Gating (`AutoSyncAlertPolicy.computeBannerKey`):** Suppresses noisy popups on healthy streams by requiring `>= 500 ms` detected lag, `>= 80%` confidence, `r >= 0.35`, and `>= 6` subtitle cues (or `>= 5,000 ms` MKV track mismatch / FPS drift). Emits a stable category key (`"DRIFT_DETECTED"` or `"CONTAINER_WARNING"`) so jitter never resets the **6-second auto-dismiss** timer and dismissed alerts remain hidden for the rest of the video.
