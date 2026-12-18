# CineStream 1.56 Preview · Mix movies of different lengths

**Version code 56.** Choose any supported picture from A or B and any supported soundtrack from A or B. There is no limit on the difference between running times. Start the copy whose **full length** you want to watch as A.

## Install on a phone or Android TV

Use **`cinistream-v56-preview.apk`** from the 1.56 kit or the corresponding [GitHub prerelease](https://github.com/ajithvnr2001/cinistream/releases) once published. This signed, minified build supports Android 7/API 24 and newer, with `arm64-v8a`, `armeabi-v7a` and `x86_64`. It installs beside the original 1.53 app and updates the matching 1.54 and 1.55 Previews in place. Their Preview history stays in the Preview app.

Open the APK in a trusted installer, or authorize the intended device, check `adb devices -l` and run the following from the version folder. Replace `YOUR_SERIAL` with that device's serial.

```sh
printf '%s  cinistream-v56-preview.apk\n' 8d47b2f07633ac9381b18abf123142e99defb4c7fc1fe3457f408185265ef4c7 | sha256sum -c -
adb -s YOUR_SERIAL install -r cinistream-v56-preview.apk
adb -s YOUR_SERIAL shell am start -n com.aistudio.cinestream.vqxkpm.preview/com.example.MainActivity
```

The **Preview certificate** SHA-256 is `72326ee147b78526d169c8ee9c28b48d30bf69d1ca913f8982096ac9b0bdc6d6`. The `-unsigned.apk` is an original-package build for maintainers. It needs the historical signing identity to update the original app. See [build, signing and verification instructions](RELEASE.md).

## Choose picture and sound

1. Start A. Open the audio/quality badge, for example **EN · 1080p**. On TV, use the D-pad and **OK**.
2. Choose **Mix editions**. Choose **Open file**, enter a direct movie link and select **Combine**, or pick one movie from your playlists. Wait for B's tracks to appear.
3. Pick a **Resolution** and **Audio** independently. The badge displays **audio first**. English on A and English on B are separate tracks. Each **Auto** follows only its edition's available qualities.

| Picture | Sound | Example badge |
| --- | --- | --- |
| A · 1080p | A · English | `A:EN · A:1080p` |
| A · 1080p | B · Tamil | `B:TA · A:1080p` |
| B · 2160p | A · English | `A:EN · B:2160p` |
| B · 2160p | B · Tamil | `B:TA · B:2160p` |

The listed tracks must exist and be playable on the device. A controls the clock, watch history, subtitles and separately attached audio. **Remove B** restores A's choices at the current position. **Resume** in the same session keeps the mix. A new movie or cold restart clears B.

### When the running times differ

- **Shorter B:** The sheet shows when B will end. At that point (or after seeking past it), playback switches to A's previous tracks and hides the unavailable B choices. A silent A cannot supply replacement sound. Rewind before the displayed time to restore the mix. You can even attach B after its end, then rewind to select its tracks.
- **Longer B:** Playback stops at A's end, even if both tracks come from B. Start the longer movie as A to watch the rest.
- **Different edits:** Both sources follow the same elapsed time. Use **Sync** for a constant offset. Different intros, missing scenes or speed changes may cause dialogue to drift. The player does not stretch or recut either movie.

Use distinct, readable, seekable, single-period on-demand movies with known durations. Live/dynamic streams, YouTube embeds and entire channel lists do not qualify. If B cannot play or takes more than 25 seconds to prepare, the player returns to A. Two remote sources can require more bandwidth.

## Check playback

Extract `QA-v56.zip` and **turn down the volume**: the soundtracks are test tones. `movies/A.mp4` has a blue picture and 440 Hz English. `movies/B.mp4` has an orange picture and 660 Hz Tamil, 880 Hz English and 1100 Hz Hindi. Both last 125 seconds. `A28.mp4` and `B28.mp4` are shorter extracts.

Play A with B28. Try each sound with each picture. Let B end, confirm A continues, rewind to 00:15, then seek past 00:28 while paused. Repeat with A28 and B and verify that **Play** restarts the short movie. The archive's `README.md` explains how to recheck the recorded frames and Android audio offline.

## Verification

The local Android build passed **287 tests in 36 suites** with two optional live integrations skipped (S3/Tigris and YouTube) and zero failures. Lint reported zero errors and 90/58/58 warnings for Debug/Preview/Sideload. Both APKs passed 16 KiB ZIP alignment. The signed Preview matches the 1.54 and 1.55 Preview certificate. The combined publisher passed 17 offline tests.

The Android 15 phone (API 35) and Android 16 TV (API 36) emulators ran the signed Preview identified above. Picture checks matched the visible counter and all four quadrants against the source. Sound checks measured the dominant frequency in recordings of Android audio output. Selecting a row in the menu alone was not counted as proof of playback.

| Check | Observed result |
| --- | --- |
| 1.55 → 1.56 Preview | 8/8 upgrade checks per device. Same app UID, one history entry, moving A picture from the saved point. A/B mix after upgrade, A alone after cold restart. |
| Both length orders, approximately 88 and 125 seconds | **96/96** combinations: 48 on each device. Two pictures × four soundtracks × MP4/MKV/HLS × two length orders. Largest tone error 0.22 Hz. |
| Repeated TV HLS switch | Eight additional selections passed. The A picture with B English returned 880.09 and 880.05 Hz in the two extra runs and 880.11 Hz in the matrix. The full matrix and repeats had 465 sampled renderer intervals, all with advancing frame callbacks. |
| HD and 4K, 125-second A and 92-second B | On both profiles A 1080p + B Tamil measured 660.21 Hz. B 2160p + A English measured 439.86 Hz on the phone and 439.91 Hz on TV. Switching back to A 1080p + B Tamil also passed. |
| Shorter B | All ten natural crossings continued on A. Paused seeks, rewind, late attachment, track availability and removal were exercised. |
| Longer B | All ten stops on the shorter A ended at 28,018–28,173 ms. The last picture held. All ten post-stop recordings were silent after settling. Playback restarted from the beginning. |
| More playback paths | Mixed MP4/MKV/HLS sources, separate Auto ladders, unavailable or live B, late attachment and recovery. TV passed 23/23 D-pad checks and three remote-driven playback pairs. |
| Evidence replay | **219/219 moving picture/audio pairs** (207 primary and 12 phone comparisons). All 560 scored pictures matched their recorded frame numbers. Progress across pairs was 20.84–29.14 source frames per elapsed second. **431/433 control checks** passed, with two paused-preview precision misses. No app crash-buffer matches. |

**Known limitation: paused still-frame precision.** On the phone, two direct 20-second HLS seeks advanced 473 instead of 480 source frames, one frame outside the ±6-frame criterion. The first reading was 330 → 803 → 323 with player positions 13,806 → 33,806 → 13,806 ms. A second reading, allowing additional time for clock sampling, was 334 → 807 → 329 at 13,983 → 33,983 → 13,983 ms. A took over past B's end, rewind restored B and moving playback resumed with the expected sound. The TV HLS comparison was 328 → 808 → 328.

The initial phone MP4 and HLS trials also missed the forward limit by one frame. Subsequent MP4 measurements passed. Comparing two already-seeked stills after a preparatory rewind and forward passed for MP4 and HLS, but does not resolve the direct HLS misses. `QA-v56.zip` retains the initial measurements, two stale-clock readings, corrected comparisons and both failed controls. Its replay verifier checks the reported results; `python3 verify_unequal.py . --strict` returns failure for the two misses. The archive also retains earlier TV trials where the controls covered the picture or the catalog lacked focus. Waiting for the controls to hide and pressing Down twice to select the first movie allowed both retests on the same APK.

**HLS correction.** An earlier candidate passed 95 of the 96 combinations. On Android TV, A's HLS picture stalled while B's English tone continued. The player recovered, but the picture jumped from frame 959 to 1204 in 4.646 seconds. A separate regression reproduced an HLS cache handoff race: a stale reader could receive headers after the segment's bytes had moved to the cache. The new code gives the bytes to only one owner and retries the cache before loading directly. `completedHlsSegmentCannotBeClaimedThroughAStaleInFlightReference` failed before the fix and passed afterward. The cause of the original TV stall was not traced conclusively.

The tests use synthetic, time-aligned media and x86_64 emulators. Decoded resolution and captured pictures do not establish physical 4K display performance. Physical ARM devices, low-memory TVs, HDR/Dolby Vision output, VPN connectivity and live authenticated services require separate verification.

## Build and publish

The complete `cinistream-v56-source-docs.zip` contains the buildable tagged project, wrapper, tests, workflow and guides. Use [the Android build commands](RELEASE.md) in the extracted project, then run `python3 -B -m unittest discover -s scripts -p 'test_publish*.py' -bv`. A local Preview uses that machine's debug signer; use the distributed APK for an in-place Preview update.

Use **`cinistream-v56-release-kit.zip`**, Git, GitHub CLI and Python 3.11+. Check its hash against the handoff before extracting. The current `publish-cinistream.py` manages all three releases. Keep it with `v1.56.json`, `cinistream-github.bundle` and the three version folders. On the prepared server run `python3 -B /mnt/data/publish-cinistream.py --check` then `python3 -B /mnt/data/publish-cinistream.py --prompt`.

On another machine, start in the extracted kit root. Clone once. If using an existing non-shallow checkout with a local `main`, skip the clone and pass `--repo /path/to/cinistream` to the check and publish commands.

```sh
sha256sum -c SHA256SUMS.txt
git clone --no-tags --single-branch --branch main https://github.com/ajithvnr2001/cinistream.git checkout
python3 -B publish-cinistream.py --check
python3 -B publish-cinistream.py --prompt
```

The offline check imports both bundles into a temporary bare repository. The 1.56 bundle and alternative cumulative binary patch start at 1.53. The patch is for `git apply --index` on that base; it cannot restore commits or tags.

**`--prompt` publishes.** Use a private terminal and a fresh fine-grained GitHub token for **ajithvnr2001/cinistream** only, with Contents and Workflows read/write and Actions read. Enter it once at the hidden prompt. No additional login is required. Omitting the mode flag publishes with existing GitHub CLI authorization.

The publisher checks existing assets, pushes exactly the three release branches and their annotated tags atomically and waits for successful Android verification on each target branch commit. It preserves the two earlier tags and uploads, stages eight 1.56 files in a draft, verifies their digests, publishes 1.56 and adds download links to both earlier pages. After an interruption, inspect the reported state and rerun with the verified kit. To repeat the automatic public check, run `python3 -B publish-cinistream.py --verify`. It verifies public refs, CI, links, all 22 reported asset digests, manifests and the actual three signed APK downloads. See the [combined publisher guide](PREVIEW_RELEASES.md) for details and troubleshooting.
