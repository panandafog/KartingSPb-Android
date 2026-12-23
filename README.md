# Karting SPb for Android

Local Android prototype for Drive (Kart Chrono) and the Premium, Narvskaya, Pulkovo and Revo public timing archives. Select a club from the title above the races. The selection persists across launches. Kotlin handles HTTPS, navigation and Material 3 screens. KartingCore handles authentication requests, account and license decoding, public archives, Activity Box history and protocols, pilot matching, live snapshots, incremental timing updates and lap calculations. Kotlin owns the network connections and closes each native stream when collection stops. JNI passes UTF-8 bytes between the two runtimes.

The Live tab uses the Activity Box feed where available, with public timing as a fallback. Drive uses public timing. The feed can include finished races. Rankings show the best laps for drivers or karts over 1, 7 or 14 days. Activity Box profiles include My races, race results and lap times when published.

## Build on this Mac

Open this directory in Android Studio or run

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :app:assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`. Requires Android 9+ on arm64-v8a. Compile and target SDK 37.

Clone [KartingCore](https://github.com/panandafog/KartingCore) next to this checkout before building. Run the following in the Android project directory if the package is missing.

```sh
git clone --branch 0.1.0 --depth 1 https://github.com/panandafog/KartingCore.git ../KartingCore
```

Keep the shared Swift package at `../KartingCore`. Android builds independently of the iOS checkout. `core/Sources/KartingAndroid` exports the shared models to Kotlin through the C bridge in `core/Sources/Bridge`. Change parsing and calculations in the shared package and run `swift test --package-path ../KartingCore`.

The Android build uses the local Swift.org 6.4.4 macOS toolchain, matching Swift Android SDK and NDK r30 in `.tools`. See `scripts/env.sh` for paths. Gradle invokes swiftc directly for ARM64. The host unit and smoke tests use SwiftPM and a full JDK with JNI headers (override with `JNI_JDK`). The local toolchains and SDK path are ignored. They need separate setup on another machine.

## Smoke checks

```sh
./gradlew :app:lintDebug :app:testDebugUnitTest
./gradlew :app:testDebugUnitTest -PliveSmoke
```

The opt-in test fetches public races from all five clubs through Kotlin and calls the macOS build of the Swift parser through JNI. It does not execute Android binaries or test Compose. Without the flag, local fixtures still exercise the JNI bridge and the network tests are skipped.

For an offline check with saved HTML, run `scripts/smoke.sh history.html results.html RUN_ID` for a race with timed laps.

## Activity Box

Choose an Activity Box club in the race list, use the profile icon and scan your own race license from another phone. The license must match the selected club. If the license tag differs from the sign-in code, open the sign-in QR on the source phone. The QR contains a reusable credential. Keep it private.

The app can reopen existing Android sessions. A failed authenticated read with HTTP 401 triggers one renewal attempt if the session has a sign-in code. Network errors and HTTP 403 do not trigger sign-in.

The app reads the club configuration from `../KartingCore/Resources`. With Remember sign-in enabled, Android encrypts each club session using Android Keystore and stores it in the app's no-backup directory. Sign out to remove it. With the switch off, the session stays in memory. The optional live smoke checks also open guest sessions for all four Activity Box clubs without submitting a login code and check public rankings and timing feeds.
