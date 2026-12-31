<p align="center">
  <img src="assets/bacam.svg" width="88" height="88" alt="">
</p>

<h1 align="center">BACAM</h1>

<p align="center">
  An offline teleprompter for Android.<br>
  Read your script over the camera preview. The text stays out of your video.
</p>

<p align="center">
  <strong><a href="https://github.com/Synjoestar/BACAM/releases/download/v1.0.0/BACAM-1.0.0-Stable.apk">Download BACAM v1.0.0 for Android</a></strong><br>
  Signed APK · 21.8 MB · Android 10 or later · Indonesian interface
</p>

<p align="center">
  <a href="https://github.com/Synjoestar/BACAM/releases/tag/v1.0.0">Release notes</a> ·
  <a href="#record-your-first-video">Quick start</a> ·
  <a href="https://github.com/Synjoestar/BACAM/issues">Report an issue</a>
</p>

## Install or update

1. [Download the signed APK](https://github.com/Synjoestar/BACAM/releases/download/v1.0.0/BACAM-1.0.0-Stable.apk) on your phone.
2. Open the file. If Android asks for permission to install apps from this source, allow it for the browser or file manager you used. You can turn that permission off afterward.
3. Tap **Install** or **Update**.

> **If Android refuses an update, keep your current installation.** Back up your scripts and check for recordings that haven’t reached your gallery before uninstalling. Android requires the same signing key for an in-place update.

<details>
<summary>Verify the v1.0.0 download</summary>

| APK details | Value |
| --- | --- |
| Package name | `id.surya.bacam` |
| Version code | `38` |
| File size | 21,832,281 bytes |

SHA-256 checksum

```text
194630b5068c235ad700c69506e77aa133b02efd1248695e5f57ae00caeb41ac
```

</details>

## Record your first video

1. **Choose a script.** Tap the document icon to write a script or import a TXT, DOCX or PDF file.
2. **Set up the text.** Tap the gear icon to adjust the font size, line spacing, alignment, colors and background transparency.
3. **Rehearse.** Tap play or press the space bar. Move the speed slider until the text matches your speaking pace.
4. **Record.** Choose the front or rear camera. Tap the red button to start recording and tap it again to stop.

Find your video in the **BACAM** album in your gallery or in `Movies/BACAM`.

### If a recording is missing

Open the menu in the top left and select the recording recovery option. BACAM checks both video and audio before offering to save the file. Dismissing the reminder leaves the original in the app’s private storage.

## Privacy

BACAM runs without internet permission. You can rehearse without microphone access. The camera provides the preview, and the microphone captures sound during recording.

Your gallery app may back up saved videos according to your phone’s settings. The GitHub link opens in an external browser.

## Build from source

BACAM uses Kotlin, Android Views, CameraX, Room and DataStore. The app bundles [Inter 4.1](THIRD_PARTY_NOTICES.md) for offline use.

Install JDK 17, Android SDK Platform 37 and Build Tools 36.0.0. Set `ANDROID_HOME` or specify `sdk.dir` in `local.properties`. The wrapper uses Gradle 9.4.1.

Keep both Gradle flags in the commands below. Without them, the project builds a separate development app.

```sh
./gradlew -PaudioExperiment=live -PbacamPackage :app:assembleDebug
./gradlew -PaudioExperiment=live -PbacamPackage :app:assembleRelease
```

On Windows use `gradlew.bat`. The first build needs access to the Gradle distribution and dependencies. Add `--offline` once they are cached.

| Variant | Output |
| --- | --- |
| Debug | `build/bacam/outputs/apk/debug/app-debug.apk` |
| Unsigned release | `build/bacam/outputs/apk/release/app-release-unsigned.apk` |

Use the debug APK for a separate development install. An in-place update requires the same signing identity and a compatible version code. This repository contains no release key.

## Run the tests

```sh
./gradlew -PaudioExperiment=live -PbacamPackage :app:testDebugUnitTest :app:lintDebug :app:lintRelease
python -m unittest discover -s tools
```

The host checks use Python 3.11 or later. Audio timing analysis uses NumPy and PyAV.

## Project structure

- `app/src/main` contains the recording engine, validation and publication logic.
- `experiment/library` contains the studio, editor, script library and UI resources.
- `experiment/tempo` provides the BACAM manifest. The development speech experiments are separate from the personal Tempo build.
- `app/schemas` contains the exported Room schemas.
