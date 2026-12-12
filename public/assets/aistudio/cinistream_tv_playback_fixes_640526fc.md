# Cinistream Android TV Playback, Decoder Switching & Stream Handling — Root-Cause Audit & Fixes

Captured from live `adb logcat` sessions on **Thomson TV** (`192.168.29.139:5555`, `THOMSON_KODAK PATH_7XPRO`, Amlogic `txlx`, Android 9 / API 28) across two sessions:
- **Session 1 (`v51`, PID `5774` → restarted as PID `7381`)**: `12:39:12` – `12:44:29`
- **Session 2 (`v51` fresh install, PID `8213`)**: `12:45:07` – `12:48:19`

Source log files:
- App + MediaCodec logs: `D:\azure\cinistream_app_only_logs.txt` (`665` lines)
- Full filtered decoder/OMX logs: `D:\azure\cinistream_decoder_logs.txt` (`2,541` lines)
- Analyzed stream: `https://multicloud-s3-index.ajithvnr2001.workers.dev/pub/90e7eac175a23661e9e20033ff3fa1d4/hls/Aladdin.2019-hls/master.m3u8`

---

## 1. Executive Summary — Why Decoders Switch & Playback Fails

There is **no single bug** — four distinct issues combine to trigger decoder resets, `Playback error` retries, and player fallbacks:

| # | Root Cause | Exact Log / Stream Proof | Impact |
|---|---|---|---|
| **1** | **Invalid Output Surface Swap (`MediaCodec.setOutputSurface`)** | `ACodec: cannot change usage from 0x402933 to 0x402b00` → `IllegalArgumentException at MediaCodec.native_setSurface` (`12:47:04.858`, `12:48:11.188`) | **Fatal ExoPlayer crash (`o.lb1: Unexpected runtime error`)** → tears down Amlogic HW decoder (`OMX_freeHandle`) → forces app retry/decoder switch |
| **2** | **Repeated Surface Detach/Reconnect Loop** | `MediaCodec: [OMX.amlogic.avc.decoder.awesome] setting surface generation` jumped `7558145 → 7558150` in ~28s, followed by `amcodec: codec_h_ioctl failed ... errno=9` (`12:40:34–12:41:03`) | Resets HW AVC decoder repeatedly until OMX handle dies |
| **3** | **Broken Mixed-Codec 4K Variant + Strict Header Check in HLS** | `master.m3u8` mixes `orig` (**3840x2160, `hvc1.2.4.H153.B0`, 93.2 Mbps, 1,280 × `6.84s`**) with `h264_*` (**`avc1`, 1,279 × `6.006s`**); Cloudflare Worker returns `403` if `User-Agent` is absent (`Input does not start with the #EXTM3U header` at `12:40:27.857`) | Forces cross-codec (`HEVC ↔ H.264`) switches across unaligned GOP grids or fails manifest parsing |
| **4** | **Monolithic Compose Recompositions, Main-Thread Stalls & Focus Crash** | `Method exceeds compiler instruction limit: 22072`, `Davey! duration=3456ms`, `Skipped 184 frames!`, `GC 1.0–2.5s`, plus `IllegalStateException: ActiveParent must have a focusedChild` (`12:40:07.778`) | Starves main thread, triggers surface churn, crashes on D-pad focus changes, and causes `VerifyError` on API 28 (seen in `v47`) |

---

## 2. Detailed Log Timeline & Technical Findings

### 2.1 Finding #1 (Critical): Output Surface Usage Mismatch & `native_setSurface` Crash

In Session 2 (PID `8213`), right before both `Playback error` failures (`12:47:04.858` and `12:48:11.188`), the logs show the exact sequence inside `MediaCodecVideoRenderer`:

1. Initial playback starts cleanly at `12:46:53.618` on a hardware `SurfaceView` surface (`usage = 0x402933`):
   ```text
   12:46:53.342  OMXMaster: makeComponentInstance(OMX.amlogic.avc.decoder.awesome)
   12:46:53.406  MediaCodec: [OMX.amlogic.avc.decoder.awesome] setting surface generation to 8410113
   12:46:53.410  E ACodec: [OMX.amlogic.avc.decoder.awesome] setPortMode on output to DynamicANWBuffer failed w/ err -2147483648
   12:46:53.618  D SurfaceUtils: set up nativeWindow 0x834f9008 for 1280x720, color 0x11, rotation 0, usage 0x402933
   ```
   *(Notice `DynamicANWBuffer` output port mode is **not supported** by this Amlogic OMX decoder on Android 9.)*

