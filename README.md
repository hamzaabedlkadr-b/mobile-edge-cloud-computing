# Road Mapper

Road Mapper is an Android client and edge service for investigating road hazards. This initial Android build opens a Compose title screen. The mobile UI and Kotlin core are separate Gradle modules.

## Run the Android client

Open **app/** in Android Studio or use JDK 17 with Android SDK Platform 35 and Build Tools 34.0.0. Set ANDROID_HOME to the SDK path or provide an untracked app/local.properties with sdk.dir.

```sh
cd app
./gradlew :mobile:assembleDebug
# With a connected Android 8.0+ device or emulator
./gradlew :mobile:installDebug
```

The APK is at `app/mobile/build/outputs/apk/debug/mobile-debug.apk` relative to the repository root.
