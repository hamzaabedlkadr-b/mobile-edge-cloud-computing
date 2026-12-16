# Road Mapper on a physical Android phone

Use Android 8.0 or newer, a USB data cable and a test image with no personal details. Keep the device stationary during camera tests. The USB fixture uses a fixed detector and simulated position. It needs no account. For trained inference, follow the [model and cloud setup](../README.md#trained-phone-model-and-deployed-cloud).

## Prepare the connection

1. Start the local service on the Mac as described in the [README](../README.md#local-edge-demonstration). Keep it bound to 127.0.0.1. Use a fresh data directory.
2. On the test phone, enable USB debugging in Developer options and connect it. Accept the debugging prompt only for the trusted Mac. Leave a normal network connected initially. The app uses WorkManager's connected-network constraint even with a USB tunnel.
3. With the Android SDK platform tools on PATH, run the commands below from the repository root. Set ANDROID_SERIAL to the test phone listed by adb. Use an existing debug APK or build it with the Gradle wrapper.

```sh
adb devices -l
export ANDROID_SERIAL="replace-with-phone-serial"
adb reverse tcp:8080 tcp:8080
adb install -r app/mobile/build/outputs/apk/debug/mobile-debug.apk
```

The phone should show 127.0.0.1:8080 after approving a test photo. The emulator uses 10.0.2.2:8080. Reconnect the tunnel after unplugging USB.

## Record the results

| Check | Expected observation |
|---|---|
| Motion → Live sensor | Decline precise location to test motion alone. Then grant it and enable Android Location. Outdoors, wait for GPS ready before moving the phone. Check the source, age and accuracy. Verify Last bump shows a position, or record the reason it was rejected. Motion does not submit location. |
| Motion → Replay bump | One simulated candidate with coordinates after four seconds. |
| Camera → Capture photo | Check orientation, blur on printed test text, tap an extra mask, then approve. |
| Send photo for test inference | The local stub returns pothole with 90% confidence. Record inference and total time separately. |
| Offline save | Run a new replay. Disable Wi-Fi and mobile data on the test device. Capture and approve another test image, then queue it without requesting inference first. Expect one queued report. |
| Restart | Close the app and reopen it while still offline. Camera should still show the queued count. Do not clear storage or uninstall. |
| Reconnect | Restore the previous connection and keep USB attached. Allow time for scheduling. Expect one more sent report and no waiting copies of that event. Tap Check nearby hazards. A merged hazard can include multiple reports. |

## Phone and cloud comparison

1. Use airplane mode, review a non-sensitive test image and run **Run on phone**. Record any boxes, confidence, inference time and total time. Try a blank scene too.
2. Restore connectivity. Under **Account**, check the cloud connection and sign in with a project account. Approve a test image, run it locally and use **Send to cloud for inference** on that same JPEG. Record both results and any fallback.
3. Open **Map → Cloud**. Confirm that the signed-in query succeeds even when the Rome area is empty. Do not send test reports to the deployed database.

## Offloading and CSV check

1. Configure the trusted HTTPS edge and verify both health checks. Use a project test account. Leave the USB test fixture separate.
2. Approve a non-sensitive labelled image. Choose its ground truth before inference. Keep one deadline and use the phone, project edge and cloud controls on the same photo. Repeat in a different order. Check actual node and forwarding.
3. Try Auto with a short deadline and again in airplane mode. Record the chosen tier, fallback and time. Restore connectivity. A remote attempt can still finish on the phone.
4. Save the CSV under Offloading. Check image IDs, repeat numbers and outcomes, then run the comparison in the README. Keep failed attempts for the reliability discussion.

## Nearby search on a signed-in device

1. Open Map, choose Cloud or the project edge, tap **Near me** and cancel. Check that the Rome viewpoint stays visible.
2. Outdoors, confirm **Search once** if you agree to send the test position. Check for the location snapshot and accuracy, even if the area has no reports.
3. Where an existing hazard is available, compare its bearing and distance on the map and AR. Switch to **Use Rome** to clear the snapshot. Keep the online street layer off unless you want to share the viewed area.

## Map and AR check

1. After sync, open **Map**, press **Refresh** and select the reported pothole. With a fresh test database it should appear roughly 40 m north of the simulated observer.
2. Select **Samples** and check both amber and red markers. Pinch to zoom, drag and recenter. Toggle the online street layer only if network access is available.
3. While stationary, choose the sample pothole and open **AR view**. Allow the camera. Hold the phone upright, face north and tilt slightly down. Turn away and check that the marker leaves the frame. In **Manual**, use 0° to bring it back. Record any alignment error and whether the sensor was available. The location is simulated.

Record phone model, Android version, network, GPS accuracy, timing and any permission or camera errors. Keep simulated results separate from real recognition measurements. After testing, remove the tunnel with `adb reverse --remove tcp:8080`, stop the test service, and restore the phone's previous debugging setting.


## Nearby alert test

1. Open Alerts and choose Test notification. Allow notifications and check that tapping the alert opens Map.
2. On a device with Google Play services and the configured build, choose Use Rome replay area. Wait for the nine-cell subscription to finish. The USB stub alone cannot send cloud pushes.
3. Coordinate a test in the configured Firebase project. Have two distinct signed-in test users report the same hazard within 15 m near the Rome replay coordinates. Check that the first report stays pending and the second confirms it.
4. Record the time from confirmation to notification. Repeat with a new hazard while the app is backgrounded. Check that duplicate data messages for the same ID do not produce another alert. Turn off alerts and wait for unsubscription after testing.
