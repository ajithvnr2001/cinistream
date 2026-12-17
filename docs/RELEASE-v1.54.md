# CineStream 1.54 · playback and reliability

Version code 54. Use the side-by-side Preview to try the changes. See [release checks](RELEASE.md) for the original package, signing and hardware checklist.

## Audit follow-up

| Finding | Change | Verification during development |
| --- | --- | --- |
| CS-01 | Correcting an invalid URL keeps the text field stable, including keyboard Enter. | 20 reject → clear and replace → play cycles per device; stable process and visible motion. |
| CS-02 | Detect delimiter-free AVC selectively in standalone TS and HLS, including sidecar audio. Keep non-picture data with the next picture. | 12 fixtures per device, including live, VOD, CMAF and non-IDR cases. All 20 long trials showed over 60 seconds of motion. Pause, rewind and resume worked in 24/24 trials; all 16 applicable restarts retained position. |
| CS-03 | Native x86_64 playback, ordered decoder teardown and cancellation of stale recovery. Keep stationary surfaces on legacy devices and ARM TVs. | 50 HEVC → AVC/VP9 transitions per emulator including foreground changes, no process loss. Physical ARM checks pending. |
| CS-04 | Added a built-in offline demo, refreshed remote samples and added offline recovery. | All four cards played. Network-disabled phone and TV both recovered to the offline demo. |
| CS-05 | Added lowercase HLS intent matching alongside legacy senders. | Five HLS MIME spellings and local content with read permission played on each device. |
| CS-06 | Provider-specific error, Retry, browser handoff and TV QR code. | YouTube rejected embedding here (150); fresh Retry, phone handoff, TV QR and 15-entry public playlist import verified. Embedded playback still depends on YouTube. |
| CS-07/08 | Observable guide and programme rollover; count programmes once even with aliases. | Both schedules appeared and updated without reopening. Four records displayed as four. |
| CS-09 | Require a confident IMDb match and prefer explicit IDs. | Synthetic titles kept their metadata; a known ID returned the expected year and poster. |
| CS-10 | Report observed HTTP protocol separately from client preference. | Observed HTTP/1.1, HTTP/2 and HTTP/3 on corresponding streams. |
| CS-11 | Bound retries, respect retry hints and fail over to an available mirror sooner. | Two 503 responses per device; visible picture within 1.989 s on phone and 2.011 s on TV in the local scenario. Resume preserved. |
| CS-12 | Restore merged sidecar identity and use explicit playlist language before file metadata. | Measured 880 → 440 → 880 Hz on Android output for MP4/M4A and HLS/HLS. The attached tone survived rewind and resume. |
| CS-13/14 | Use supported Media3 calls and explicit opt-ins. Use controlled completion in prefetch tests. | Zero lint errors; five isolated prefetch reruns and full tests passed. |
| CS-15/16 | Version checks and release summaries use build outputs. Android plurals handle filtered title counts. | Checked minified package metadata, repeated filtering and singular `1 title`. |
| CS-17 | Wait for the initial surface, queue cold navigation, report rendered buffers and use native FFmpeg for non-secure AVC on API 35 Ranchu phone emulators in Auto mode. | 80 starts across VP9, AV1, FLV and live CMAF showed motion. Independent window recordings exposed intermittent AVC flicker. After the fix, Auto selected FFmpeg on all 10 FLV starts and both MP4 and HLS controls: 1,663 matched window pictures, no intermediate dark samples or crashes. Phone PiP frames advanced 288 → 384 and 485 → 555 after returning. |

Device evidence spans minified development iterations on Android 15 phone and Android 16 TV x86_64 emulators. Frame checks used visible 24 fps counters, screenshots, recordings and renderer telemetry. Physical display, ARM/low-memory TV, 4K/HDR/Dolby Vision and VPN checks remain open. Live authenticated integrations require configured services.
