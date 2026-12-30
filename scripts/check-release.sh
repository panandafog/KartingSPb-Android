#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh

tools="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/37.0.0"
apk=app/build/outputs/apk/release/app-release-unsigned.apk
bundle=app/build/outputs/bundle/release/app-release.aab

"$tools/zipalign" -c -P 16 4 "$apk"
badging=$("$tools/aapt" dump badging "$apk")
grep -F "package: name='com.panandafog.karting'" <<< "$badging"
version=$(sed -n 's/^kartingVersion=//p' gradle.properties)
code=$(sed -n 's/^kartingVersionCode=//p' gradle.properties)
grep -Fq "versionCode='$code' versionName='$version'" <<< "$badging" || {
    echo "Release APK does not match gradle.properties ($version, $code)" >&2
    exit 1
}
grep -Fx "sdkVersion:'28'" <<< "$badging"
grep -Fx "native-code: 'arm64-v8a'" <<< "$badging"
if grep -q '^application-debuggable' <<< "$badging"; then
    echo "Release APK is debuggable" >&2
    exit 1
fi

# R8 must preserve the class referenced by name from the JNI entry points.
grep -Fx 'com.panandafog.karting.NativeArchive -> com.panandafog.karting.NativeArchive:' \
    app/build/outputs/mapping/release/mapping.txt
if grep -Eq '^com\.panandafog\.karting\.(DebugApplication|DebugReport|DriverProbe|TrackIndicatorKt|VoicePreviewKt|EngineerJournal|EngineerTestRace|EngineerDiagnosticsKt|PrimoBrowser|PrimoCabinetLog|PrimoDebugCabinetKt)' \
    app/build/outputs/mapping/release/mapping.txt; then
    echo "Debug implementation in release mapping" >&2
    exit 1
fi
for archive in "$apk" "$bundle"; do
    prefix=""
    if [[ "$archive" == "$bundle" ]]; then prefix=base/; fi
    unzip -tq "$archive"
    entries=$(unzip -Z1 "$archive")
    # Neither the local feed nor its cleartext exception belongs in a public build.
    dex="classes*.dex"
    if [[ "$archive" == "$bundle" ]]; then dex="base/dex/$dex"; fi
    unzip -p "$archive" "$dex" | LC_ALL=C grep -aF 'https://github.com/panandafog/KartingSPb-Android/releases' >/dev/null
    if unzip -p "$archive" "$dex" | LC_ALL=C grep -aF 'Karting SPb debug report' >/dev/null; then
        echo "Debug reporting code in $archive" >&2
        exit 1
    fi
    if grep -Fq 'primo_requests' <<< "$entries" ||
        unzip -p "$archive" "$dex" | LC_ALL=C grep -aE 'Primo web cabinet · network diagnostics|engineer-diagnostics' >/dev/null; then
        echo "Debug diagnostics in $archive" >&2
        exit 1
    fi
    if grep -Fq 'update_demo_network' <<< "$entries" ||
        unzip -p "$archive" "$dex" | LC_ALL=C grep -aF '127.0.0.1:18765' >/dev/null; then
        echo "Test update feed found in $archive" >&2
        exit 1
    fi
    for path in assets/ActivityBoxVenues.json lib/arm64-v8a/{libKartingAndroid,libc++_shared}.so; do
        grep -Fx "$prefix$path" <<< "$entries"
    done
    # Check every actual packaged shared library, including third-party dependencies.
    while IFS= read -r path; do
        headers=$(unzip -p "$archive" "$path" | "$ndk/bin/llvm-readelf" -lW -)
        alignments=$(awk '$1 == "LOAD" {print $NF}' <<< "$headers")
        if [[ -z "$alignments" ]]; then
            echo "No loadable segments in $path" >&2
            exit 1
        fi
        for alignment in $alignments; do
            if (( alignment < 16384 )); then
                echo "Invalid 16 KB alignment in $path" >&2
                exit 1
            fi
        done
    done < <(grep -E "^${prefix}lib/arm64-v8a/.+\.so$" <<< "$entries")
done
