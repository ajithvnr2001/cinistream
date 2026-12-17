# CineStream 1.55 · Mix editions

Version code 55. Play the picture from one copy of a movie with the sound from another. For example, you can watch **A · 1080p** with **B · Tamil**, then switch to **B · 2160p** with **A · English** without starting the movie over.

## How to use it

1. Start the first movie (**A**). Open the audio and resolution button on the player bar, such as **EN · 1080p**. On TV, focus it and press **OK**.
2. Choose **Mix editions**. Paste a direct HTTP(S) video URL and choose **Combine**, use **Open file**, or select a movie under **From your playlists**. On TV, focus starts on **Open file**. Move up for the URL field or down for the catalog.
3. Select **Audio** and **Resolution** independently. A and B distinguish duplicate languages and qualities. **A · Auto** and **B · Auto** each adapt within one edition. The badge shows audio first: **B:TA · A:1080p**.
4. Use **Sync** for a constant audio offset. **Remove B** restores A's last audio and video choices at the current position.

A owns subtitles and watch history. **Resume** retains the mix in the same app session. Opening a new movie or restarting the app clears B. If B is unavailable, incompatible or takes longer than 25 seconds to prepare, the player returns to A.

## Compatibility

Choose two seekable, single-period, on-demand copies of the **same cut** with known durations. Live streams and YouTube embeds cannot be combined. Running times may differ by up to 1% of A's length, with a minimum tolerance of 0.5 seconds and a maximum of 2 seconds. The player cannot align missing scenes, different introductions or different playback speeds. Two remote copies may use more bandwidth. Only tracks supported by the device can be selected.

This version also fixes caption reselection during a final cue, prevents short sidecars from shortening the movie, keeps TV sheet controls visible during D-pad navigation and fixes stale pictures after a resolution change on the Goldfish AVC decoder.

## Verification

Tests used minified Preview builds on an Android 15 phone emulator (API 35) and Android 16 TV emulator (API 36), both x86_64. **Iteration 08 is the final Preview**; the other numbers identify earlier development builds. Generated movies had distinct picture labels, 24 fps counters and separate test tones for each audio track. Checks compared all four picture quadrants and measured Android audio output.

| Test | Result |
| --- | --- |
| MP4, MKV and adaptive HLS (04–05, repeated on 08) | 48/48 combinations passed on the final APK: two video sources × four audio tracks × three formats × two devices. This includes English from both editions as distinct choices. |
| Switching and recovery (iteration 04) | Both devices passed cross-format selections, quality changes, file selection and cancellation, URL correction, silent video, rejection of live sources and return to A after a short or missing B. Each source received its own test header on all 84 requests. |
| Playback controls (04) | Pause held the same frame, rewind moved the picture back, and Resume kept the mix. Removing B restored A's locked 180p quality and separately attached audio in their respective tests. |
| HD and UHD (04–07) | Both played A 1080p with B Tamil and 720p in both directions. TV switched to B 2160p with A English and back to A 1080p with B Tamil. Phone 2160p progress varied in early trials (16.4 and 22.46 source frames/s). Over 40 seconds with identical video and audio, the matched comparison measured 23.45 mixed versus 23.30 direct. |
| Captions and external audio (07–08) | Off → On worked on A and on B's picture. A 125-second movie kept playing after a 12-second subtitle ended. MP4/M4A and HLS/HLS audio switching, rewind and Resume passed on both devices. |
| TV remote (08) | All 23 remote-only checks and four catalog filtering trials passed. Both footer buttons remained visible through attachment, switching and removal. |
| Preview upgrade (08) | 8/8 checks on each device. Installing over 1.54 Preview retained app identity, progress and one history entry. Mixed audio measured about 660 Hz. After a cold restart, only A returned, at about 440 Hz. |

**Synchronization (06):** Compared recorded 1.9 kHz pulses with the visible counter against a direct control. Stable median offsets for direct / mixed / after rewind were −15.3 / +14.2 / +48.2 ms on phone and +22.0 / +33.0 / +49.0 ms on TV. Measured rewinds were 9.951 s and 10.053 s, respectively. Stable windows exclude the first seven seconds and the interval from two seconds before to four seconds after the seek. The QA archive includes all 68 scored pulses. The largest absolute stable-window offset was 161.8 ms on TV.

**Build:** 279 tests passed, two opt-in service tests skipped (S3/Tigris and YouTube), zero failures. Lint found zero errors and 90 Debug / 58 Preview / 58 Sideload warnings.

**Installation:** The signed Preview installs beside the original app and updates the matching 1.54 Preview. The original-package build requires the historical signing key to update 1.53. See [release instructions](RELEASE.md). The emulator measurements establish decoded sizes and picture progress. Physical ARM devices, low-memory TVs, 4K display output, HDR and Dolby Vision still need hardware testing.