2. About 10–16 seconds later (`12:47:04` and `12:48:11`), a UI/state transition causes ExoPlayer to call `MediaCodec.setOutputSurface()` with a **new surface having different Gralloc usage (`0x402b00` vs `0x402933`)** — e.g., switching between `SurfaceView` (`0x402933`) and `TextureView` / `PlaceholderSurface` / recreated surface (`0x402b00`):
   ```text
   12:47:04.846  MediaCodec: [OMX.amlogic.avc.decoder.awesome] setting surface generation to 8410114
   12:47:04.852  D SurfaceUtils: set up nativeWindow 0x83366008 for 1280x720, color 0x11, rotation 0, usage 0x402b00
   12:47:04.852  W ACodec  : cannot change usage from 0x402933 to 0x402b00
   12:47:04.858  E ExoPlayerImplInternal: Playback error
     o.lb1: Unexpected runtime error
     Caused by: java.lang.IllegalArgumentException
         at android.media.MediaCodec.native_setSurface(Native Method)
         at android.media.MediaCodec.setOutputSurface(MediaCodec.java:1979)
         at o.de5.q(...)
         at o.o03.h2(...)   // MediaCodecVideoRenderer.setOutputSurfaceV23
         at o.o03.setOutput(...)
   ```
3. Immediately after `IllegalArgumentException`, Amlogic tears down the hardware video decoder (`amcodec: codec_h_ioctl failed ... errno=9` → `stop` → `tearDown` → `OMX_freeHandle_num_= 0`).
4. The exact same failure repeats at `12:48:11.180–11.253` (`0x402933` → `0x402b00`, `generation 8410115 → 8410116`, `IllegalArgumentException` at `native_setSurface`).

### 2.2 Finding #2: Rapid Surface Detach / Reattach Churn & Audio-Only Aftermath (Session 1)

In Session 1 (`12:40:34` – `12:41:17`, PID `7381`):
- `OMX.amlogic.avc.decoder.awesome` was initialized for `1280x720` (`7558145`) with `ACodec` warnings:
  - `setPortMode on output to DynamicANWBuffer failed w/ err -2147483648`
  - `setting nBufferCountActual to 9/8/7 failed: -1010`
- Between `12:40:38` and `12:41:03`, the surface changed **5 more times** (`7558146` → `7558147` → `7558148` → decoder freed → recreated `7558149` → `7558150`).
- At `12:41:03.002–095`, `amcodec: codec_h_ioctl failed, handle=12 ... errno=9` killed `OMX.amlogic.avc.decoder.awesome`.
- At `12:41:06.171` and `12:41:17.330`, only **`OMX.google.aac.decoder`** (`audio/mp4a-latm`) was created twice — **no OMX video decoder** was instantiated afterward (consistent with a fallback player/software path or stalled video).

### 2.3 Finding #3: HLS `Aladdin.2019-hls/master.m3u8` Analysis & Source Errors

Inspecting `master.m3u8` and all **35** referenced playlists (`12` subtitles, `18` audio, `5` video) revealed:

1. **Incompatible `orig` 4K HEVC track inside the H.264 ABR ladder**:
   - `h264_360`: `640x360`, `avc1.64001E`, `1.79 Mbps` peak, **1,279** segments (`6.006s`)
   - `h264_480`: `854x480`, `avc1.64001E`, `3.00 Mbps` peak, **1,279** segments (`6.006s`)
   - `h264_720`: `1280x720`, `avc1.64001F`, `5.86 Mbps` peak, **1,279** segments (`6.006s`)
   - `h264_1080`: `1920x1080`, `avc1.640028`, `9.96 Mbps` peak, **1,279** segments (`6.006s`)
   - `orig`: **`3840x2160`**, **`hvc1.2.4.H153.B0` (HEVC 10-bit Level 5.1 High)**, **`93.21 Mbps` peak / `49.47 Mbps` avg**, **1,280** segments (**`6.840s`**, `seg_00000.m4s` = **42.4 MB**)
   - **Why this hurts TV playback**:
     - Mixing `avc1` and `hvc1` inside one ABR group forces ExoPlayer to tear down H.264 OMX and spin up HEVC (or fail) on ABR shifts.
     - `1280` × `6.84s` segments do **not** align with `1279` × `6.006s` segments, causing timestamp discontinuities/rebuffering on ABR transitions.
     - On Thomson Android 9 (`12:46:50.293`), `VideoCapabilities` logged `Unrecognized profile 4 for video/hevc`, and `LEDTV32HD` cannot practically stream `93 Mbps` over Wi-Fi.
