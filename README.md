# Karting SPb for Android

Karting SPb is a native Android app for following kart races in Saint Petersburg, Russia. It uses Kotlin and Jetpack Compose for the interface and shares timing and account logic with the iOS app through Swift.

[iOS app](https://github.com/panandafog/KartingSPb) · [Shared Swift package](https://github.com/panandafog/KartingCore) · [Project issues](https://github.com/panandafog/KartingSPb/issues)

[Download the latest Android APK](https://github.com/panandafog/KartingSPb-Android/releases/latest) · Choose **Download Android APK** on the release page or the single APK under **Assets** for older releases.

Android 9 or later on ARM64. For iPhone, see [Karting SPb on the App Store](https://apps.apple.com/app/id6843827187) or [TestFlight](https://testflight.apple.com/join/Ynr6T8mq).

## Features

- Choose from eleven home screen widgets. Each can follow the last club selected in the app or stay pinned to a club. Tap the club name to edit the widget, choose a period, and set a light, dark or system theme.
- **My statistics** (compact or wide), **My pace** and **Driver overview** adapt to the available space. Charts show up to 4, 8, 12 or 16 recent results, with the fastest time at the top and the average marked by a dotted line. Charts need at least two results. Primo defaults to laps from the latest race. Selecting a time period shows race bests in the latest class instead.
- **Latest result**, **Consistency** and **Personal top 3** show the latest time, the spread or the fastest results. **Current form** compares the mean best laps of the last four races with the four before them. Tap a chart for progress, a result for the race, or the statistics for your profile.
- **My ranking** shows your verified place, movement since the last refresh and the gap to the leader when available. **Kart picks** uses driver-adjusted pace within one group, or average lap time at Primo. **Race shortcuts** opens Live, Driver Display or the race engineer for your own driver.
- Use the refresh arrow for an immediate update. A detected finish also triggers a refresh. Saved results remain available offline, marked as cached if the refresh fails. Signing out clears that club’s personal results.
- Use the bottom bar to switch between Club, Live, Rankings and Profile. Tap the club name to switch clubs, use the gear to open settings, or pull down to refresh. The selected club persists across launches.
- Open Club for the address, website, opening hours, My races and the five most recent races. All races opens the full archive. Choose Yandex Maps, 2GIS or Google Maps for directions.
- Profile shows your progress, statistics, My races and account controls. Use the driver directory to select your public profile at Drive or when signed out of Activity Box.
- Browse recent races, driver profiles, lap charts, and results. Drive uses Kart Chrono for race history. Premium, Narvskaya, Pulkovo, and Revo use the public timing archive.
- In the driver directory, enter an archive ID such as `#123` to open a profile. Drivers without an ID can still appear in the rankings. Choose a period in a profile to filter the chart, statistics and race list together. The same period applies to winners in **My races**.
- Open a personal race to see **My result**. When the protocol identifies your result unambiguously, the summary includes median lap time, the average of your three fastest laps and how many laps were within half a second of your best. Select a lap on a chart to compare drivers, positions and available sector times.
- At Primo Karting, browse Kart-Center results, replay laps and sectors, and compare the best or average of each kart’s best laps per race. The public leaderboards combine Apex Timing categories and Kart-Center records.
- When Primo omits driver names, results show kart numbers. Anonymous laps are grouped by kart within that race. Conflicting entries keep their published results without a replay or a profile link.
- Follow live timing through Activity Box where available, with public timing as a fallback. Drive uses public timing. Primo uses the Apex Timing socket with HTTP polling as a fallback. A board can still show a finished race.
- Live shows the race clock or remaining laps, track layout, ranking method and karts in the pits when the club publishes them. Scroll below the drivers to compare the latest timing event with the last update received by the phone. At Primo you can open the web timing board when the app has no standings.
- While the app is open, it checks live boards at clubs where you signed in or selected your profile. Tap the banner to switch to your race. If the feed provides enough evidence, Live offers a shortcut to your kart.
- At Activity Box clubs, **Club → Search race results** searches saved finishes and personal race rosters together. You can still search the saved finishes offline. The archive has no race count limit and grows with available device storage. The pilot index and kart analysis keep a recent working set of about 1.5 MiB of encoded results. Charts and median pace use only recorded laps. Gaps in coverage can make these summaries differ from the official results.
- Tap a driver on Live for detailed results. Long-press for Driver Display or favorites. If the driver has no confirmed profile, you can choose one from the directory at clubs that support favorites.
- Open Driver Display with the speedometer on Live. Choose a driver or enter a kart number before the race. The display waits for a single match on a fresh board and stays with that heat. You can switch drivers and choose from eight layouts right on the display. The app remembers your layout for the next race. Customize the metrics and finish screen in Settings. Landscape is on by default.
- In Settings, you can hide the personal race banner or switch Activity Box clubs to public live timing only. Switching restarts detection. Public feeds may lack identifiers needed to recognize your race. This preference does not change sign-in or race history.
- Race engineer starts automatically when the app detects your race and headphones are connected. In **Settings → Race engineer**, turn off **Headphones only** to allow other audio outputs, or disable **Automatic start** to start manually from Live. To start before you appear on the board, open **Live → Headphones → Wait for my race** for your club. Enable background tracking and notifications before locking the phone. The engineer confirms the wait and announces when your driver is identified. Stopping voice on Live silences announcements for the current heat and leaves background tracking on if enabled. The engineer checks in every 45 seconds while waiting. Choose how often you hear lap times, position changes, personal bests and gaps to adjacent drivers. Intervals are announced only when the timing feed supports them. At Drive, the optional yellow flag announcement uses a second timing connection while the engineer is active. It reports a completed lap only when the two boards identify the same heat. Always follow trackside signals.
- Choose a voice separately for each language. Russian includes both GigaEdge recordings from the iOS app and five phrasing styles. English includes Heart and Michael, generated offline with [Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M) (`af_heart` and `am_michael`). The APK contains indexed audio clips. No model or cloud speech service is required. You can also use offline voices installed in the default Android speech engine. **Play sample** works without headphones and uses your style, precision, rounding and speed. You can limit Bluetooth announcements to a specific headset if Android identifies it.
- Enable notifications to follow a race when the screen is locked. Background tracking starts automatically by default. The notification shows the driver and estimated lap progress when timing data is available. Tap it to return to Live or use Stop to end tracking. Waiting and racing have no fixed duration limit in the app. A confirmed finish leaves the result visible for up to five minutes. A driver or heat change or two minutes without fresh data during a race ends tracking. Android may still stop a background service.
- Compare the best laps for drivers or karts over 1, 7, or 14 days. For karts, switch to average or driver-adjusted pace to load individual kart histories from the public archive. Negative percentages indicate a faster kart within its comparison group.
- Driver-adjusted kart rankings offer **Balanced**, **Recent form** and **Classic**. Balanced reduces the effect of large time gaps and sparse comparisons. Recent form also halves the weight of older comparisons every two days. Classic preserves the original fit. Enable **3+ drivers** to hide karts with fewer than three distinct drivers contributing comparisons. Compare estimates within one group only.
- Open a kart from the adjusted ranking to compare it directly with another kart. The opponent with the most shared drivers is selected first. Each driver contributes a single vote across matching days. The median time gap and the two driving orders describe observed results independently of the ranking method.
- Enable **Kart trends** in **Experimental features** to see recurring opponents and relative lap time changes in driver-adjusted kart cards. One week compares two three-day windows and two weeks compares two six-day windows. Only completed days count. Shared races do not establish an official class. This option is off by default and leaves rankings unchanged.
- Change the period inside a kart card without changing the ranking. Cards opened from the ranking recalculate comparisons for the selected period. At Activity Box clubs, **All time** reads every saved finish for that kart on this device. The chart and average use one best lap per race, counting only laps with a confirmed kart number. A published club record can improve the best time for a shorter period.
- In Primo race results, tap a driver's kart number to see its other races. Kart classes without a number do not open a kart card.
- Recent club results, profiles, rankings and history use bounded in-memory snapshots for up to ten minutes. Screens refresh in the background and mark previously loaded results when a refresh fails. Kart analysis can reuse a matching sample for 90 seconds. Private snapshots are scoped to a signed-in club account. Live timing and QR codes bypass the snapshot cache.
- Tap or drag across a lap chart to see each driver’s time and gap to the fastest driver on that lap. Toggle individual drivers or use **Hide all** to focus on a new selection. At Primo, choose the participants before loading their laps for a chart or pace comparison. Short result lists use green for quicker laps and red for slower laps. Unavailable times stay neutral.
- Open a race to compare median pace. Select a driver to check their three-lap average and how often they came within half a second of their fastest lap.
- In a profile, select a day, week, month, year, or all available races. The chart, statistics and race list share the selection. At Primo, the period applies to the selected progress series. In **My races** at PitStop clubs, you can filter the winners and their races by period.
- Open the driver directory from Rankings to search by name or ID. Enter a numeric archive ID to open a public profile directly. At PitStop clubs, search includes the last 24 personal race rosters and shows ranking entries without a known profile ID separately. Favorites and manual profile selections are stored per club.
- In the public directory, type a name and search race rosters to include drivers missing from the archive listing. You can stop, retry failed reads or continue to older races. The app caches public names, aliases and driver IDs for up to 512 races or 512 KiB per club. Signed-in PitStop directories also use historical rankings. Points help find profiles and are excluded from lap records.
- Driver history marks races you shared and wins by that driver in those races. Open a kart from the history, or follow a published driver link back from a kart card. Public kart cards also link to the club archive.
- Sign in to Activity Box by email and code or by scanning your own QR code. A signed-in account takes precedence over a manual selection. Photos appear when the club provides an identifiable profile and image.

## Settings and privacy

Open Settings for the installed version, project links and the offline privacy policy in English or Russian. **About Karting SPb → Sample race** opens a fictional race with lap times, positions, sectors and pace comparisons. Exploring it requires no club credentials and does not change your race history.

**Delete app data** asks for confirmation before Android clears storage and closes the app. It signs you out of every club and removes saved codes, local race results, profile links, favorites and settings. Club accounts, server records and files you exported elsewhere remain intact.

### Diagnostics

In Release, open **Settings** and tap the **Version** row ten times in succession. This reveals **Debug options** at the bottom of Settings. The section is always visible in Debug.

Source labels and diagnostic tools have separate switches. Both start off. The app remembers your choices across launches. **Hide debug options** turns both off, clears the local diagnostic log and hides the section.

- Copy status and counts from Live, Driver Display, account screens and results. Reports omit names, identifiers, times, QR codes, credentials, response bodies and request URLs. Review the clipboard before sharing.
- Preview the race banner, compare shimmer, pulse, track and system loading indicators or check the selected Activity Box club’s guest catalogue. An advertised route does not guarantee access or data.
- Open a driver in **My races** at a PitStop club and select **Check driver identification** to compare the result with the roster, rankings, archive, saved Live finishes and known profiles. This check never changes profile links.
- On Live, select a driver to test announcements during a fresh running heat. This uses the current speech and headphone settings even if automatic announcements are off. Leaving Live ends the test. The preview never identifies that driver as you or starts a background service.
- For an offline test, turn on **Show debug options** and open **12-minute test race** in Settings or the race engineer settings. Start immediately or wait one minute before the start. The simulation runs 24 laps in the normal race service with the selected voice and headphone settings. For screen-off testing, enable background tracking, allow notifications and wait for confirmation. Test laps stay out of club history. Stop from the test controls, Live or the notification.
- **Race engineer log** shows up to 400 recent events in UTC. It records waiting and detection decisions, timing gaps, service lifecycle, lap announcements, audio routing and playback outcomes. It omits spoken text, device names and account details. Copy a report after the test or clear it from the same screen. Disabling debug options stops recording and any simulated heat.
- The log also shows media volume, mute status, screen and power-saving state. Use the silent check to record the current state without taking audio focus or playing a sample.
- In a signed-in Primo profile, open **Primo web cabinet**. The browser starts with a checked copy of the active web session. **Copy debug info** exports up to 160 events with request paths and field names, without cookie or field values. Recent WebView versions also report XHR and Fetch status and duration. Older versions provide basic request information. Closing the cabinet discards the browser session and its log.

## Build on macOS

The APK targets Android 9 or later on ARM64 devices (`arm64-v8a`). The project uses Android SDK 37. Gradle uses the exact KartingCore release in [core/Package.swift](core/Package.swift). [Package.resolved](core/Package.resolved) pins the commit. The first build fetches it automatically. You only need this repository.

### Updating KartingCore

Choose a [published package version](https://github.com/panandafog/KartingCore/tags) and edit `exact:` in `core/Package.swift`. Run these commands after setting up the toolchains below.

```sh
swift package --package-path core resolve
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Check the version and revision in `core/Package.resolved`. Commit both package files together after verifying the Android bridge. The iOS app can stay on its current version.

### Toolchains

Install Android SDK Platform 37.0 and Build Tools 37.0.0, then set `ANDROID_HOME` or configure `sdk.dir` in `local.properties`. From the project root, run the [setup script](scripts/setup-tools.sh) once.

```sh
bash scripts/setup-tools.sh
```

The script downloads missing toolchains from Swift and Google, checks the SHA-256 of each archive, and unpacks it under the ignored `.tools/` directory. It reuses existing installations. A fresh setup downloads about 2.8 GB. The [build environment](scripts/env.sh) uses these paths.

| Component | Expected path relative to the Android repository |
| --- | --- |
| Swift 6.4.4 for macOS | `.tools/swift-dist/swift-6.4.4-RELEASE-osx-package.pkg/Payload/usr/bin/swiftc` |
| Swift SDK for Android 6.4.4 | `.tools/sdks/swift-6.4.4-RELEASE_android.artifactbundle/swift-android/` |
| Android NDK r30 | `.tools/android-ndk-r30/` |

Open the project in Android Studio or build with the Gradle wrapper. The following commands assume a standard Android Studio installation on macOS.

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
./gradlew :app:assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`.

## Verification

The host tests use SwiftPM and a full JDK with `include/jni.h` and `include/darwin/jni_md.h`. The runtime bundled with Android Studio may lack these headers. Set `JNI_JDK` to your full JDK if its location differs from the default in [build-host.sh](scripts/build-host.sh).

```sh
export JNI_JDK="/Library/Java/JavaVirtualMachines/openjdk.jdk/Contents/Home"
./gradlew :app:lintDebug :app:testDebugUnitTest
```

Run `./gradlew :app:testDebugUnitTest --tests '*Widget*'` to test the home screen widgets. Robolectric renders the widgets in light and dark mode on Android 9 and 15. Tests cover Russian and English, system and fixed themes, resizing, enlarged text, club changes, offline results, links, scheduling and logout. Review the PNGs in `app/build/reports/widget-previews/`. After changing a layout, run `bash scripts/widget-previews.sh` to refresh the launcher previews for both themes and languages from the synthetic test data. `WidgetDeviceTest` verifies that the Android host can inflate and reapply all layouts from parcelled views. Check launcher placement and tap behavior on a phone.

The default unit tests use local fixtures. To exercise public races, rankings, and timing feeds for all six clubs, run the optional network checks. They use guest sessions for the four Activity Box clubs.

```sh
./gradlew :app:testDebugUnitTest -PliveSmoke
```

Host tests load a macOS build of the JNI bridge. Use an ARM64 Android device to verify the APK and Compose screens. For an offline Kart Chrono check, run `scripts/smoke.sh history.html results.html RUN_ID` with saved pages for a race with timed laps.

### Device tests

`AccountFeaturesTest` checks saved sign-in codes, local race history, pace calculations, PDF sharing and announcement language with synthetic data. `SettingsTest` checks the debug implementation and both translations of the privacy controls.

The `BoxProfileTest` device checks use a synthetic portrait. Passing `-e boxReads true` to the instrumentation runner also checks profile, opening hours, membership and inbox reads for the signed-in clubs on that device. The test never submits profile edits.

The `PrimoStorageTest` device checks cover encrypted storage, club isolation, live driver details across heat changes, published profile matching, mobile lap splits and progress dates using synthetic fixtures. `DriverSettingsTest` verifies that display and live preferences survive reloading in isolated test storage. `EngineerBankDecodeTest` checks the four bundled voices on the device without playing audio. The optional `RaceServiceTest` device tests simulate a personal race and check system speech without playing audio. The service test requires notifications, background tracking on, and voice off. The speech tests require a working engine and a voice for the device language.

### GitHub Actions

The [Android workflow](.github/workflows/android.yml) runs on GitHub-hosted macOS for pushes to `main`, `dev` and `feature/**`, pull requests into `main` or `dev`, and manual runs. It uses the same locked KartingCore revision as Gradle, prepares the toolchains, runs offline JNI unit tests and lint, builds the ARM64 debug and test APKs, and validates the release APK and Android App Bundle. Download the APK and reports from the workflow run's **Artifacts** section for seven days. The runner does not use a device or sign in to a club.

### Testing APK updates over USB

The GitHub build checks for a stable release once a day while open. In **Settings → App updates**, disable automatic checks or check manually. **Later** hides a version for a day. **Update** downloads the APK and verifies its checksum, package, version and signing certificate before opening the Android installer.

Use the debug-signed `updateDemo` variant to try this flow without a public release. The test app has a separate ID and storage. Connect one ARM64 device with USB debugging enabled, put `adb` on your PATH, then run these commands from the repository root.

```sh
bash scripts/build-update-demo.sh
adb reverse --no-rebind tcp:18765 tcp:18765
adb install .tools/update-demo/0.1.1.apk
python3 scripts/update-demo.py
```

Open **Karting SPb Update Test**. Check the update banner, tap **Update**, allow installation from the test app if prompted and confirm the upgrade. Reopen the app and check for version 0.1.2 in Settings. For a negative test, start the server with `--corrupt` before updating. Restart it without the flag to retry with the original file.

Stop the server with Ctrl+C and run `adb reverse --remove tcp:18765`. To repeat from a clean test install, `adb uninstall com.panandafog.karting.updatetest` removes only the demo and its data.

### Release checks

Build and verify the unsigned artifacts locally with the same toolchains.

```sh
JNI_JDK="$JAVA_HOME" ./gradlew :app:lintRelease :app:assembleRelease :app:bundleRelease
bash scripts/check-release.sh
```

The check verifies the application ID, version, minimum SDK, ARM64 ABI, JNI class name, club configuration and 16 KB alignment. It verifies that the release APK is non-debuggable, checks for diagnostic reporting in both artifacts and rejects the local update feed. The settings tests run with both Debug and Release build flags. Before distributing a build, test the optimized APK on a device and retain the matching `app/build/outputs/mapping/release/mapping.txt` for crash reports. Keep signing keys outside the repository. Regular CI leaves release builds unsigned.

### Releasing Android

Use the matching [release notes](release-notes) in the optional **Notes** field when running the workflow.

1. Update `kartingVersion` and `kartingVersionCode` in [gradle.properties](gradle.properties) on `dev`. Open a release pull request into `main`, wait for CI and merge it. Open [Release Android](https://github.com/panandafog/KartingSPb-Android/actions/workflows/release.yml), select **Run workflow** on `main` and enter that same version. Release notes are optional.
2. Leave **Sign with the permanent key and publish on GitHub after approval** unchecked for a preview. This runs the build and verification with a temporary key. The preview cannot update an existing release installation. Its artifacts expire after seven days.
3. For a public release, run the workflow with the checkbox selected. After tests and lint pass, check the commit and version under **Review deployments**, choose `android-release` and approve. The workflow verifies the signatures and creates a draft. It checks that the manual download (`KartingSPb-Install-arm64-v8a.apk`) and in-app update (`KartingSPb-arm64-v8a.apk`) match the same signed APK and verifies both checksum files before publishing. Keep the update filename stable for existing clients. The workflow stops if `main` has moved or the tag or release already exists.
4. Save the matching AAB and R8 `mapping.txt` from the run's release artifact. Actions retains these files for up to 90 days. Artifacts in this public repository are accessible to signed-in GitHub users. There is no Google Play upload.

Local builds, CI and release builds share the committed version. Each component of `X.Y.Z` must be between 0 and 999. Android's version code is `X × 1000000 + Y × 1000 + Z` (1001 for 0.1.1). The original 0.1.0 uses code 1. The release workflow checks both values before building and publishing.

Keep the `android-release` environment restricted to the `main` branch with a required reviewer. The signing job reads `ANDROID_KEYSTORE_BASE64` and `ANDROID_KEYSTORE_PASSWORD` from this environment. Gradle and the publication job have no access to the key. Keep a separate backup of the keystore and its password.

## How the projects fit together

| Location | Responsibility |
| --- | --- |
| [app/src/main](app/src/main) | Kotlin UI, HTTP and WebSocket connections, Android Keystore, and JNI entry points |
| [core/Sources/Bridge](core/Sources/Bridge) | C bindings between Java and Swift |
| [core/Sources/KartingAndroid](core/Sources/KartingAndroid) | Swift adapters for Android requests, responses, and timing streams |
| [KartingCore](https://github.com/panandafog/KartingCore) | Shared provider formats, accounts, timing state, pilot matching, and lap calculations |

Gradle builds the ARM64 library through [build-core.sh](scripts/build-core.sh) and bundles the club configuration from the same resolved source tree. The host build uses [core/Package.swift](core/Package.swift). See [AGENTS.md](AGENTS.md) for the workflow when changing both repositories.

## Activity Box

Select the same Activity Box club on both phones. On the phone where you are already signed in, open **Profile → ⋮ → QR code for sign-in on another phone**. Scan it from the sign-in screen on your other phone. Keep this code private. At reception, open the race license directly from your profile.

Club uses the Activity Box schedule when available. Regular hours come from the [PitStop contacts page](https://kartingpitstop.ru/about/contacts/) and [Primo Karting](https://primokarting.ru/) and may differ on holidays. My races groups winners by the published person ID. Select a winner to filter the list.

The profile shows your results, podium finishes and membership dates when available. Open **Membership** to check current status or **Inbox** to read club messages. These views fetch data on demand.

When the club allows edits, **Edit profile** lets you update your name, nickname and photo. Drag or pinch to crop a square. **Save changes** sends the details and photo separately to the selected club. If only the photo fails, retrying skips the saved fields.

With **Remember sign-in** enabled, Android Keystore protects each club session and its saved email codes in the app’s no-backup directory. Signing out clears the session. A confirmed email code remains available for the same address and club. Use **Forget saved code** on the sign-in screen to remove it. Another club may suggest the email address, but never reuses the code. A QR login does not create an email suggestion. With the switch off, a successful email login removes that saved code and keeps the session in memory only. An authenticated read that returns HTTP 401 triggers one renewal attempt if the session has a sign-in code. Network errors and HTTP 403 do not trigger sign-in.

Open **Profile → Orders and receipts** to view orders and open, save or share a PDF provided by the club. In **My races**, open an event and select **Share results** to share its text or result images when available. Previews stay in the app. Sharing a file creates a temporary copy in the app cache.

## Primo Karting

Select Primo Karting and open Profile to sign in with your email or nickname and password. Profile shows your photo, membership QR, statistics and latest race when available. Rankings opens Best times after sign-in. Choose a category, period, gender and weight, or search for a driver. Scroll for more results. Tap a linked participant to open a published profile.

Open **My races** for the session history and standings. Select a driver for lap times and sector splits or compare all drivers on one chart. The progress chart groups results by track and kart category. The latest race links to the first history entry only when position and best lap agree.

Search public records and recent race results by driver name without signing in. Open a kart in the rankings to see its results in the loaded races and jump to a race.

While the app is open, it checks the Primo board for a signed-in driver even when another club is selected. A unique nickname selects a row for verification. The published member ID must match your account before the app offers Driver Display or starts personal race notifications and optional voice updates. A new heat requires a new match.

Tap a driver on the Primo live board to view recent lap times, a chart, sector splits and pit stops. The window starts at 30 laps and refreshes after each crossing. Load earlier laps in batches of 30. A published member ID opens the driver's profile after sign-in. If the board switches heats, the previous results stay visible and stop updating.

When signed in, the public archive marks your races after checking your finish against the cabinet standings. Tap a linked portrait or the profile button in the results to see a driver's profile. In other races, Best Times must provide a unique link and the profile must confirm the finish. Names alone never establish a match. Thumbnail and search caches are bounded, live in memory and clear on sign-out.

Primo uses separate sessions for the Apex Timing cabinet and the mobile timing service. The mobile session is created on demand for archive matching, progress and lap details. Its cookies stay in memory. The cabinet can still show race results if the mobile service is unavailable.

With **Remember sign-in** enabled, the app encrypts your Primo login, password and cookies with a separate Android Keystore key. It checks the stored session first and retries sign-in once if it expires. With the switch off, the account stays in memory. Signing out clears the local account. Public records remain available without signing in.
