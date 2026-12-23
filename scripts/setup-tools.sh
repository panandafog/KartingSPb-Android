#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh

mkdir -p .tools/sdks
stage=$(mktemp -d "$PWD/.tools/setup.XXXXXXXX")
trap 'rm -rf "$stage"' EXIT

download() {
    local url="$1" digest="$2" file="$3"
    curl --fail --location --retry 3 --silent --show-error --output "$stage/$file" "$url"
    (cd "$stage" && printf '%s  %s\n' "$digest" "$file" | shasum -a 256 -c -)
}

# Extract into a temporary directory so an interrupted download can be retried.
# Leave existing installations alone, including manually prepared toolchains.
base=https://download.swift.org/swift-6.4.4-release
release=swift-6.4.4-RELEASE
if [[ ! -d .tools/swift-dist ]]; then
    download "$base/xcode/$release/$release-osx.pkg" \
        8ecb914aee986ea04776d845a1c9409293ff125e212945763bb6890756c005e1 swift.pkg
    pkgutil --expand-full "$stage/swift.pkg" "$stage/swift-dist"
    mv "$stage/swift-dist" .tools/swift-dist
    rm "$stage/swift.pkg"
fi

if [[ ! -d "$ANDROID_NDK_HOME" ]]; then
    download https://dl.google.com/android/repository/android-ndk-r30-darwin.zip \
        d125634de97b26deb1e1bb1a562f9d839aa5803d1784a1e414485f5ccbe6739f ndk.zip
    unzip -q "$stage/ndk.zip" -d "$stage"
    mv "$stage/android-ndk-r30" "$ANDROID_NDK_HOME"
    rm "$stage/ndk.zip"
fi

if [[ ! -d "${sdk%/*}" ]]; then
    bundle="${release}_android.artifactbundle"
    download "$base/android-sdk/$release/$bundle.tar.gz" \
        02cbb6152920de71709c135d21e4b6797ee136825f834ed68396246f4a20f770 sdk.tar.gz
    tar -xzf "$stage/sdk.tar.gz" -C "$stage"
    mv "$stage/$bundle" .tools/sdks/
fi

if [[ ! -x "$swift_bin/swiftc" || ! -x "$ndk/bin/aarch64-linux-android28-clang" || ! -f "$sdk/scripts/setup-android-sdk.sh" ]]; then
    echo "Incomplete toolchain in .tools. Check the paths in scripts/env.sh." >&2
    exit 1
fi
"$swift_bin/swiftc" --version
