# CineStream 1.54 and 1.55 · Download, install and publish

Choose **1.55** for everyday use or to mix editions. Choose **1.54** to check the earlier playback fixes or test an upgrade. Both APKs work on Android phones and Android TV from Android 7 (API 24) and include `arm64-v8a`, `armeabi-v7a` and `x86_64`.

| Installable file | Size | Release page | SHA-256 list | Test evidence |
| --- | ---: | --- | --- | --- |
| **[1.55 Preview APK](https://github.com/ajithvnr2001/cinistream/releases/download/v1.55/cinistream-v55-preview.apk)** | 21,310,640 bytes | [Mix editions](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.55) | [1.55 checksums](https://github.com/ajithvnr2001/cinistream/releases/download/v1.55/SHA256SUMS.txt) | [QA 1.55](https://github.com/ajithvnr2001/cinistream/releases/download/v1.55/QA-v55.zip) |
| **[1.54 Preview APK](https://github.com/ajithvnr2001/cinistream/releases/download/v1.54/cinistream-v54-preview.apk)** | 21,281,744 bytes | [Playback fixes](https://github.com/ajithvnr2001/cinistream/releases/tag/v1.54) | [1.54 checksums](https://github.com/ajithvnr2001/cinistream/releases/download/v1.54/SHA256SUMS.txt) | [QA 1.54](https://github.com/ajithvnr2001/cinistream/releases/download/v1.54/QA-v54.zip) |

GitHub lists these as **prereleases**. Use the versioned links or expand **Assets** on the [Releases page](https://github.com/ajithvnr2001/cinistream/releases). The downloads become public when each release is published. Each signed APK is attached to its own tag. The release notes link to both versions.

## Install and try it

1. Download the file ending in **`-preview.apk`**. On a phone, open the completed download and confirm **Install**. On TV, transfer the APK to a device you control and open it with the TV's file manager, or install from a computer with Android platform tools. If using ADB, authorize the intended device first.
2. Install 1.55 directly, or install 1.54 first if you want to test the upgrade. **1.55 replaces 1.54 Preview** and preserves its history. Both use `com.aistudio.cinestream.vqxkpm.preview`. Your original 1.53 app has a different package and its own history.
3. Open **Samples → Offline demo**. Check moving pictures, pause, seek and resume. To test upgrading, start a longer movie, exit and locate the title under **Continue Watching** before and after installing 1.55.

```sh
adb devices
adb install -r cinistream-v55-preview.apk
adb shell am start -n com.aistudio.cinestream.vqxkpm.preview/com.example.MainActivity
```

For multiple devices use `adb -s SERIAL install -r cinistream-v55-preview.apk`. A version downgrade or a different signing key can block installation. Keep the existing app and its data; use a matching newer build or another test device. `-unsigned.apk` is the original package for maintainers. It needs signing before installation. See [signing and device checks](RELEASE.md).

### Verify a download

Download `SHA256SUMS.txt` from the **same tag** as the APK. Use separate directories for the two versions. On Linux, run from the directory containing the APK and manifest:

```sh
sha256sum --check --ignore-missing SHA256SUMS.txt
```

Look for the **APK filename** followed by `OK`. With Android SDK build tools installed you can also run `apksigner verify --print-certs cinistream-v55-preview.apk`. Both distributed Previews use the same signing certificate.

| What to compare | SHA-256 |
| --- | --- |
| 1.55 Preview APK | `d9ce26dc6acdcb1cee2f40931c0bef225dbd72d453047f2c25521ca0ffa5d3c9` |
| 1.54 Preview APK | `e52921d5a810f02d447d33bc224a36a2f15cdee3d30d7a5578eec1240333ccca` |
| Preview signing certificate | `72326ee147b78526d169c8ee9c28b48d30bf69d1ca913f8982096ac9b0bdc6d6` |

## Mix two editions in 1.55

1. Play the first movie (**A**). Tap the audio and quality indicator, for example **EN · 1080p**. On TV, focus it and press **OK**.
2. Choose **Mix editions**. Open a second copy (**B**) using **Open file**, a direct video URL followed by **Combine**, or a movie in your playlists. TV focus starts on **Open file**; move up for the URL or down for the catalog.
3. Pick **A · 1080p** for the picture and **B · Tamil** for sound. The indicator reads audio first: **B:TA · A:1080p**. Try **B · 2160p** with **A · English** if available. Each **Auto** selection adapts within its own edition.
4. Use **Sync** for constant audio delay. **Remove B** restores A's previous tracks at the current position. A controls captions and history. **Resume** keeps the mix in the current session. A fresh start opens A alone.

Use the same cut of a seekable on-demand movie. Each copy must have one period and a known duration. The allowed difference is 1% of A's runtime, bounded to 0.5–2 seconds. Live streams, YouTube embeds, missing scenes and mismatched playback speeds are unsuitable. If B fails or preparation exceeds 25 seconds, playback returns to A.

**Try the supplied test movies:** extract `QA-v55.zip` and copy `movies/A.mp4` and `movies/B.mp4` to the device. Lower the volume first. A has a blue label and 440 Hz English audio. B has an orange label, 660 Hz Tamil, 880 Hz English and 1100 Hz Hindi. Switch sound without changing the picture, switch the picture without changing the sound, rewind, then remove B. The archive's `README.md` explains the picture, audio and synchronization checks.

## Source, builds and tests

The [1.54 app tag](https://github.com/ajithvnr2001/cinistream/tree/v1.54) and [1.55 app tag](https://github.com/ajithvnr2001/cinistream/tree/v1.55) identify the tested Android source. The corresponding `release/v1.54` and `release/v1.55` branches carry subsequent CI, documentation and publisher updates. The **Complete source and docs** link on each release uses the exact branch commit verified for that publication. GitHub's automatic **Source code** links refer to the original tag. The old root APKs and lab captures are excluded from the updated source archives.

Use a clean workspace, JDK 21, Android platform 36.1, build tools 36.0.0, Android platform tools and Python 3.11+. Set `ANDROID_HOME` to your SDK. Open the extracted project in Android Studio or use the included Gradle wrapper. For a Git checkout:

```sh
git clone --branch release/v1.55 https://github.com/ajithvnr2001/cinistream.git
cd cinistream
./gradlew --no-configuration-cache --max-workers=2 \
  :app:testDebugUnitTest :app:lintDebug :app:assemblePreview :app:lintPreview \
  :app:assembleSideload :app:lintSideload
python3 scripts/release_report.py
python3 -B -m unittest discover -s scripts -p 'test_publish_cinistream.py' -bv
```

Use `release/v1.54` in the clone command for 1.54. A ZIP user should start in the extracted project directory at `./gradlew`. If an extractor drops executable permissions, use `bash gradlew` instead. Local Preview builds use the build machine's debug key. They can differ from the distributed APK in signature and version-control metadata.

| Area | Where to look |
| --- | --- |
| Android package, versions, signing and dependencies | `app/build.gradle.kts`, `gradle/libs.versions.toml` |
| Playback, transport, recovery and sync | `app/src/main/java/com/example/player/`, [playback engine](DECODER_AND_PLAYBACK_ENGINE.md) |
| Edition timing, track selection and controls (1.55) | `EditionMediaSource.kt`, `EditionTrackSelector.kt`, `CinePlayerManager.kt`, `ui/player/EditionPicker.kt`, `ui/player/AudioQualitySheet.kt` |
| State, history and inputs | [Architecture](ARCHITECTURE.md), [playlists and media sources](PLAYLIST_AND_CDN_GUIDE.md) |
| Regression suites and device troubleshooting | `app/src/test/java/com/example/`, [test playbook](TESTING_AND_TROUBLESHOOTING.md) |
| Build report, CI and publishing | `scripts/release_report.py`, `.github/workflows/android.yml`, `scripts/publish-cinistream.py` |

The distributed builds passed 265 tests in 1.54 and 279 in 1.55. Each skipped two optional service integrations (S3/Tigris and YouTube). Lint reported zero errors. The evidence covers x86_64 phone and Android TV emulators. Physical ARM, low-memory TV, physical 4K displays, HDR and Dolby Vision require hardware checks. See the version notes for the limits of each test.

## Publish both releases

The publisher is for these two reviewed builds of `ajithvnr2001/cinistream`. It uses Git for the exact branch and annotated tag objects and the GitHub API via `gh` for the checks and releases. It requires Git, Python 3.11+, GitHub CLI and the **release kit**. A source ZIP alone has no `.git` history or signed binaries.

```text
publish-cinistream.py
cinistream-github.bundle
cinistream-v54/  (7 files)
cinistream-v55/  (7 files)
```

Each version folder contains its signed Preview APK, unsigned original-package APK, QA ZIP, release report, original source bundle, cumulative patch and `SHA256SUMS.txt`. Keep these files intact. The two original per-version bundles and patches reconstruct the tested app changes on top of 1.53. For publication use the **top-level** bundle, which includes the reviewed delivery commits and both original annotated tags.

### Prepared server

From a private terminal on the machine containing `/mnt/data` and `/root/cinistream`, run:

```sh
python3 /mnt/data/publish-cinistream.py --prompt
```

At the hidden prompt enter a **fresh fine-grained GitHub token** for only `ajithvnr2001/cinistream`: **Contents: read/write**, **Workflows: write**, **Actions: read**. Use a short expiration. Revoke any previously exposed token. The prompt does not echo input or store it in the script, Git URL or shell history. A configured `gh` account or securely injected `GH_TOKEN` also works when you omit `--prompt`.

### Another machine

Extract the release kit and open a terminal in that folder. Start with a fresh, non-shallow clone and import only the four reviewed refs. The base is the 1.53 commit `b96453bae38beb9ce23f688570a8f2e7797752f4`.

```sh
git clone --no-tags --single-branch --branch main https://github.com/ajithvnr2001/cinistream.git checkout
git -C checkout bundle verify ../cinistream-github.bundle
git -C checkout fetch --atomic ../cinistream-github.bundle \
  refs/heads/release/v1.54:refs/heads/release/v1.54 refs/tags/v1.54:refs/tags/v1.54 \
  refs/heads/release/v1.55:refs/heads/release/v1.55 refs/tags/v1.55:refs/tags/v1.55
python3 publish-cinistream.py --repo checkout --check
python3 publish-cinistream.py --repo checkout --prompt
```

If using the script inside a checkout, supply `--repo . --assets /path/to/extracted-kit` from the repository root. The script and kit must match.

### What success looks like

1. `--check` validates the release refs, allowed follow-up changes and all 14 original files without contacting GitHub. Publication runs this automatically.
2. The publisher pushes just the two branches and two annotated tags atomically, then checks GitHub's returned refs. `main` is a separate review decision.
3. Both **Android verification** push runs must pass for their exact branch commits. Keep the terminal open. The publisher prints a link to each run.
4. It stages the two prereleases, uploads missing files and checks names, byte counts and SHA-256 digests. Each release has a direct link to its own signed APK and a link to the other version. Existing matching releases retain their editorial notes and matching assets.
5. Look for two **Verified public APK** lines. This last step reads public GitHub metadata, validates both checksum manifests, checks all 14 reported digests and downloads the actual two signed APKs anonymously into memory. To repeat the public check without a token, release kit or Git checkout, run `python3 publish-cinistream.py --verify`.

### If a step fails

| Message or symptom | Next step |
| --- | --- |
| Wrong checkout, unexpected refs or files | Use a clean clone and the matching top-level bundle and folders. Resolve divergence by review; avoid force-pushing or moving the tags. |
| HTTP 403 or workflow write rejected | Check the selected repository and permissions. Enter the new authorization only in the terminal prompt. |
| Android verification failed | Open the printed run link. Review the first failing step. For a transient runner failure, rerun that check on GitHub, then repeat the publisher. A source change needs a new reviewed build. |
| Interrupted upload | Rerun the same publisher. It reuses matching uploads and stops on unexpected or mismatched assets. Inspect a failed draft before replacing files. |
| Public link returns 404, rate limit or interrupted download | Check the release is public, then retry `--verify` after GitHub updates. An APK checksum mismatch requires investigation before installation. |
