# CineStream 1.54–1.58 · Download, install and publish

**Choose [1.58 Preview](RELEASE-v1.58.md) for catalog filters, episode search and YouTube controls below the video.** Try the [public v5 example](../eg-playlist-v5.json) or open an older catalog. The [combined publishing procedure](#publish-with-one-python-file) uses one `publish-cinistream.py` for all five releases.

**1.57** added independent A/B subtitles. **1.56** added different running times. **1.55** introduced Mix editions for copies of nearly equal length. Both 1.55 and 1.56 use captions from A only. **1.54** includes earlier playback fixes. All five support phones and Android TV from Android 7 (API 24) and include `arm64-v8a`, `armeabi-v7a` and `x86_64`.

| Installable file | Size | Release page | SHA-256 list | Test evidence |
| --- | ---: | --- | --- | --- |
| **[1.58 Preview APK](https://github.com/ajithvnr2001/cinistream/releases/download/v1.58/cinistream-v58-preview.apk)** | 21,350,460 bytes | [Playlist v5 and YouTube](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.58) | [1.58 checksums](https://github.com/ajithvnr2001/cinistream/releases/download/v1.58/SHA256SUMS.txt) | [QA 1.58](https://github.com/ajithvnr2001/cinistream/releases/download/v1.58/QA-v58.zip) |
| **[1.57 Preview APK](https://github.com/ajithvnr2001/cinistream/releases/download/v1.57/cinistream-v57-preview.apk)** | 21,314,924 bytes | [Independent subtitles](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.57) | [1.57 checksums](https://github.com/ajithvnr2001/cinistream/releases/download/v1.57/SHA256SUMS.txt) | [QA 1.57](https://github.com/ajithvnr2001/cinistream/releases/download/v1.57/QA-v57.zip) |
| **[1.56 Preview APK](https://github.com/ajithvnr2001/cinistream/releases/download/v1.56/cinistream-v56-preview.apk)** | 21,312,536 bytes | [Different lengths](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.56) | [1.56 checksums](https://github.com/ajithvnr2001/cinistream/releases/download/v1.56/SHA256SUMS.txt) | [QA 1.56](https://github.com/ajithvnr2001/cinistream/releases/download/v1.56/QA-v56.zip) |
| **[1.55 Preview APK](https://github.com/ajithvnr2001/cinistream/releases/download/v1.55/cinistream-v55-preview.apk)** | 21,310,640 bytes | [Mix editions](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.55) | [1.55 checksums](https://github.com/ajithvnr2001/cinistream/releases/download/v1.55/SHA256SUMS.txt) | [QA 1.55](https://github.com/ajithvnr2001/cinistream/releases/download/v1.55/QA-v55.zip) |
| **[1.54 Preview APK](https://github.com/ajithvnr2001/cinistream/releases/download/v1.54/cinistream-v54-preview.apk)** | 21,281,744 bytes | [Playback fixes](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.54) | [1.54 checksums](https://github.com/ajithvnr2001/cinistream/releases/download/v1.54/SHA256SUMS.txt) | [QA 1.54](https://github.com/ajithvnr2001/cinistream/releases/download/v1.54/QA-v54.zip) |

Use the versioned links or expand **Assets** on the [Releases page](https://github.com/ajithvnr2001/cinistream/releases). Previews are prereleases and may not appear under “Latest.” Until 1.58 is published use `cinistream-v58/cinistream-v58-preview.apk` from the verified kit.

## Install and try it

1. Download the file ending in **`-preview.apk`**. On a phone, open the completed download and confirm **Install**. On TV, transfer the APK to a device you control and open it with the TV's file manager, or install from a computer with Android platform tools. If using ADB, authorize the intended device first.
2. Install 1.58 directly, or update a matching 1.54–1.57 Preview. All use `com.aistudio.cinestream.vqxkpm.preview`. Your original 1.53 app has a different package and its own history.
3. Open **Samples → Offline demo**. Check moving pictures, pause, seek and resume. To test upgrading, start a longer movie, exit and locate the title under **Continue Watching** before and after installing 1.58.

With Android platform tools, run the following in the version folder. Replace `YOUR_SERIAL` with the intended device from the first command.

```sh
adb devices -l
adb -s YOUR_SERIAL install -r cinistream-v58-preview.apk
adb -s YOUR_SERIAL shell am start -n com.aistudio.cinestream.vqxkpm.preview/com.example.MainActivity
```

A version downgrade or a different signing key can block installation. Keep the existing app and its data; use a matching newer build or another test device. `-unsigned.apk` is the original package for maintainers. It needs signing before installation. See [signing and device checks](RELEASE.md).

### Verify a download

Download `SHA256SUMS.txt` from the **same tag** as the APK. Use separate directories for each version. On Linux, run from the directory containing the APK and manifest:

```sh
sha256sum --check --ignore-missing SHA256SUMS.txt
```

Look for the **APK filename** followed by `OK`. With Android SDK build tools installed you can also run `apksigner verify --print-certs cinistream-v58-preview.apk`. All five distributed Previews use the same signing certificate.

| What to compare | SHA-256 |
| --- | --- |
| 1.58 Preview APK | `fac68c156d6c5527c83d094f8e19208a63084b94fb9061f27eab8c62e16889ff` |
| Public v5 example | `4401625b3ade7bac2f9a6185ca5c809ecafe334d17a450145359e3c0493a4b09` |
| 1.57 Preview APK | `c47ca8e35eea95d0252f84337971fa0279c5bf5ab1d8c26eb51b8315ae5537b7` |
| 1.56 Preview APK | `8d47b2f07633ac9381b18abf123142e99defb4c7fc1fe3457f408185265ef4c7` |
| 1.55 Preview APK | `d9ce26dc6acdcb1cee2f40931c0bef225dbd72d453047f2c25521ca0ffa5d3c9` |
| 1.54 Preview APK | `e52921d5a810f02d447d33bc224a36a2f15cdee3d30d7a5578eec1240333ccca` |
| Preview signing certificate | `72326ee147b78526d169c8ee9c28b48d30bf69d1ca913f8982096ac9b0bdc6d6` |

## Browse a playlist in 1.58

1. Open **JSON Catalog → File** with [eg-playlist-v5.json](https://github.com/ajithvnr2001/cinistream/releases/download/v1.58/eg-playlist-v5.json) from the release or use **URL** with a raw JSON feed. Existing v3/v4 catalogs work. The [playlist guide](PLAYLIST-v5.md) covers optional labels and offline conversion.
2. Select **Collections** and filter for **Year → 2010** to find *Sintel*. Open the result. Back returns to your filtered view. Reset and search **Series** for `S1E2` to find a specific episode. From a TV result use **Left** for filters or **Right** for Jump.
3. Reset, filter by **Language → Tamil** and open a playlist. **Ep 4** matches an explicit episode number and **#692** a source list position. The keyless feed usually contains only about 15 recent items. Sorting changes Previous and Next. Search and watch filters only narrow the view.
4. Choose **Quality** below a YouTube video to reach its controls. Use YouTube's **Settings → Quality** if available. A reported resolution may appear beside the button. For restricted embeds choose **Open in YouTube**. Direct streams retain CineStream's resolution selector.
5. For an offline tour, extract **QA-v58.zip** and open **tour.html**. See the [1.58 verification results](RELEASE-v1.58.md#verification) for actual controls, measured playback and provider limitations.

## Mix picture, sound and subtitles in 1.57 and 1.58

1. Play the first movie (**A**). Tap the audio and quality indicator, for example **EN · 1080p**. On TV, focus it and press **OK**.
2. Choose **Mix editions**. Open a second copy (**B**) using **Open file**, a direct video URL followed by **Combine**, or a movie in your playlists. TV focus starts on **Open file**; move up for the URL or down for the catalog.
3. Pick **A · 1080p** for the picture and **B · Tamil** for sound. The indicator reads audio first: **B:TA · A:1080p**. Try **B · 2160p** with **A · English** if available. Each **Auto** selection adapts within its own edition.
4. Choose **Subtitles** next to **Remove B**. Pick a track labeled **A · …** or **B · …**, or **Off**. Each choice works with either picture and any available audio. A badge such as **B:TA · A:CC · A:1080p** identifies sound, captions and picture, in that order. Identically named tracks within an edition are numbered.
5. Use **Subtitle Delay** for a constant caption offset, **Sync** for audio, and **Load File** or **Subtitle URL** to add a file to A. A playlist may already supply an extra file for either movie. **Dual Subtitles** has its own controls for the second, top layer.
6. **Remove B** restores A's previous tracks at the current position. A owns history. **Resume** keeps the mix in the current session. A fresh start opens A alone.

Start the copy whose full length you want as A. When B ends first, A continues with its latest tracks, including an A caption or Off. Rewind into the overlap to get B back. A longer B stops with A. Each movie must be seekable, on demand, single-period and of known duration. Version 1.55 alone limited the difference to 1% of A's runtime, bounded to 0.5–2 seconds. Live streams and YouTube embeds are unsupported. Missing scenes and mismatched speeds can affect sync. If B's optional caption file fails, CineStream can retry without it. When B fails or preparation exceeds 25 seconds, playback returns to A.

**Compare the recordings offline:** extract `QA-v57.zip` in full. Open `subtitles.html` in a browser with JavaScript and Opus support. Try A captions, B captions and Off for both phone and TV. Choose **All 288 combinations** to pick the picture, soundtrack, format and duration order separately. Each selection has two actual screenshots and a recording of the Android output. Lower the volume before playing the tones.

**Try the supplied test movies:** copy `movies/cA.mp4`, `movies/cB.mp4`, `movies/cA28.mp4` and `movies/cB28.mp4` to the device. A has a blue label, an English track at 440 Hz and **ALPHA** captions. B has an orange label, Tamil at 660 Hz, English at 880 Hz, Hindi at 1100 Hz and **BRAVO** captions. These are test tones. Switch one choice at a time. Play cA with cB28 and rewind after B ends. Then play cA28 with cB; playback should stop and captions should clear at about 00:28. The archive's `README.md` explains how to check the evidence.

## Source, builds and tests

Use the [1.58 source ZIP](https://github.com/ajithvnr2001/cinistream/releases/download/v1.58/cinistream-v58-source-docs.zip) or `cinistream-v58/cinistream-v58-source-docs.zip` in the kit. Both contain the buildable tagged project. For 1.58, [1.57](https://github.com/ajithvnr2001/cinistream/releases/download/v1.57/cinistream-v57-source-docs.zip) and [1.56](https://github.com/ajithvnr2001/cinistream/releases/download/v1.56/cinistream-v56-source-docs.zip), each branch and tag identify the same commit. The [1.54 app tag](https://github.com/ajithvnr2001/cinistream/tree/v1.54) and [1.55 app tag](https://github.com/ajithvnr2001/cinistream/tree/v1.55) identify the original tested Android source. Their branches carry subsequent CI, documentation and publisher updates. The **Complete source and docs** links on those releases use the reviewed branch commits. GitHub's automatic **Source code** links refer to the original tags. The updated source archives exclude old root APKs and lab captures.

The 1.58 tree stops tracking legacy lab files from the 1.53 base. Earlier commits still contain them. The cumulative 1.58 patch is forward-only for those deletions so it can omit the removed contents. Apply it only to a separate, clean 1.53 worktree. Use the bundle to restore exact release refs.

Use a clean workspace, JDK 21, Android platform 36.1, build tools 36.0.0, Android platform tools and Python 3.11+. Set `ANDROID_HOME` to your SDK. Open the extracted project in Android Studio or use the included Gradle wrapper. For a Git checkout:

```sh
git clone --branch release/v1.58 https://github.com/ajithvnr2001/cinistream.git
cd cinistream
./gradlew --no-configuration-cache --max-workers=2 \
  :app:testDebugUnitTest :app:lintDebug :app:assemblePreview :app:lintPreview \
  :app:assembleSideload :app:lintSideload
python3 scripts/release_report.py
python3 -B -m unittest discover -s scripts -p 'test_*.py' -bv
```

Use the corresponding branch for earlier versions. The clone needs the branch to be public. A ZIP user should start in the extracted project directory at `./gradlew`. If an extractor drops executable permissions, use `bash gradlew` instead. Local Preview builds use the build machine's debug key. They can differ from the distributed APK in signature and version-control metadata.

| Area | Where to look |
| --- | --- |
| Android package, versions, signing and dependencies | `app/build.gradle.kts`, `gradle/libs.versions.toml` |
| Catalog and episodes | `player/JsonPlaylistParser.kt`, `model/CatalogIndex.kt`, `ui/player/BrowseControls.kt`, `ui/player/JsonPlaylistSheet.kt`, `ui/player/SeriesDetailSheet.kt`, `scripts/upgrade_playlist_v5.py` |
| YouTube playback, focus and handoff | `ui/player/YouTubePlayback.kt`, `ui/player/YouTubePlayerSurfaceHost.kt`, `ui/player/YouTubeHandoff.kt` |
| Playback, transport, recovery and sync | `app/src/main/java/com/example/player/`, [playback engine](DECODER_AND_PLAYBACK_ENGINE.md) |
| Edition timing, track selection and controls | `EditionMediaSource.kt`, `EditionHlsMediaSource.kt`, `EditionTrackSelector.kt`, `CinePlayerManager.kt`, `ui/player/EditionPicker.kt`, `ui/player/AudioQualitySheet.kt`, `ui/player/SubtitleSheet.kt` |
| Caption files, offsets and rendering | `player/SubtitleHelper.kt`, `player/AudioSyncMediaSource.kt`, `ui/player/SubtitleSheet.kt`, `ui/player/PlayerScreen.kt` |
| State, history and inputs | [Architecture](ARCHITECTURE.md), [playlists and media sources](PLAYLIST_AND_CDN_GUIDE.md) |
| Regression suites and device troubleshooting | `app/src/test/java/com/example/`, [test playbook](TESTING_AND_TROUBLESHOOTING.md) |
| Build report, CI and publishing | `scripts/release_report.py`, `.github/workflows/android.yml`, `scripts/publish-cinistream.py` |

The Android builds passed 265 tests in 1.54, 279 in 1.55, 287 in 1.56, 296 in 1.57 and **313 in 1.58**. Each skipped two optional service integrations (S3/Tigris and YouTube). Lint reported zero errors. The 1.58 publisher and converter passed 29 offline Python tests. The [1.58 measurements](RELEASE-v1.58.md#verification) cover 82 browser screens, 54 moving pairs, 104 control checks and upgrades from 1.57. The [1.57 playback report](RELEASE-v1.57.md#verification) covers its full 288-choice subtitle matrix. The [1.56 report](RELEASE-v1.56.md#verification) includes the two missed paused HLS still-frame tolerances. Physical ARM, low-memory TV, physical 4K displays, HDR and Dolby Vision require hardware checks.

## Publish with one Python file

Use **`cinistream-v58-release-kit.zip`**. It contains one current `publish-cinistream.py` for `ajithvnr2001/cinistream`, with its lock, release assets and history. The script uses Git for the exact branch and annotated tag objects and GitHub CLI (`gh`) for the API. Install Git, Python 3.11+ and `gh`. A source ZIP alone lacks Git history and signed binaries. Use the publisher and lock from the same kit.

```text
publish-cinistream.py
v1.58.json
cinistream-github.bundle
cinistream-v54-source-docs.zip
cinistream-v55-source-docs.zip
cinistream-v54/  (7 files)
cinistream-v55/  (7 files)
cinistream-v56/  (8 files, including the source ZIP)
cinistream-v57/  (8 files, including the source ZIP)
cinistream-v58/  (9 files, including the source ZIP and eg-playlist-v5.json)
README.md
SHA256SUMS.txt
```

Each version folder contains the signed Preview APK, unsigned original-package APK, QA ZIP, release report, Git bundle, cumulative patch and `SHA256SUMS.txt`. Keep the supplied files intact. `v1.58.json` pins the 1.58 commit, annotated tag object and manifest digest. Verify the ZIP against the independently supplied SHA-256 before using the kit. Use only the reviewed public example for release; keep personal catalogs elsewhere.

### Prepared server

From a private terminal on the machine containing `/mnt/data` and `/root/cinistream`, run:

```sh
python3 -B /mnt/data/publish-cinistream.py --check
python3 -B /mnt/data/publish-cinistream.py --prompt
```

`--check` is offline. **`--prompt` writes to GitHub**. Use a **fresh, short-lived fine-grained token** restricted to `ajithvnr2001/cinistream`: **Contents: read/write**, **Workflows: read/write**, **Actions: read**. Enter it once at the hidden prompt. No separate `gh auth login` is needed. Revoke previously exposed tokens and revoke temporary access when finished. Omitting all mode flags performs a real publication with existing CLI authorization.

### Another machine

Open a private terminal in the extracted kit root. The first command checks 45 files. Run the clone command once. A full `main` checkout with the HTTPS origin supplies the public 1.53 base `b96453bae38beb9ce23f688570a8f2e7797752f4`.

```sh
sha256sum -c SHA256SUMS.txt
git clone --no-tags --single-branch --branch main https://github.com/ajithvnr2001/cinistream.git checkout
python3 -B publish-cinistream.py --check
python3 -B publish-cinistream.py --prompt
```

For an existing checkout use `--repo /path/to/cinistream` instead of cloning. From the 1.58 repository root, the equivalent offline command is `python3 -B scripts/publish-cinistream.py --repo . --assets /path/to/extracted-kit --check`. `--assets` defaults to the script's directory. The publisher first looks for `checkout` in that kit, then `/root/cinistream`, then the current directory. The script and kit must match.

### What success looks like

1. `--check` hashes the 39 release files. It imports four bundles (`cinistream-github.bundle` and the 1.56, 1.57 and 1.58 bundles) into a temporary bare repository. It checks ten release refs, history, workflow, publishers and the tagged public example. Your checkout supplies `main`. Publication repeats this check.
2. The publisher checks write authorization and existing prereleases before pushing. All eight public 1.54–1.57 refs must already match. It atomically creates the missing `release/v1.58` branch and `v1.58` annotated tag, then checks the returned objects. It never pushes `main`.
3. All five **Android verification** push runs must pass for their exact branch commits. Keep the terminal open. The publisher prints each run URL and waits up to 50 minutes.
4. The script stages the nine 1.58 assets in a draft, checks names, byte counts and SHA-256 digests and publishes the prerelease. It then updates the four older download sections with links to all five signed APKs, preserving editorial notes and matching assets. Only the Git push is atomic. A later failure can leave refs, a draft or a published page awaiting completion. Rerun with the same verified kit after resolving the reported issue.
5. Look for five **Verified public APK**, three **Verified public source** and one **Verified public example** lines. This last step anonymously verifies public refs, tag targets, exact CI runs, release links, manifests and all 39 reported digests. It downloads and checks the five signed APKs, three uploaded source ZIPs and the v5 example in memory. To repeat the check without a token, CLI or Git checkout, keep the script and trusted `v1.58.json` together and run `python3 -B publish-cinistream.py --verify`.

### If a step fails

| Message or symptom | Next step |
| --- | --- |
| Wrong checkout, unexpected refs or files | Use a clean clone and the matching top-level bundle and folders. Resolve divergence by review; avoid force-pushing or moving the tags. |
| HTTP 403 or workflow write rejected | Check the selected repository and permissions. Enter the new authorization only in the terminal prompt. |
| Android verification failed | Open the printed run link. Review the first failing step. For a transient runner failure, rerun that check on GitHub, then repeat the publisher. A source change needs a new reviewed build. |
| Interrupted upload | Rerun the same publisher. It reuses matching uploads and stops on unexpected or mismatched assets. Inspect a failed draft before replacing files. |
| Public link returns 404, rate limit or interrupted download | Check the release is public, then retry `--verify` after GitHub updates or the anonymous API allowance resets. This last step is read-only. Investigate a checksum mismatch before using the file. |