2. **Audio & Subtitle bloat in `master.m3u8`**:
   - **18 audio tracks** (`mp4a` / `esds` verified in `init.mp4`), where the `DEFAULT=YES` track (`audio/0_en`) is `CHANNELS="6"` (5.1 surround) rather than `CHANNELS="2"` stereo (`audio/3_en`), forcing 6-channel decode + downmix on TV speakers.
   - **12 subtitle playlists** with duplicate `DEFAULT=YES` (`subs/1_en.m3u8` and `subs/0_en.m3u8`) and duplicate languages (`French` × 4, `Spanish` × 2, `Japanese` × 2).
3. **`#EXTM3U` Source Error (`12:40:27.857`) & Worker `User-Agent` Gate**:
   - `ExoPlayerImplInternal: Playback error ... o.ns3: Input does not start with the #EXTM3U header. {contentIsMalformed=true, dataType=4}`
   - Testing `master.m3u8` directly showed `HTTP 200` with `User-Agent: ExoPlayer/1.0`, but **`HTTP 403 Forbidden`** when a request uses a default/blocked `User-Agent` (e.g., `Python-urllib`). Any probe, custom `HttpDataSource`, or fallback client missing an accepted `User-Agent` (or hitting a non-HLS URL forced into `HlsMediaSource`) receives a 403/HTML error body and fails with `#EXTM3U`.

### 2.4 Finding #4: Compose UI Stalls, Compiler Limit & Focus Crash

Across both sessions:
- **Oversized Compose functions**: `Method exceeds compiler instruction limit: 22072 in void o.y74.x2(...)` (Session 1) / `void o.j44.v2(...)` (Session 2), plus `Compiler allocated 4–9MB` for `o.cx2.U0`, `o.iw3.g0`, `o.i03.Z`, `o.wi3.r0`. (This same giant composable pattern caused the `VerifyError` on `v47`.)
- **Severe main-thread stalls & GC thrashing**: Continuous background GC freeing 60k–373k objects (`200ms–2.56s`), causing `Choreographer: Skipped 31–184 frames!` and `OpenGLRenderer: Davey! duration=782ms–3456ms`.
- **D-Pad Focus Crash (`12:40:07.778`, PID `5774`)**: `java.lang.IllegalStateException: ActiveParent must have a focusedChild` inside `androidx.compose.ui.focus.FocusOwnerImpl` when a focused UI node was detached while handling a remote D-pad key event.

---

## 3. Exact Fixes to Implement in the Android TV App

### Fix 1: Eliminate `MediaCodec.setOutputSurface` / Usage (`0x402933 → 0x402b00`) Crashes

Never allow Compose or player-state transitions to change the surface type or detach/reattach the active `Surface` while `MediaCodec` is running.

1. **Keep one persistent `PlayerView` mounted in a single `Box`** (never conditionally add/remove `AndroidView` on loading/buffering/error/fullscreen, and never wrap it in `key(mediaUrl)`):
   ```kotlin
   @Composable
   fun VideoPlayerHost(
       player: ExoPlayer,
       showControls: Boolean,
       isLoading: Boolean,
       modifier: Modifier = Modifier
   ) {
       Box(modifier = modifier.fillMaxSize()) {
           // ALWAYS stays mounted at the exact same tree position with SurfaceView
           AndroidView(
               modifier = Modifier.fillMaxSize(),
               factory = { context ->
                   PlayerView(context).apply {
                       useController = false
                       keepScreenOn = true
                       // SurfaceView is fixed in XML/factory; never toggle between SurfaceView and TextureView
                       setPlayer(player)
                   }
               },
               update = { view ->
                   // Guard against redundant setPlayer() calls on recomposition
                   if (view.player !== player) {
                       view.player = player
                   }
               }
           )

           // Render loading / subtitles / OSD controls purely as sibling overlays ABOVE PlayerView
           if (isLoading) {
               LoadingOverlay()
           }
           AnimatedVisibility(visible = showControls) {
               PlayerControlsOverlay(...)
           }
       }
   }
   ```

