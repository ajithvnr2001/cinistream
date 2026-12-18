# CineStream 1.56, 1.55 and 1.54 · Download, install and publish

**Choose [1.56 Preview](RELEASE-v1.56.md) for different running times.** A sets the timeline. If B ends first, A continues and rewinding brings the mix back. The [combined publishing procedure](#publish-with-one-python-file) uses a single `publish-cinistream.py` for all three versions.

Choose **1.55** to reproduce the original Mix editions behavior. Choose **1.54** to check the earlier playback fixes or test an upgrade. All three support phones and Android TV from Android 7 (API 24) and include `arm64-v8a`, `armeabi-v7a` and `x86_64`.

| Installable file | Size | Release page | SHA-256 list | Test evidence |
| --- | ---: | --- | --- | --- |
| **[1.56 Preview APK](https://github.com/ajithvnr2001/cinistream/releases/download/v1.56/cinistream-v56-preview.apk)** | 21,312,536 bytes | [Different lengths](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.56) | [1.56 checksums](https://github.com/ajithvnr2001/cinistream/releases/download/v1.56/SHA256SUMS.txt) | [QA 1.56](https://github.com/ajithvnr2001/cinistream/releases/download/v1.56/QA-v56.zip) |
| **[1.55 Preview APK](https://github.com/ajithvnr2001/cinistream/releases/download/v1.55/cinistream-v55-preview.apk)** | 21,310,640 bytes | [Mix editions](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.55) | [1.55 checksums](https://github.com/ajithvnr2001/cinistream/releases/download/v1.55/SHA256SUMS.txt) | [QA 1.55](https://github.com/ajithvnr2001/cinistream/releases/download/v1.55/QA-v55.zip) |
| **[1.54 Preview APK](https://github.com/ajithvnr2001/cinistream/releases/download/v1.54/cinistream-v54-preview.apk)** | 21,281,744 bytes | [Playback fixes](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.54) | [1.54 checksums](https://github.com/ajithvnr2001/cinistream/releases/download/v1.54/SHA256SUMS.txt) | [QA 1.54](https://github.com/ajithvnr2001/cinistream/releases/download/v1.54/QA-v54.zip) |

Use the versioned links or expand **Assets** on the [Releases page](https://github.com/ajithvnr2001/cinistream/releases). Previews are prereleases and may not appear under “Latest.” Until 1.56 is published use `cinistream-v56/cinistream-v56-preview.apk` from the verified kit.

## Install and try it

1. Download the file ending in **`-preview.apk`**. On a phone, open the completed download and confirm **Install**. On TV, transfer the APK to a device you control and open it with the TV's file manager, or install from a computer with Android platform tools. If using ADB, authorize the intended device first.
2. Install 1.56 directly, or update a matching 1.54 or 1.55 Preview. All use `com.aistudio.cinestream.vqxkpm.preview`. Your original 1.53 app has a different package and its own history.
3. Open **Samples → Offline demo**. Check moving pictures, pause, seek and resume. To test upgrading, start a longer movie, exit and locate the title under **Continue Watching** before and after installing 1.56.

With Android platform tools, run the following in the version folder. Replace `YOUR_SERIAL` with the intended device from the first command.

```sh
adb devices -l
adb -s YOUR_SERIAL install -r cinistream-v56-preview.apk
adb -s YOUR_SERIAL shell am start -n com.aistudio.cinestream.vqxkpm.preview/com.example.MainActivity
```

A version downgrade or a different signing key can block installation. Keep the existing app and its data; use a matching newer build or another test device. `-unsigned.apk` is the original package for maintainers. It needs signing before installation. See [signing and device checks](RELEASE.md).

### Verify a download

Download `SHA256SUMS.txt` from the **same tag** as the APK. Use separate directories for each version. On Linux, run from the directory containing the APK and manifest:

```sh
sha256sum --check --ignore-missing SHA256SUMS.txt
```

Look for the **APK filename** followed by `OK`. With Android SDK build tools installed you can also run `apksigner verify --print-certs cinistream-v56-preview.apk`. All three distributed Previews use the same signing certificate.

| What to compare | SHA-256 |
| --- | --- |
| 1.56 Preview APK | `8d47b2f07633ac9381b18abf123142e99defb4c7fc1fe3457f408185265ef4c7` |
| 1.55 Preview APK | `d9ce26dc6acdcb1cee2f40931c0bef225dbd72d453047f2c25521ca0ffa5d3c9` |
| 1.54 Preview APK | `e52921d5a810f02d447d33bc224a36a2f15cdee3d30d7a5578eec1240333ccca` |
| Preview signing certificate | `72326ee147b78526d169c8ee9c28b48d30bf69d1ca913f8982096ac9b0bdc6d6` |

## Mix two editions in 1.56 or 1.55

1. Play the first movie (**A**). Tap the audio and quality indicator, for example **EN · 1080p**. On TV, focus it and press **OK**.
2. Choose **Mix editions**. Open a second copy (**B**) using **Open file**, a direct video URL followed by **Combine**, or a movie in your playlists. TV focus starts on **Open file**; move up for the URL or down for the catalog.
3. Pick **A · 1080p** for the picture and **B · Tamil** for sound. The indicator reads audio first: **B:TA · A:1080p**. Try **B · 2160p** with **A · English** if available. Each **Auto** selection adapts within its own edition.
4. Use **Sync** for constant audio delay. **Remove B** restores A's previous tracks at the current position. A controls captions and history. **Resume** keeps the mix in the current session. A fresh start opens A alone.

Each copy must be a seekable on-demand movie with one period and a known duration. **1.55 only** allows a difference of 1% of A's runtime, bounded to 0.5–2 seconds. **1.56 removes this limit.** Live streams and YouTube embeds are unsupported. Missing scenes and mismatched speeds can still affect sync. If B fails or preparation exceeds 25 seconds, playback returns to A.

**Try the supplied test movies:** extract `QA-v56.zip` and copy `movies/A.mp4`, `movies/B.mp4`, `movies/A28.mp4` and `movies/B28.mp4` to the device. Lower the volume first. A has a blue label and 440 Hz English audio. B has an orange label, 660 Hz Tamil, 880 Hz English and 1100 Hz Hindi. Switch sound without changing the picture and vice versa. Play A with B28 and rewind after B ends. Then play A28 with B; playback should stop when A ends at about 00:28. For 1.55 use the two equal-length movies. The archive's `README.md` explains how to check the saved evidence.

## Source, builds and tests

The [1.56 source ZIP](https://github.com/ajithvnr2001/cinistream/releases/download/v1.56/cinistream-v56-source-docs.zip) and `cinistream-v56/cinistream-v56-source-docs.zip` in the kit contain the buildable tagged project. The 1.56 branch and tag identify the same commit. The [1.54 app tag](https://github.com/ajithvnr2001/cinistream/tree/v1.54) and [1.55 app tag](https://github.com/ajithvnr2001/cinistream/tree/v1.55) identify the original tested Android source. Their branches carry subsequent CI, documentation and publisher updates. The **Complete source and docs** links on those releases use the reviewed branch commits. GitHub's automatic **Source code** links refer to the original tags. The updated source archives exclude old root APKs and lab captures.

Use a clean workspace, JDK 21, Android platform 36.1, build tools 36.0.0, Android platform tools and Python 3.11+. Set `ANDROID_HOME` to your SDK. Open the extracted project in Android Studio or use the included Gradle wrapper. For a Git checkout:

```sh
git clone --branch release/v1.56 https://github.com/ajithvnr2001/cinistream.git
cd cinistream
./gradlew --no-configuration-cache --max-workers=2 \
  :app:testDebugUnitTest :app:lintDebug :app:assemblePreview :app:lintPreview \
  :app:assembleSideload :app:lintSideload
python3 scripts/release_report.py
python3 -B -m unittest discover -s scripts -p 'test_publish_cinistream.py' -bv
```

Use the corresponding branch for earlier versions. The clone needs the branch to be public. A ZIP user should start in the extracted project directory at `./gradlew`. If an extractor drops executable permissions, use `bash gradlew` instead. Local Preview builds use the build machine's debug key. They can differ from the distributed APK in signature and version-control metadata.

| Area | Where to look |
| --- | --- |
| Android package, versions, signing and dependencies | `app/build.gradle.kts`, `gradle/libs.versions.toml` |
| Playback, transport, recovery and sync | `app/src/main/java/com/example/player/`, [playback engine](DECODER_AND_PLAYBACK_ENGINE.md) |
| Edition timing, track selection and controls | `EditionMediaSource.kt`, `EditionTrackSelector.kt`, `CinePlayerManager.kt`, `ui/player/EditionPicker.kt`, `ui/player/AudioQualitySheet.kt` |
| State, history and inputs | [Architecture](ARCHITECTURE.md), [playlists and media sources](PLAYLIST_AND_CDN_GUIDE.md) |
| Regression suites and device troubleshooting | `app/src/test/java/com/example/`, [test playbook](TESTING_AND_TROUBLESHOOTING.md) |
| Build report, CI and publishing | `scripts/release_report.py`, `.github/workflows/android.yml`, `scripts/publish-cinistream.py` |

The Android builds passed 265 tests in 1.54, 279 in 1.55 and 287 in 1.56. Each skipped two optional service integrations (S3/Tigris and YouTube). Lint reported zero errors. The evidence covers x86_64 phone and Android TV emulators. In 1.56, all 96 unequal-length combinations and 219 picture/audio pairs passed. Two phone HLS checks missed a paused still-frame tolerance; see [results and limits](RELEASE-v1.56.md#verification). Physical ARM, low-memory TV, physical 4K displays, HDR and Dolby Vision require hardware checks.

## Publish with one Python file

Use **`cinistream-v56-release-kit.zip`**. It contains one current `publish-cinistream.py` for `ajithvnr2001/cinistream`, with its lock, release assets and history. The script uses Git for the exact branch and annotated tag objects and GitHub CLI (`gh`) for the API. Install Git, Python 3.11+ and `gh`. A source ZIP alone lacks Git history and signed binaries. The earlier `cinistream-release-kit.zip` and its older publisher are historical copies.

```text
publish-cinistream.py
v1.56.json
cinistream-github.bundle
cinistream-v54-source-docs.zip
cinistream-v55-source-docs.zip
cinistream-v54/  (7 files)
cinistream-v55/  (7 files)
cinistream-v56/  (8 files, including the source ZIP)
README.md
SHA256SUMS.txt
```

Each version folder contains the signed Preview APK, unsigned original-package APK, QA ZIP, release report, Git bundle, cumulative patch and `SHA256SUMS.txt`. Keep the supplied files intact. `v1.56.json` pins the 1.56 commit, annotated tag object and manifest digest. Verify the ZIP against the independently supplied SHA-256 before using the kit.

### Prepared server

From a private terminal on the machine containing `/mnt/data` and `/root/cinistream`, run:

```sh
python3 -B /mnt/data/publish-cinistream.py --check
python3 -B /mnt/data/publish-cinistream.py --prompt
```

`--check` is offline. **`--prompt` writes to GitHub**. Use a **fresh, short-lived fine-grained token** restricted to `ajithvnr2001/cinistream`: **Contents: read/write**, **Workflows: read/write**, **Actions: read**. Enter it once at the hidden prompt. No separate `gh auth login` is needed. Revoke previously exposed tokens and revoke temporary access when finished. Omitting all mode flags performs a real publication with existing CLI authorization.

### Another machine

Open a private terminal in the extracted kit root. The first command checks 28 files. Run the clone command once. A full `main` checkout with the HTTPS origin supplies the public 1.53 base `b96453bae38beb9ce23f688570a8f2e7797752f4`.

```sh
sha256sum -c SHA256SUMS.txt
git clone --no-tags --single-branch --branch main https://github.com/ajithvnr2001/cinistream.git checkout
python3 -B publish-cinistream.py --check
python3 -B publish-cinistream.py --prompt
```

For an existing checkout use `--repo /path/to/cinistream` instead of cloning. From the 1.56 repository root, the equivalent offline command is `python3 -B scripts/publish-cinistream.py --repo . --assets /path/to/extracted-kit --check`. `--assets` defaults to the script's directory. The publisher first looks for `checkout` in that kit, then `/root/cinistream`, then the current directory. The script and kit must match.

### What success looks like

1. `--check` hashes all 22 release files. It uses a temporary bare repository to import `cinistream-github.bundle` and `cinistream-v56/cinistream-v56.bundle`, and checks the six refs, history, workflow and publisher. Your checkout supplies `main` without a manual bundle import. Publication repeats this check.
2. The publisher checks write authorization and existing prerelease assets before pushing. It submits the three branch and three tag refs atomically. It permits the reviewed 1.54/1.55 documentation fast-forwards, preserves their annotated tags, creates the 1.56 branch and tag and verifies GitHub's returned objects. `main` is a separate review decision.
3. All three **Android verification** push runs must pass for their exact branch commits. Keep the terminal open. The publisher prints each run URL and waits up to 50 minutes.
4. The script uploads missing files to a 1.56 draft, checks names, byte counts and SHA-256 digests and publishes the prerelease. It then updates the older download sections with links to all three signed APKs, preserving editorial notes and matching assets. Only the Git push is atomic. A later failure can leave refs, a draft or a published page awaiting completion. Rerun with the same verified kit after resolving the reported issue.
5. Look for three **Verified public APK** lines. This last step anonymously verifies all public refs, tag targets, exact CI runs, release links, manifests and 22 reported digests. It downloads the three actual signed APKs into memory. To repeat the check without a token, CLI or Git checkout, keep the script and trusted `v1.56.json` together and run `python3 -B publish-cinistream.py --verify`.

### If a step fails

| Message or symptom | Next step |
| --- | --- |
| Wrong checkout, unexpected refs or files | Use a clean clone and the matching top-level bundle and folders. Resolve divergence by review; avoid force-pushing or moving the tags. |
| HTTP 403 or workflow write rejected | Check the selected repository and permissions. Enter the new authorization only in the terminal prompt. |
| Android verification failed | Open the printed run link. Review the first failing step. For a transient runner failure, rerun that check on GitHub, then repeat the publisher. A source change needs a new reviewed build. |
| Interrupted upload | Rerun the same publisher. It reuses matching uploads and stops on unexpected or mismatched assets. Inspect a failed draft before replacing files. |
| Public link returns 404, rate limit or interrupted download | Check the release is public, then retry `--verify` after GitHub updates. An APK checksum mismatch requires investigation before installation. |
