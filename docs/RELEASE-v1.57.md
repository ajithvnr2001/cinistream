# CineStream 1.57 Preview · Pick subtitles from either movie

**Version code 57.** With **Mix editions**, choose a picture, a soundtrack and a subtitle track independently. Take all three from one movie, borrow just the captions from the second movie, or turn captions off. The two running times can differ by any amount. Versions 1.55 and 1.56 only offered A's subtitles.

## Install on a phone or Android TV

Use **`cinistream-v57-preview.apk`** in the 1.57 kit or the [1.57 prerelease](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.57) when public. This signed, minified build runs on Android 7/API 24 or newer and includes `arm64-v8a`, `armeabi-v7a` and `x86_64`. It updates the matching 1.54–1.56 Previews and installs beside the original app. The two packages keep separate history.

Open the verified APK in the device installer. With Android platform tools, authorize the device, check `adb devices -l` and run these commands in the version folder, substituting its serial:

```sh
printf '%s  cinistream-v57-preview.apk\n' c47ca8e35eea95d0252f84337971fa0279c5bf5ab1d8c26eb51b8315ae5537b7 | sha256sum -c -
adb -s YOUR_SERIAL install -r cinistream-v57-preview.apk
adb -s YOUR_SERIAL shell am start -n com.aistudio.cinestream.vqxkpm.preview/com.example.MainActivity
```

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `cinistream-v57-preview.apk` | 21,314,924 | `c47ca8e35eea95d0252f84337971fa0279c5bf5ab1d8c26eb51b8315ae5537b7` |
| `cinistream-v57-unsigned.apk` | 21,310,868 | `fb46a860d2c1c5418001fd700f583cf93fce422fd5a0f38d0ca2e97d095fadbc` |

Preview certificate SHA-256: `72326ee147b78526d169c8ee9c28b48d30bf69d1ca913f8982096ac9b0bdc6d6`. The unsigned build uses the original `com.aistudio.cinestream.vqxkpm` package and needs signing. Updating the original installation requires its historical key. See [signing and release instructions](RELEASE.md).

## Choose all three tracks

1. Play the copy whose full length you want as **A**. Tap the audio/quality badge, or focus it with the TV remote and press **OK**.
2. Choose **Mix editions**. Add **B** via **Open file**, enter a direct movie address and choose **Combine**, or pick a movie from your playlists.
3. Choose the picture under **Resolution** and the soundtrack under **Audio**. An **Auto** row adapts within its own movie.
4. Open **Subtitles** beside **Remove B**. Choose an A track, a B track or **Off**. The main sheet also has subtitle rows below the audio choices. The badge shows sound, captions and picture, in that order: `B:TA · A:CC · A:1080p` means Tamil sound from B, captions from A and A's 1080p picture.

| Picture | Sound | Main subtitles (keep picture and sound fixed) |
| --- | --- | --- |
| A · 1080p | A · English | Any supported A or B track, or Off |
| A · 1080p | B · Tamil (or any B language) | Any supported A or B track, or Off |
| B · 2160p | A · English (or any A language) | Any supported A or B track, or Off |
| B · 2160p | B · Tamil | Any supported A or B track, or Off |

These are examples. For two pictures, four soundtracks and one subtitle track per movie you have **2 × 4 × 3 = 24 choices**, counting Off. Every additional subtitle track works with all eight picture/sound pairs. Identical subtitle names within the same movie get numbers. Changing sound or picture preserves the chosen captions, including Off when another track is marked default or forced. If only one movie has captions, you can still use them over either picture. If neither has captions, you can import a file.

Use **Load File** or **Subtitle URL** to add a main subtitle to A. Playlist movies can also supply `subtitleUrl` and `subtitleLabel` for each edition. If B's optional subtitle file fails to load, CineStream can retry B without it. Adjust **Subtitle Delay** for a constant caption offset and **Sync** for audio. **Dual Subtitles** controls a separate top overlay; remove it too if you want both layers hidden.

## Different running times

