# Road Mapper

Android client and edge service for investigating road hazards. The motion and offloading experiments require no account or backend.

## Run the Android client

Open **app/** in Android Studio or use JDK 17 with Android SDK Platform 35 and Build Tools 34.0.0. Set ANDROID_HOME to the SDK path or provide an untracked app/local.properties with sdk.dir.

```sh
cd app
./gradlew :core:test :mobile:assembleDebug
# With a connected Android 8.0+ device or emulator
./gradlew :mobile:installDebug
```

The APK is at `app/mobile/build/outputs/apk/debug/mobile-debug.apk` relative to the repository root.

## Try the screens

1. **Offloading** starts with a 100 kB image and a 150 ms deadline. Expect 200 ms on the phone, 110 ms on the edge and 115 ms in the cloud. Increase the deadline to 200 ms to keep processing local. At a 150 ms deadline, increase the size to 150 kB to favor cloud. Select a tier manually to compare, or simulate a network failure.
2. **Motion** → **Replay bump** produces a four-second synthetic signal. The rebound should leave the count at one. **Live sensor** starts a fresh session using Android linear acceleration where available. Switching screens or leaving the app stops collection.

3. **Camera** captures and reviews a photo locally.
4. **Map** shows cloud hazards, debug edge results or labelled samples. Tap a marker, select a row or switch to AR.
5. **Alerts** tests notifications and manages a nearby area subscription.
6. **Account** supports Firebase email/password sign-in and sign-out. For a connected build, register the Android app as `it.roadmapper`, enable Email/Password, provision a test user and put the matching private configuration at `app/mobile/google-services.json`. Rebuild after adding or removing it. Missing configuration leaves sign-in disabled. Never commit credentials.

## Location and motion

Select **Replay bump** to see a synthetic impact at 41.89020, 12.49220 after 1.8 seconds. Replay does not request GPS. **Live sensor** requests foreground location on demand. Declining precise access leaves motion detection available without coordinates. The display retains only the latest candidate and count for the session. Motion alone never sends reports.

Live location uses Android GPS, the network provider and the platform fused provider where available (Android 12+). The phone holds up to 16 readings in session memory to handle callbacks arriving out of order. For each bump it picks the newest eligible reading at the sensor timestamp, breaking ties by accuracy. Motion shows the source, age and accuracy while running, and retains the reason the last bump lacked a position. Stop the session or leave Motion to release listeners. Nearby alerts use the same quality checks.

A candidate gets a UUID and a Unix timestamp in milliseconds. Sensor and GPS timestamps use the same elapsed clock. A fix must precede or coincide with detection, be at most three seconds old and have reported accuracy within 15 m. These are provisional filters. A late fix never changes an earlier candidate. The acceleration is the trigger magnitude, not a measured peak over the full event.

For the UI tests use an Android 15 emulator with a linear acceleration sensor. Run `./gradlew :mobile:connectedDebugAndroidTest` on a dedicated test device. The live test grants foreground location to the test app.

## Photo privacy

Use **Camera → Capture photo** with the device stationary. CameraX keeps the photo in memory. The app corrects rotation, then runs the bundled ML Kit face and Latin text detectors. OpenCV reduces each padded region to a 3 × 3 grid, applies Gaussian blur and expands it again. The text detector covers all recognized blocks. It can miss small, angled or unreadable plates and the face detector can miss faces.

Inspect the processed image even when zero regions are found. Tap any missed detail to blur an extra area. Retake if unsure. A processing failure blocks approval. Only **Approve photo** creates the reviewed JPEG. Sending it requires a separate action. Leaving Camera discards the preview. It does not cancel a queued report.

Camera instrumentation tests need an emulated rear camera and grant camera permission on the test device. Tests cover synthetic capture, OCR, masking, failure handling and JPEG output. Real-world detector accuracy still requires field testing.

## Trained phone model and deployed cloud

1. Place the team’s private `phone_int8.tflite` in `app/mobile/src/main/assets/` and rebuild. The model and `google-services.json` are ignored by Git. Without the model the app still builds and reports the missing asset when requested. Keep configured APKs private.
2. After photo approval, tap **Run on phone**. LiteRT runs offline. Yellow marks the highest-scoring box and cyan marks additional detections. Inference time measures the interpreter call. Total time also includes loading, preprocessing and decoding.
3. **Account → Check cloud connection** checks the deployed HTTPS endpoint and detector without signing in. For protected requests use a provisioned Firebase account. The client obtains a Firebase ID token for each request and refuses redirects.
4. **Send to cloud for inference** uploads the approved JPEG to `/v1/infer` without position data. HTTP 503 triggers phone inference. **Map → Cloud** reads `/v1/hazards` within 1 km of the simulated Rome area by default. Empty results are valid.
5. A live GPS-tagged bump and a positive phone, edge or cloud prediction enable **Submit report to cloud**. Verify that the displayed coordinates match the photo. This separately uploads the photo, location, time, acceleration, label and confidence to `/v1/reports`. Retries reuse the event UUID. Cloud submissions are manual and do not enter the debug queue. Never submit synthetic data to the deployed service.

The phone export takes float32 RGB planes scaled to 0–1 with shape `[1,3,640,640]`. Resize proportionally and center on grey 114. Output `[1,8,8400]` contains normalized center coordinates and dimensions followed by longitudinal, transverse, alligator crack and pothole scores. Remove padding, clip to the image, keep scores ≥ 0.35 and apply per-class non-maximum suppression at IoU 0.5. Empty detections cannot create reports. The local edge accepts both `stub` and `detector`. A queued image without a detection stops with a visible failure and can be deleted.

To exercise optional checks on a signed-out, configured emulator, install the debug and test APKs and run:

```sh
adb shell am instrument -w -e phoneModel true -e signedOut true -e cloudHealth true -e class it.roadmapper.DetectorTest,it.roadmapper.CameraTest it.roadmapper.test/androidx.test.runner.AndroidJUnitRunner
```

## Authenticated project edge

Set `roadEdgeUrl=https://edge.example.org` in the ignored `app/local.properties`, replacing the example with the team's trusted HTTPS origin. A port is optional. Omit the trailing slash. Use a valid TLS certificate, the real detector and Firebase authentication on the edge. Rebuild and verify **Account → Check edge connection**. This health check shows queue occupancy. It does not validate login.

The app obtains a Firebase ID token for inference, reports and hazard reads. **Camera → Send to edge for inference** sends the approved JPEG. **Submit report to edge** separately sends a live GPS-tagged event and photo. The service can forward inference and synchronize reports to the cloud. **Map → Edge** uses the same area controls as Cloud. Without a configured origin the app omits these controls. The debug HTTP fixture remains isolated from Auto, real GPS and Firebase credentials.

## Camera routing and measurements

The sliders at the top of **Offloading** are a teaching simulation. To run actual inference, capture and approve an image under **Camera**. Choose its ground truth before the first run, leave unknown images unlabelled, and set a camera deadline.

- **Run on phone** never sends the image. **Auto · allow remote inference** authorizes remote processing for this run only. It stays local when signed out, disconnected or within the estimated phone budget. Otherwise it checks the configured edge and cloud concurrently, skips unavailable or full queues and compares phone time with upload, health round trip and queue-adjusted compute estimates. Auto falls back locally on network errors or HTTP 503. Authentication failures stay visible. A service may forward an edge request to the cloud.
- Timing starts before route selection. Total time includes probes, authentication, preprocessing, model loading, retries or fallback and decoding when applicable. It excludes CSV writes. The deadline is a performance target. Requests can finish after it. Predictions use the actual JPEG size and Android's estimated uplink capacity (10 Mbps if unspecified). Health timing includes HTTP and TLS overhead. Initial phone, edge and cloud estimates are 200, 20 and 15 ms. Direct successes update the estimate for that image with equal weights for previous and measured time. Manual remote runs use the last probe or initial round trips of 10 ms for edge and 60 ms for cloud.
- **Offloading → Export measurements CSV** saves the private trial log through Android's file picker. Each approved image gets a random ID. Repeat numbers advance independently for each mode, including failures. `selected` is the route chosen, `tier` is the executor, and `forwarded_by` identifies forwarding. `bytes_sent` counts JPEG payload only, excluding headers, health and downstream traffic. Uncertain delivery is blank. `probe_ms` includes route preparation. No token, location or photo is logged. Local replay, the simulator and report submissions are excluded.
- To compare tiers, use the same labelled approved photo and deadline for each of the three manual buttons. Rotate order between repeats. Keep conditions and device consistent. Save separate exports for different sessions and use **Clear measurements** after exporting. Run `python3 eval/compare.py road-trials.csv > summary.csv` from the repository root. It reports median, nearest-rank p95, top-label accuracy, deadline misses, bytes and prediction error. It counts exclusions on stderr and rejects mixed emulator/device comparisons. Review Auto, failed, forwarded, unmatched and fallback rows separately. Use `python3 -B -m unittest discover -s eval` to test the analysis.

## Local edge demonstration

Use test images only. For a physical Android device see [the USB checklist](app/PHONE_TEST.md). Follow the [service setup](service/README.md) to create the Python environment. Run this from the repository root in one terminal.

```sh
cd service
DATA_DIR="$(mktemp -d)" AUTH_MODE=disabled DETECTOR=stub .venv/bin/gunicorn --workers 1 --threads 32 --bind 127.0.0.1:8080 "hazard_service:create_app()"
```

1. Install the debug app and run **Motion → Replay bump**. Wait for one simulated event.
2. Open **Camera**, capture a test image, check the masks and approve it.
3. Tap **Send photo for test inference**. The client checks GET /health for stub or detector and posts the reviewed JPEG to /v1/infer. The result shows the executing node, fixed label and measured timing. The stub always returns pothole with 90% confidence.
4. Tap **Queue replay for automatic sync**. Step 3 is optional. This works even if the device has no network connection. When connected, WorkManager checks the local service, runs inference and posts the approved photo and simulated event. After delivery, **Check nearby hazards** queries the service within 1 km. Replay again for a new report.

### Offline delivery

The debug client uses Room to save one event per UUID together with the reviewed JPEG in 256 KiB chunks in a single transaction. WorkManager receives only the ID. A launch check reschedules pending rows. An acknowledgement removes the local photo and retains a receipt. A retry uses the original UUID, so a lost acknowledgement cannot increment the server count twice. This provides one stored report per ID even if the network request repeats.

Connection failures, HTTP 408, 429 and server errors trigger retries with exponential backoff. Other errors leave a failed row and its photo available for deletion. A sent report can still have pending hazard status until a second user confirms it. See **Camera** for counts.

Only debug builds allow HTTP to the emulator host at 10.0.2.2 or loopback at 127.0.0.1 for USB testing. The local HTTP test client accepts only replay coordinates and never sends Firebase credentials or live locations. Release builds omit the queue and local service client. The service keeps submitted reports and photos in its own data directory. The offloading simulator is separate from this demonstration.

Run the opt-in Android integration test from **app/** with the service running.

```sh
./gradlew -Pandroid.testInstrumentationRunnerArguments.localEdge=true :mobile:connectedDebugAndroidTest
```

## Hazard map and AR

After a replay report reaches the edge, open **Map → Refresh**. The debug client requests hazards up to 1 km from the Rome replay coordinates. Pending reports use amber, confirmed hazards use red and the blue point marks the simulated observer. Pan, pinch or tap **Recenter**. Select a row to inspect the report count, confidence, distance and bearing. The grid works without street tiles. **Streets · online** requests map tiles for the viewed area from [OpenStreetMap contributors](https://www.openstreetmap.org/copyright) through osmdroid.

**Samples** shows three synthetic hazards independently of service results and works offline. **Use edge** switches back to the local service. A failed refresh keeps previous results labelled as stale. Release builds offer samples, the cloud and the configured project edge.

**Near me** appears on Cloud and the authenticated project edge. Sign in, select the source, then confirm **Search once** to share a fresh location with that service. The app waits up to 30 seconds for a position within 15 m, at most three seconds old. It requests hazards within 1 km and uses that snapshot for the blue marker, distances, directions and AR. It stops listening after the fix. Search again to update the position after moving. **Use Rome** or a source change clears the snapshot. The local HTTP fixture and samples use replay data only. Online street tiles start off for a new snapshot. Enabling them shares the viewed area with the tile provider.

**AR view** uses a CameraX preview and the Android rotation vector. The simulated observer is 40 m south of the replay event. A nearby search replaces that reference with the location snapshot. As in lecture 16, the app transforms the east/north/up displacement into device coordinates using the transpose of the rotation matrix, then performs perspective projection. Targets behind the camera or outside its field of view are hidden. The overlay assumes a level road, a 1.5 m camera height and a 65° horizontal field of view. Actual lens geometry, magnetic heading and terrain can shift the overlay. Use **Manual** to simulate heading with the slider. No photo is captured by this screen.

The lecture's Polaris example is covered by a regression test at pixel (540, 747). The emulator tests exercise sample selection, projection with a manual heading and the display of a saved replay report when the local integration test is enabled.

## Nearby notifications

**Alerts → Test notification** posts a device-only example. It does not subscribe the device. Allow notifications when prompted. On Android 8 and later the channel is called **Nearby road hazards**.

Firebase Messaging needs the private Android configuration described above and a device with Google Play services. Choose **Use Rome replay area** or **Use current GPS area** to subscribe. GPS selection uses a single fresh fix while the screen is active. The app supplies approximate area codes to Firebase. Selecting a new area replaces the previous selection. **Turn off alerts** schedules unsubscription. Network access is required to complete the change.

The topic format is `hazards_<geohash5>`. Rome uses `hazards_sr2yk` plus the eight neighboring cells. For application-side filtering in foreground and background, send a data-only message on the confirmed hazard's topic with string fields `hazard_id`, `label`, `status=confirmed`, `lat` and `lon`. The client remembers up to 200 IDs. Android may display background messages with a notification payload directly, bypassing the app's filters. Tapping the alert opens the existing map, which still uses the local edge or samples.

## Design and limitations

The Kotlin core estimates upload time in milliseconds as 8 × bytes / (1000 × Mbps), then adds RTT and compute time. Auto mode avoids uploading when the phone can meet the deadline. Otherwise it chooses the fastest estimate and flags missed deadlines. Offline and simulated 503 responses use the phone. These are illustrative estimates, not measured inference results.

The Compose UI observes ViewModel state. A callbackFlow registers and releases the motion listener. The detector uses acceleration magnitude, a 6 m/s² trigger, a reset below 2 m/s² and a 1.5 s cooldown. These provisional thresholds need road data and field validation. A candidate is not a confirmed pothole.

Verify authenticated inference and report delivery with a provisioned account before a live demo. See [the service guide](service/README.md) for backend setup and endpoints.
