# Road Mapper

Android client and edge service for investigating road hazards. The first client milestone is an offline experiment. The motion experiment requires no account or backend.

## Run the Android client

Open **app/** in Android Studio or use JDK 17 with Android SDK Platform 35 and Build Tools 34.0.0. Set ANDROID_HOME to the SDK path or provide an untracked app/local.properties with sdk.dir.

```sh
cd app
./gradlew :core:test :mobile:assembleDebug
# With a connected Android 8.0+ device or emulator
./gradlew :mobile:installDebug
```

The APK is at `app/mobile/build/outputs/apk/debug/mobile-debug.apk` relative to the repository root.

## Location and motion

Select **Replay bump** to see a synthetic impact at 41.89020, 12.49220 after 1.8 seconds. Replay does not request GPS. **Live sensor** requests foreground location on demand. Declining precise access leaves motion detection available without coordinates. The display retains only the latest candidate and count for the session. No reports are persisted or sent.

A candidate gets a UUID and a Unix timestamp in milliseconds. Sensor and GPS timestamps use the same elapsed clock. A fix must precede or coincide with detection, be at most three seconds old and have reported accuracy within 15 m. These are provisional filters. A late fix never changes an earlier candidate. The acceleration is the trigger magnitude, not a measured peak over the full event.

For the UI tests use an Android 15 emulator with a linear acceleration sensor. Run `./gradlew :mobile:connectedDebugAndroidTest` on a dedicated test device. The live test grants foreground location to the test app.

## Photo privacy

Use **Camera → Capture photo** with the device stationary. CameraX keeps the photo in memory. The app corrects rotation, then runs the bundled ML Kit face and Latin text detectors. OpenCV reduces each padded region to a 3 × 3 grid, applies Gaussian blur and expands it again. The text detector covers all recognized blocks. It can miss small, angled or unreadable plates and the face detector can miss faces.

Inspect the processed image even when zero regions are found. Tap any missed detail to blur an extra area. Retake if unsure. A processing failure blocks approval. Only **Approve photo** creates the reviewed JPEG for future report integration. This build does not attach it to a bump, save it to disk or upload it. Leaving Camera discards it.

Camera instrumentation tests need an emulated rear camera and grant camera permission on the test device. Tests cover synthetic capture, OCR, masking, failure handling and JPEG output. Real-world detector accuracy still requires field testing.

## Design and limitations

The Compose UI observes ViewModel state. A callbackFlow registers and releases the motion listener. The detector uses acceleration magnitude, a 6 m/s² trigger, a reset below 2 m/s² and a 1.5 s cooldown. These provisional thresholds need road data and field validation. A candidate is not a confirmed pothole.

Authentication, inference, persistent reports and service integration are still pending. See [the service guide](service/README.md) for backend setup and endpoints.
