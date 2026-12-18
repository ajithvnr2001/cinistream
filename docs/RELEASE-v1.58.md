# CineStream 1.58 Preview · Find a film or episode

**Version code 58.** Open a catalog, combine filters and go straight to the matching film or episode. Back returns to your results. For YouTube, one title and one timeline stay on the video. The CineStream controls sit below it.

## Install on a phone or Android TV

Use **`cinistream-v58-preview.apk`** from the kit or the [1.58 prerelease](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.58) when public. The signed, minified Preview supports Android 7/API 24 and newer, with `arm64-v8a`, `armeabi-v7a` and `x86_64`. It updates matching 1.54–1.57 Previews in place. It installs alongside the original app with separate history.

Open the verified APK in Android's installer. If you use Android platform tools, authorize your device, check `adb devices -l` and substitute its serial below. Run from the version folder:

```sh
printf '%s  cinistream-v58-preview.apk\n' fac68c156d6c5527c83d094f8e19208a63084b94fb9061f27eab8c62e16889ff | sha256sum -c -
adb -s YOUR_SERIAL install -r cinistream-v58-preview.apk
adb -s YOUR_SERIAL shell am start -n com.aistudio.cinestream.vqxkpm.preview/com.example.MainActivity
```

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `cinistream-v58-preview.apk` | 21,350,460 | `fac68c156d6c5527c83d094f8e19208a63084b94fb9061f27eab8c62e16889ff` |
| `cinistream-v58-unsigned.apk` | 21,346,176 | `d38d62f865d27cf5776a11b6ccd721db75c1d3d3d0088b775596b8389c012941` |
| `eg-playlist-v5.json` | 5,592 | `4401625b3ade7bac2f9a6185ca5c809ecafe334d17a450145359e3c0493a4b09` |
| `QA-v58.zip` | 172,126,641 | `0877115e801ab856ab699bf43d8dc94d73ebd61386083dd1174b4fe2c7a602f1` |

The Preview signing certificate SHA-256 is `72326ee147b78526d169c8ee9c28b48d30bf69d1ca913f8982096ac9b0bdc6d6`. The unsigned file uses the original `com.aistudio.cinestream.vqxkpm` package. Updating that installation requires its original signing key. See [build and signing instructions](RELEASE.md).

## Try the new browser

1. Open **JSON Catalog → File** and select `eg-playlist-v5.json` from this release. **URL** also accepts a raw JSON feed. Older catalogs still open; all new labels are optional.
2. Select **Collections → Filters → Year → 2010**. Open the result for *Blender double feature*. The matching film is *Sintel*. A year on one film and a language on a different film cannot satisfy a combined filter.
3. Go **Back**, choose **Reset**, select **Series** and search for `S1E2`. Inside a series you can search across seasons and filter by availability or watch progress. Use **Reset** to recover from an empty search.
4. Reset the catalog and choose **Filters → Language → Tamil**. *Kolangal* uses episode order. The music playlist keeps its original order. In a YouTube queue, **`Ep 4`** searches for an explicit title such as *Episode 04*. **`#692`** means the original list position. **Ep ↑** or **Ep ↓** sets both the display order and Previous/Next. Search and watch filters only narrow the displayed rows.
5. On TV, from a result use **Left** for filters and **Right** for **Jump**. Use **First**, **Last** or an intermediate row. Use the keyboard's **Search**, or physical **Enter** or **Down** to focus the first result; press **OK** to open it. On a narrow phone, swipe the chip row for more choices.

See the [v5 field reference, navigation and offline conversion guide](PLAYLIST-v5.md). `python3 -B scripts/upgrade_playlist_v5.py old.json new-v5.json` writes a new file. Keep personal catalogs private. The release example contains ten public entries.

## Quality and playback