2. **Never attach a second `PlayerView` or `TextureView` preview/PiP to the same `ExoPlayer`**:
   - Calling `player.setVideoTextureView(...)` or switching from `SurfaceView` (`0x402933`) to `TextureView` (`0x402b00`) while `ExoPlayer` already holds an Amlogic `MediaCodec` instance **directly causes `ACodec: cannot change usage from 0x402933 to 0x402b00` → `IllegalArgumentException`**.
   - Pick **one** surface type (`surface_type="surface_view"` in XML or default `PlayerView`) and keep it for the entire lifecycle of that `ExoPlayer`. If you must use Compose `Modifier.graphicsLayer`/scaling animations on the video itself, use `surface_type="texture_view"` **from creation** so usage stays `0x402b00` consistently. *(For TV hardware 1080p playback, a stationary full-screen `SurfaceView` is preferred for performance.)*

3. **Do NOT call `playerView.player = null` in `DisposableEffect` if navigating only to an overlay; when genuinely disposing or switching players, `stop()`/`clearMediaItems()` or `release()` BEFORE unmounting**:
   - In `onStop()` / `DisposableEffect.onDispose`: `view.player = null` should only happen when playback is stopping (`player.stop()` / `player.release()`), **never** during an active playback recomposition.

---

### Fix 2: Guard `MediaCodec` Against OEM `setOutputSurface` Quirks (Amlogic Android 9)

Even with Fix 1, older Amlogic Android 9 devices (`OMX.amlogic.avc.decoder.awesome`) fail `DynamicANWBuffer` (`err -2147483648`) and reject live surface swaps:

1. **Use `DefaultRenderersFactory` with decoder fallback enabled + safe player retry**:
   ```kotlin
   val renderersFactory = DefaultRenderersFactory(context)
       .setEnableDecoderFallback(true)
       .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
   ```
   *(If you keep a software fallback renderer enabled, enable it **as fallback only** via `EXTENSION_RENDERER_MODE_ON`, NOT `PREFER` — and NEVER switch renderers just because a UI surface rebounded.)*

2. **On unexpected `PlaybackException` during `setOutputSurface` (`IllegalArgumentException` cause)**:
   - Do **not** blindly fall back to an audio-only or slow software player without resetting the surface: release & recreate the player cleanly on the persistent `PlayerView`'s valid `SurfaceHolder`, seeking back to `lastKnownPositionMs`.

3. **Disable `MediaCodec` async queueing if experiencing codec state bugs on API 28**, or stick to Media3 default (API 28 uses synchronous MediaCodec path by default; avoid forcing experimental `forceEnableMediaCodecAsynchronousQueueing()` on API 28).

---

### Fix 3: Handle Multi-Codec / Broken 4K HLS Streams (`Aladdin.2019-hls` Pattern)

Make `ExoPlayer` resilient to playlists that mix 4K HEVC + H.264, unaligned durations, 5.1 audio defaults, duplicate tracks, and `User-Agent`-gated hosts:

1. **Cap Video Resolution, Bitrate & Mixed-Codec ABR in `DefaultTrackSelector`**:
   - On TVs/Android devices, block absurdly high-bitrate tracks (like `93 Mbps` `orig` 4K) and prevent switching between `HEVC` and `H.264` unless the user explicitly picks a 4K stream:
   ```kotlin
   val maxVideoWidth: Int
   val maxVideoHeight: Int
   val maxVideoBitrate: Int

   // Example: check display size & Android API / hardware capability
   // On 720p/1080p TVs (like Thomson LEDTV32HD) or API <= 29 low-RAM TVs:
   val trackParams = DefaultTrackSelector.Parameters.Builder(context)
       .setMaxVideoSize(1920, 1080)          // Excludes 3840x2160 'orig' on 1080p/720p TVs
       .setMaxVideoBitrate(15_000_000)       // Excludes 93 Mbps remux tracks (prevents Wi-Fi stalls & ABR thrashing)
       .setAllowVideoMixedMimeTypeAdaptiveness(false) // NEVER ABR-switch between avc1 (H.264) and hvc1 (HEVC)
       .setAllowVideoNonSeamlessAdaptiveness(false)   // Avoid hard decoder resets across incompatible tracks
       .setExceedVideoConstraintsIfNecessary(false)   // Strictly enforce cap unless no variant fits
       .setMaxAudioChannelCount(2)           // Prefer Stereo (e.g., audio/3_en) over 6ch downmix on TV speakers
       .setAllowAudioMixedChannelCountAdaptiveness(false)
       .build()

   val trackSelector = DefaultTrackSelector(context).apply {
       parameters = trackParams
   }
   ```
   - **If you want to support 4K explicitly as a manual Quality Picker option**: show `orig (4K HEVC)` as a user-selectable item in the Quality menu (calling `TrackSelectionOverride`), while keeping **Auto (ABR)** capped at `<= 1080p / <= 15 Mbps` with `allowVideoMixedMimeTypeAdaptiveness = false`.

