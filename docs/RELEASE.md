# Building and releasing CineStream

See [1.58 Preview](RELEASE-v1.58.md) for the current APK and results. Use [Preview downloads and publishing](PREVIEW_RELEASES.md) for the combined 1.54–1.58 kit and its single Python publisher.

Use JDK 21, the checked-in Gradle wrapper, Android SDK platform 36.1, build tools 36.0.0 and Python 3. Run from the project root. No account or service key is needed for the normal build. Use a clean workspace with the example defaults for redistributable builds.

Release notes: [1.58 — Playlist v5 and YouTube controls](RELEASE-v1.58.md) · [1.57 — Independent subtitles](RELEASE-v1.57.md) · [1.56 — Different running times](RELEASE-v1.56.md) · [1.55 — Mix editions](RELEASE-v1.55.md) · [1.54 — Playback and reliability](RELEASE-v1.54.md).

```sh
./gradlew --no-configuration-cache :app:testDebugUnitTest :app:lintDebug \
  :app:assemblePreview :app:lintPreview :app:assembleSideload :app:lintSideload
python3 scripts/release_report.py
python3 -B -m unittest discover -s scripts -p 'test_*.py' -b
```

The report reads APK metadata, checks for the offline demo and all three native ABIs, hashes the actual APKs and reads test and lint XML. Run the full suite first. Only the S3/Tigris and YouTube live integration tests may skip when the corresponding service is unconfigured. `.github/workflows/android.yml` runs these checks on PRs, release branches and main. Record the exact commit and attach the resulting summary and SHA-256 manifest to each release. Recompute hashes after signing.

## Which APK should I use?

* **Preview**, `app/build/outputs/apk/preview/app-preview.apk`: R8-optimized, signed with the build machine's Android debug key. `adb install -r app/build/outputs/apk/preview/app-preview.apk` installs `com.aistudio.cinestream.vqxkpm.preview` alongside the original. It has separate history and settings. Only a Preview signed by the same key can update another Preview in place.
* **Sideload**, `app/build/outputs/apk/sideload/`: original package `com.aistudio.cinestream.vqxkpm`. Builds unsigned when the project's original `debug.keystore` is absent. An unsigned APK is an input for the maintainer, not an installable update. If the project signing file is present, verify the certificate before distributing it.
* **Release**, `:app:assembleRelease`: uses the existing `upload` signing configuration. Supply `KEYSTORE_PATH`, `STORE_PASSWORD` and `KEY_PASSWORD` through protected build settings. Only a matching signing identity can update existing sideloads. Keep signing files, `.env`, credentials and sensitive media outside version control and release assets.

Verify the final APK with Android SDK build tools:

```sh
tools="$ANDROID_HOME/build-tools/36.0.0"
"$tools/aapt" dump badging "$apk" | grep -E '^(package:|native-code:)'
"$tools/zipalign" -c -P 16 4 "$apk"
"$tools/apksigner" verify --verbose --print-certs "$apk"
sha256sum "$apk"
```

The v1.53 sideload signer SHA-256 is `54546bcdf93919e023294e070fa6410f5ddedf6e698fb32060db9a32558e25c8`. Compare the original package, increasing version code and matching certificate, then test `adb install -r` over v1.53 with populated history. Never uninstall the original app to resolve a signature mismatch during an upgrade test.

## Device checks

Use a minified build on a phone and Android TV. Record the device, Android version, ABI, build hash and any hardware still to be checked. Include physical ARM and low-memory TV checks before claiming hardware coverage. Prefer generated media with visible frame numbers and known audio tones. Exclude private URLs and their logs, captures and playlists from reports.

1. Reject a bad address, clear it, replace it and play. Repeat with a keyboard and remote. Check all sample cards, including the offline fallback with networking disabled. Open an HLS `VIEW` intent and a granted local `content://` video.
2. Compare moving pictures over at least 60 seconds of VOD and live HLS, MPEG-TS with and without AVC access unit delimiters, non-IDR entry points, standalone TS and CMAF. Pause, rewind, resume, exit and reopen. Verify audio using recorded output. Test HEVC → AVC/VP9 teardown, foreground return, repeated cold starts of FLV/VP9/AV1/CMAF and picture-in-picture on a phone.
3. Compare the displayed picture with Stats → rendered buffers. Preview builds also report `CineFrames` in logcat. Playback position, callbacks and black screenshots alone cannot establish what reached the display.
4. Test provider rejection and handoff, playlist import, asynchronous EPG updates and programme counts, ambiguous and explicit metadata, singular search results, transport labels against known servers and a failing primary with a healthy mirror.
5. Verify remote focus, audio/subtitle selection, delays, quality selection, recovery, pause and resume, including HDR/Dolby Vision on capable hardware.
6. Follow the [two-edition checks](TESTING_AND_TROUBLESHOOTING.md#15-mixing-two-movie-editions). Cover MP4, MKV, adaptive HLS, both length orders, crossing the shorter source's end by playback and by seek, file picker cancellation, independent playlist headers and recovery from unavailable B. Verify A/B/Off captions on the actual display with each picture and soundtrack. Check that A's selections survive attachment and removal, and a clipped cue clears when playback ends.
7. Seed **Continue Watching** in the previous Preview and update it with `adb install -r` using the same Preview signer. Resume the movie, mix in B, restart the process and check that only A is in history and the player starts with A alone.
8. Follow [Playlist v5](PLAYLIST-v5.md). Check combined filters, matched film and season, filtered Back, watch progress, search submission, no results, unavailable rows, Jump and the last row above the navigation bar. Compare `Ep 4` and `#692` on a large test queue. Check the order in both directions during playback.
9. Verify that only YouTube draws on the video. Check Quality guidance, native focus, Full screen, Back, error recovery and handoff. Record actual provider restrictions separately from synthetic quality events. Publish only the reviewed public example.

## Lint follow-up by component

Keep errors at zero in Debug, Preview and Sideload. Review warnings by ID in `app/build/reports/lint-results-*.xml`:

| Follow-up area | Warning IDs |
| --- | --- |
| Build and dependencies | `GradleDependency`, `NewerVersionAvailable`, `AndroidGradlePluginVersion` |
| Resources and design | `UnusedResources`, `IconLocation`, `IconMissingDensityFolder` |
| Kotlin and platform maintenance | `UseKtx`, `ObsoleteSdkInt` |
| Player surfaces and lifecycle | `InflateParams`, `PictureInPictureIssue` |
| Offline storage | `UsableSpace` |