- **YouTube and YouTube Music:** choose **Quality** below the video. On a phone tap the video and open **Settings → Quality** if available. On TV this action focuses YouTube. Try **Left/Right**, **OK** and **Back**. A label like **Quality · 720p** is the last level reported by YouTube. A plain **Quality** means there is no recognized report. The [IFrame API](https://developers.google.com/youtube/iframe_api_revision_history) does not support forcing a resolution or listing levels, and the [embedded player must stay visible](https://developers.google.com/youtube/terms/required-minimum-functionality).
- **Full screen** hides the toolbar. **Back** restores it. **Queue** and **Catalog** pause and hide the embedded player while browsing. On an embed refusal, use **Retry** or **Open in YouTube**. The handoff includes the known position in whole seconds. If there is no handler, use the link or QR code. An embed restriction keeps the selected video; a missing video (code 100) can advance the queue.
- **Playlist length:** the public feed usually covers about 15 recent videos. A restricted YouTube Data API v3 key entered on the device permits metadata pagination up to 1,000 items, subject to quota. It does not change embed permissions. Keep keys out of playlists and builds.
- **Direct media:** select an available resolution or Auto in CineStream's audio/quality control. The catalog's **Resolution label** is metadata. **Mix editions** retains independent A/B picture, sound and subtitles or Off. A owns history and the timeline. If B ends first, A continues; rewind to return to the mix. A longer B stops with A. See [Mix editions](RELEASE-v1.57.md) for the controls and source requirements.

## Verification

**Build:** 313 tests passed in 39 suites, two optional live integrations skipped (S3/Tigris and YouTube), zero failures. Lint reported zero errors and 72/61/61 warnings for Debug/Preview/Sideload. The publisher and converter passed 23 and six offline tests respectively. Both APKs passed the SDK, ABI, phone and Leanback launcher and 16 KiB ZIP alignment checks. The Preview verified with APK Signature Scheme v2.

**Test devices:** two x86_64 phone emulators (API 35, 720×1600) and two x86_64 TV emulators (API 36, 1280×720). One phone/TV pair ran the browser and provider checks. The second pair ran upgrades and direct playback. All used the signed 1.58 APK identified above, with the distributed 1.57 Preview for the pre-upgrade steps.

| Recorded on 1.58 unless noted | Phone | TV |
| --- | ---: | ---: |
| Browser and YouTube screens | 36 | 46 |
| Moving picture, audio and caption pairs | 27/27 | 27/27 |
| Playback control cases | 7/7 | 7/7 |
| Individual control checks, including upgrades | 52/52 | 52/52 |
| Scored pictures, including two pre-upgrade frames each | 71 | 71 |
| Android audio recordings, including one end-silence check each | 28 | 28 |

### Browser and YouTube results

- A generated 103-title catalog included a 1,000-row queue. Both profiles reached the endpoints, found *Big Buck Bunny | Episode 04* at **List 692** and focused an unavailable item without playing it. Sorted Next reached 05, Previous returned to 04 and Queue highlighted the selection. The phone's last row and Play action fit above the navigation bar. The queue uses repeated public video IDs; this was a local navigation test.
- The public example loaded all ten entries on both profiles. The two Tamil feeds returned 15 items each without a key. In a separate TV remote-only route, **Sort → Title Z–A → Series → `u` → Search** focused *Open Movies Showcase* with *Big Buck Bunny* as the match. **OK** opened S1 E1.
- Quality guidance, TV focus and traversal, Retry, phone app handoff and TV QR decoding were exercised. The TV WebView expanded from 1280×640 to 1280×720; Back restored Quality focus. A stable expanded phone measurement was unavailable before provider refusal. A Compose test exercised Full screen, Back and simulated quality events through the WebView bridge.
- **Provider limits:** YouTube returned code 150 or a sign-in challenge. The 15-second startup recovery retained the requested episode. Native quality menu choices, live resolution changes, playback in the external app and authenticated pagination were not confirmed.

### Direct media and upgrades

This is a focused 1.58 regression run. Per profile, the 27 moving pairs covered six adaptive HLS selections (A and B at 180p, 360p and Auto), both unequal MP4 endings, mixed MP4/MKV, working and missing playlist captions, missing or live B recovery, and post-upgrade output.

| Measurement | Phone | TV |
| --- | --- | --- |
| 1.57 → 1.58, two frames before and two after resume | 162 → 435 / 584 → 655 | 155 → 429 / 576 → 647 |
| After upgrade: A picture, B Tamil, B subtitles | 659.96 Hz, BRAVO | 660.07 Hz, BRAVO |
| Cold start: A alone, subtitles Off | 439.82 Hz | 439.89 Hz |
| Pause → +20 s across B's end → −20 s, source frames | 479 → 956 → 476 | 434 → 914 → 434 |
| Same seeks, player clock (ms) | 19,945 → 39,945 → 19,945 | 18,073 → 38,073 → 18,073 |
| A ends first, stop time / last B frame | 28,150 ms / 671 | 28,158 ms / 674 |

Both upgrades retained the app identity and one history entry (9/9 checks each). At A's end the captions cleared, the steady audio amplitude was zero and replay restarted near the beginning. No package crash matched the captured checks.

Independent replay read 142 pictures: **BRAVO** 58, **ALPHA** 24, **DELTA** 16, **ECHO** 4 and **Off** 40. Visible captions had at least 531 white pixels in the measured area and Off had zero. The minimum counter correlation was 0.9489, maximum quadrant error 11.53 and maximum tone error 0.22 Hz. Counters advanced 25.53–26.23 source frames per elapsed second. Across 205 qualifying renderer intervals the minimum was 23.58 callbacks per media second. These checks measure visible movement and track identity. Physical ARM devices, low-memory TVs, physical 4K/HDR/Dolby Vision output and VPN connectivity still need separate checks.

## Inspect the evidence

Extract **`QA-v58.zip`** completely. Open **`tour.html`** for a guided tour of 24 phone and TV screens. The archive includes all 82 browser screens, 80 accessibility summaries, two visual Quality checks, the measured pictures and recordings, CSV tables and reusable test catalogs. Lower the volume before playing the test tones.

Follow `README.md` in that archive for dependencies and the loopback test server. With Python 3.11+, NumPy, OpenCV, FFmpeg/ffprobe and Tesseract with English data, run inside the extracted directory:

```sh
sha256sum --quiet -c SHA256SUMS.txt
python3 -B verify58.py --jobs 2
```

The offline verifier checks the 694 listed files, remeasures pictures, captions, tones, QR and silence, and reconciles recorded navigation, upgrade and playback observations. See the [Preview guide](PREVIEW_RELEASES.md) for source, the combined release kit and publication.
