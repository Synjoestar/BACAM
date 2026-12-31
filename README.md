# BACAM

BACAM is an offline teleprompter and video recorder for Android 10 and later. Read a script over the camera preview, adjust the scrolling speed, and record a clean video without the teleprompter overlay.

The interface is in Indonesian. Version 1.0.0 uses Android Views, Kotlin, CameraX and a bundled copy of Inter 4.1.

## Using BACAM

1. Open **Skrip** to write a script or import a TXT, DOCX or PDF file.
2. Select a script and open **Atur teks** to adjust text size, spacing, alignment and background transparency.
3. Press Play or the space bar to rehearse. Adjust the tempo while reading.
4. Tap the red shutter to record. BACAM checks the video and audio tracks before saving to **Movies/BACAM**.

If a take needs review, open **Menu → Pulihkan rekaman**. Turning off a reminder keeps the original in private app storage. Clearing app data or uninstalling can remove unsaved takes and scripts.

## Build version 1.0.0

Install JDK 17 and Android SDK Platform 37 with Build Tools 36.0.0. Set `ANDROID_HOME` or configure `sdk.dir` in a local `local.properties`. The Gradle wrapper uses Gradle 9.4.1. Use both project flags to select the BACAM application instead of the development control.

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

## Development

```sh
./gradlew -PaudioExperiment=live -PbacamPackage :app:testDebugUnitTest :app:lintDebug :app:lintRelease
python -m unittest discover -s tools
```

The host checks use Python 3.11 or later. Audio timing analysis uses NumPy and PyAV.

- `app/src/main` contains the recording engine, validation and publication logic.
- `experiment/library` contains the studio, editor, script library and UI resources.
- `experiment/tempo` provides the BACAM manifest. The development speech experiments are separate from the personal Tempo build.
- `app/schemas` contains the exported Room schemas.

## Privacy and credits

BACAM does not request the Android INTERNET permission. The camera and microphone are used for recording. The phone's gallery may sync exported videos according to its own settings. **Buka GitHub** opens an external browser.

See [third-party notices](THIRD_PARTY_NOTICES.md) for the bundled Inter fonts and their SIL Open Font License.
