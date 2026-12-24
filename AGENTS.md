# Contributing to Karting SPb for Android

This repository contains the Android client and its JNI bridge. [KartingCore](https://github.com/panandafog/KartingCore) contains the Swift logic shared with [KartingSPb for iOS](https://github.com/panandafog/KartingSPb).

## Workflow

- Base Android contributions on `dev` and target `dev` in pull requests. Release from `main`. Keep each change focused and describe how you verified it.
- Use the isolated [update demo](README.md#testing-apk-updates-over-usb) for on-device upgrade checks. Keep the loopback endpoint and cleartext exception out of production builds.
- Search [project issues](https://github.com/panandafog/KartingSPb/issues) first. Write new reports in English and identify the affected platform, club, and reproduction steps. Keep credentials, QR payloads, and personal data out of issues and logs.
- Check each affected repository's status and follow its own `AGENTS.md`. This client resolves an exact KartingCore release independently of iOS.
- Commit changes in their respective repositories and link dependent pull requests. [Update the package manually](README.md#updating-kartingcore) after a release. Commit `core/Package.swift` and `core/Package.resolved` together. Keep the host JNI bridge, ARM64 build and assets on that same revision.

## Placement and boundaries

- Keep Compose screens, navigation, Android lifecycle, network transport, and secure storage under `app/src/main`. Keep user-facing text in English and Russian under `res/values` and `res/values-ru`.
- Put reusable provider parsing, identity matching, and timing calculations in KartingCore. Use the club configuration bundled from its `Resources` directory. Keep identities and sessions scoped to the selected club.
- Keep Android-specific Swift adapters in `core/Sources/KartingAndroid` and C bindings in `core/Sources/Bridge`. When adding a JNI operation, keep the numeric IDs in `NativeArchive.java` and `Export.swift` aligned. Exercise the operation through Kotlin in a fixture test.
- Use one native timing stream per connection and close it when collection ends. Keep session data in the platform store and preserve the ability to reopen existing encrypted sessions when changing their format.
- Keep SDKs, toolchains, local paths, test accounts, and generated binaries out of commits. Check [scripts/env.sh](scripts/env.sh) and the [build instructions](README.md#toolchains) before diagnosing missing dependencies.

## Verification

- Run `bash scripts/setup-tools.sh` on a fresh macOS checkout. Keep its checksums and paths in sync with `scripts/env.sh` when upgrading tools.
- Run `./gradlew :app:testDebugUnitTest :app:lintDebug` for local checks. Host tests use SwiftPM and require a JDK with JNI headers.
- Run `./gradlew :app:assembleDebug` for changes to native code or build configuration. This checks compilation for Android ARM64. Report device testing separately.
- Run `swift test` in the KartingCore repository for shared changes. Check the iOS consumer if a shared API changes.
- Use `-PliveSmoke` only for intentional network checks. Keep default tests offline and use synthetic fixtures.