2. **Server / Indexer Fix (`master.m3u8` generator — recommended alongside app fix)**:
   - Either **remove `orig/playlist.m3u8`** from the ABR `master.m3u8` (keep it as a separate Direct/4K Play option), **or** keep all ABR variants in the same codec family (`avc1`) and exact same keyframe/segment grid (`6.006s`, `1279` segments).
   - Set **Stereo 2.0 (`CHANNELS="2"`)** as `DEFAULT=YES` (instead of 5.1) for standard compatibility, and deduplicate subtitle `DEFAULT=YES` / identical track names.

3. **Fix `#EXTM3U` Source Errors (`o.ns3: Input does not start with the #EXTM3U header`)**:
   - **Always set a clean `User-Agent` and proper headers** in `OkHttpDataSource.Factory` / `DefaultHttpDataSource.Factory` (Cloudflare Workers returned `403` without an accepted `User-Agent`, whereas `ExoPlayer/1.0` got `200`).
   - **Do not force `HlsMediaSource`** when the stream URL isn't confirmed HLS (use `DefaultMediaSourceFactory` and only pass `MimeTypes.APPLICATION_M3U8` when URL/Content-Type is `.m3u8` / `mpegurl`).
   - Optionally validate/probe the URL with a lightweight request on an IO dispatcher (or catch `InvalidResponseCodeException` / `ParserException` cleanly) before falling back, so a `403` error doesn't trigger a video decoder switch!

---

### Fix 4: Fix Compose Performance, Frame Drops (`Davey!`) & D-Pad Focus Crash

1. **Break up the monolithic Player Screen composable** (`o.y74.x2` / `o.j44.v2` > 22,000 DEX instructions):
   - Extract `VideoPlayerHost`, `ControlsOverlay`, `SeekBarSection` (with its own 500ms ticker!), `AudioSubtitleTrackSheet`, and `ChannelOrPlaylistDrawer` into separate `@Composable` functions.
   - This eliminates the Android 9 ART `VerifyError` (`o.co0.b`), cuts JIT memory from 9 MB, and stops full-screen recompositions on every player tick.

2. **Throttle playback progress & eliminate per-frame allocations**:
   - Do **not** store `currentPositionMs` updated every 16ms–100ms in a top-level screen state read by the root composable containing `AndroidView`.
   - Read `player.currentPosition` every **500ms** inside `SeekBarSection` only, using `remember { ... }` for stable lambdas and immutable collections (`ImmutableList` / `remember(tracks)`).

3. **Fix `IllegalStateException: ActiveParent must have a focusedChild` (`12:40:07.778`)**:
   - Update `androidx.compose.ui` / `compose-bom` to the latest stable version.
   - Before dismissing/hiding any focusable overlay (controls OSD, track selector, dialog), call `rootPlayerFocusRequester.requestFocus()` (or `LocalFocusManager.current.clearFocus()` / move focus to a still-mounted parent) **before** removing the child composable from composition.

---

## 4. Verification Checklist After Applying Fixes

Re-capture `adb logcat` on Thomson TV (`192.168.29.139:5555`) while playing `Aladdin.2019-hls/master.m3u8` and verify:

1. **Zero surface swaps mid-playback**: `MediaCodec: [OMX.amlogic.avc.decoder.awesome] setting surface generation` increments **only once** per video open (not repeatedly, and never swaps `usage` from `0x402933` to `0x402b00`).
2. **Zero `native_setSurface` crashes**: No `ACodec: cannot change usage`, no `IllegalArgumentException at android.media.MediaCodec.native_setSurface`, and no `amcodec: codec_h_ioctl failed ... errno=9`.
3. **No 4K/HEVC ABR thrashing**: `OmxVideoDecoder` stays locked to `OMX.amlogic.avc.decoder.awesome` (`1280x720` or `1920x1080`) without switching into `3840x2160` `hvc1`.
4. **Clean UI & Focus**: No `Method exceeds compiler instruction limit`, `Davey!` / `Skipped frames` eliminated during playback, and zero `ActiveParent must have a focusedChild` crashes on D-pad navigation.