- **B ends first:** A continues with its most recent choices, including the last A caption or Off. B rows disappear. Rewind into the overlap to restore the requested mix. This also works when attaching B after it has ended or borrowing only B's captions.
- **A ends first:** the picture stops, audio goes silent and captions clear at A's end, including when a cue from B would normally last longer. Replay keeps the chosen tracks.
- **Remove B:** return to A at the current position. Resume within the session keeps an attached B. A owns the saved title and timeline; a fresh start from history opens A alone.

Use two different, readable, seekable, single-period on-demand movies with known positive durations. Live streams and embedded YouTube players cannot be mixed. A failed second movie or a 25-second preparation timeout returns to A. Playback aligns elapsed times; extra scenes or different playback speeds can still cause drift.

## Verification

**Android build:** 296 of 298 tests passed across 36 suites; the two optional S3/Tigris and YouTube integration tests were skipped. Zero failures and zero lint errors. Debug/Preview/Sideload lint warnings: 70/59/59. The Media3 selector test exercises 120 combinations (six pictures × four audio tracks × five subtitle choices including Off). Other tests cover a B cue spanning A's end, a previously stalled HLS switch and selecting B captions after B audio has buffered to A's end. The publisher passed 20 offline tests.

**Device output:** Android 15/API 35 phone and Android 16/API 36 TV profiles, with two matching x86_64 emulator instances per profile sharing the matrix work. Each ran the signed APK above. The tests compared displayed pictures to numbered source frames, read actual caption pixels with OCR and measured test tones recorded from Android output. The two English subtitle tracks read **ALPHA** for A and **BRAVO** for B. The SRT files read **DELTA** and **ECHO**.

**Final measurements: 288/288 matrix selections, 450/450 moving picture, sound and caption pairs, 335/335 control assertions.** The signed 1.57 build ran the full plan, including complete repeats of the two adaptive sessions, TV import and TV remote route. No matching app crash was logged. A separate phone check of B captions after buffering passed all three pairs.

| Check | Phone | TV |
| --- | ---: | ---: |
| Matrix selections | 144 | 144 |
| All moving pairs | 223 | 227 |
| Scored pictures | 501 | 509 |
| Control records | 19 | 20 |
| Individual control assertions | 153 | 182 |
| Silence checks | 3 | 3 |

The matrix covers both picture sources × four soundtracks (A English and B Tamil, English and Hindi) × A captions, B captions and Off × either movie shorter × MP4, MKV and HLS × both devices. The additional recordings cover mixed formats, adaptive video, same-language and forced tracks, a missing subtitle on either or both sides, playlist files, imports, delay controls, failed sources, boundaries, remote navigation and upgrades. The 450 pairs include the 288 matrix cases.

| Example | Profile | Video input | Frames | Expected audio | Measured | Captions in both pictures |
| --- | --- | --- | --- | ---: | ---: | --- |
| `hd-tamil` | phone | A 1920×1080 | 604 → 740 | B Tamil 660 Hz | 660.07 Hz | BRAVO |
| `uhd-english` | phone | B 3840×2160 | 1113 → 1201 | A English 440 Hz | 439.93 Hz | ALPHA |
| `hd-tamil` | TV | A 1920×1080 | 519 → 659 | B Tamil 660 Hz | 659.83 Hz | BRAVO |
| `uhd-english` | TV | B 3840×2160 | 1397 → 1552 | A English 440 Hz | 439.73 Hz | ALPHA |

Both HD/4K paths were also checked with the other movie's captions and Off. These are input dimensions confirmed in the HLS streams and player. The screens were 720×1600 and 1280×720. Physical ARM, low-memory TV, physical 4K, HDR and Dolby Vision playback need separate hardware checks.

Measured captions across 1,010 scored pictures: **ALPHA** 292, **BRAVO** 390, **DELTA** 32, **ECHO** 8, **OFF** 288. Off had at most 0 white pixels; visible captions had at least 531. The lowest recorded counter correlation was 0.9496. The highest quadrant error was 11.86. Across all pairs, the counter advanced 17.75–28.07 source frames per elapsed second and the largest tone error was 0.27 Hz. The minimum over 1366 matrix renderer intervals was 20.92 callbacks per media second.

- **Paused seeks:** first pause → forward 20 s across B's end → rewind 20 s. The original limits require exact clock changes, a 480 ± 6 frame advance and return within six frames. The largest measured frame error was 5. The software AVC workaround on API 35 Ranchu phones now limits FFmpeg frame decoding to two threads. The two 1.56 phone HLS misses remain documented with that version.
- **HLS:** Taking B's picture while retaining A's WebVTT could stall an earlier build when A's audio or subtitles took over timestamp adjustment. `EditionHlsMediaSource` resets the affected streams at the same position. The six previously failing combinations passed on both profiles: 25.31–26.19 source frames per second, largest tone error 0.22 Hz, correct text in all 24 pictures. The QA README lists the twelve measurements.
- **Switching just the subtitles after buffering:** B's audio could reach the end of A in the buffer while a new subtitle was still loading. The player now waits for the pending text, too. The phone showed BRAVO at frames 1547 → 1678 over A's moving picture, with B Hindi at 1100.19 Hz, before any rewind. See `buffered/` and `measurements/requests.csv` in the QA archive.
- **End and replay:** all six shorter-A stops ended at 28,016–28,173 ms, within 27,950–28,300 ms. The largest steady audio peak was 0 on the 16-bit scale. An earlier MKV build reached 29,010 ms when a B caption overlapped A's end. After using Media3's direct text renderer for final-period cutoff, the MKV readings were phone 28,168 ms, TV 28,173 ms. The player clears both caption layers at End and restores the selection on replay.
- **TV:** all 29 D-pad checks and four moving playback samples used only direction keys, OK and Back after catalog launch. **Upgrade:** 1.56 → 1.57 retained app identity, a single history entry, resume and subsequent mixed playback on both profiles (9/9 checks each). A cold restart reopened A alone.

## Try it and inspect the measurements

**See the captions without installing the app:** extract the full `QA-v57.zip` and open `subtitles.html` in a browser with JavaScript and Opus support. The viewer works offline. Choose Phone or Android TV, try the 12 HD and 4K examples or **All 288 combinations**, then switch A, B and Off. Each selection shows the original pair of screenshots with the Android audio recorded between them. Tap a picture to enlarge it. Lower the volume before playing the test tones.

**On your device:** follow the QA `README.md`. Play `movies/cA.mp4`, attach `movies/cB28.mp4` and try **A · English**, **B · English** and **Off** in Subtitles. Keep A's picture and sound while borrowing B's captions. Rewind after B ends. Reverse the lengths with `cA28.mkv` and `cB.mkv`. Try `duplicates.mkv` for two English tracks and a Tamil track. `serve_fixtures.py` can serve the supplied catalogs, byte ranges and HLS streams over an ADB reverse connection.

With Python 3.12, NumPy 1.26.4, opencv-python-headless 4.10.0.84, FFmpeg/ffprobe and Tesseract 5.3.4 with English data, run in the extracted QA directory:

```sh
sha256sum --quiet -c SHA256SUMS.txt
python3 -B verify_captions.py . --jobs 2
```

The archive includes 1,010 scored pictures, 456 Android output recordings including six silence checks, control screenshots and measurements. The first two pictures per upgrade control are from 1.56. The repeated words identify the active captions; they cannot measure millisecond-level lip or cue sync.

The README explains 57 earlier failed records and 74 successful companion records, including end-of-movie defects and HLS stalls on earlier builds. On the signed build, both initial adaptive sessions, a separate caption check and the TV remote route reached A's end during measurement. A swipe closed the TV subtitle sheet before a URL import. On two TV repeats, background pixels made the text reader add a character to BRAVO despite identical letter pixels. The archive preserves these attempts alongside complete repeats using the same pass criteria.

For source, builds, the combined publishing kit and installation troubleshooting, see the [Preview guide](PREVIEW_RELEASES.md).
