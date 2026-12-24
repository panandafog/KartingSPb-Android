#!/usr/bin/env bash
# Run in a fresh signing job. Never supply production secrets to Gradle.
set -euo pipefail
umask 077

mode=$1
version=$2
code=$3
input=$4
dest=$5
tools="${ANDROID_HOME:?}/build-tools/37.0.0"
work=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/karting-sign.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
store="$work/key.p12"
alias_name=karting-spb
name="KartingSPb-$version"
case "$mode" in
    publish)
        [[ ${GITHUB_REF:-} == refs/heads/main && ${GITHUB_REPOSITORY:-} == panandafog/KartingSPb-Android ]]
        : "${ANDROID_KEYSTORE_PASSWORD:?}" "${ANDROID_KEYSTORE_BASE64:?}"
        printf '%s' "$ANDROID_KEYSTORE_BASE64" | openssl base64 -A -d > "$store"
        unset ANDROID_KEYSTORE_BASE64
        expected=1502738b7a68ca0b62b8904fa17653c07cc20f0ed06edbc36a5d4176f60a4d20
        ;;
    preview)
        name="$name-preview"
        ANDROID_KEYSTORE_PASSWORD=$(openssl rand -hex 32)
        export ANDROID_KEYSTORE_PASSWORD
        keytool -genkeypair -storetype PKCS12 -keystore "$store" -alias "$alias_name" \
            -storepass:env ANDROID_KEYSTORE_PASSWORD -keyalg RSA -keysize 2048 -validity 2 \
            -dname "CN=Karting SPb Temporary Preview" -noprompt
        expected=$(keytool -exportcert -keystore "$store" -alias "$alias_name" \
            -storepass:env ANDROID_KEYSTORE_PASSWORD | shasum -a 256 | cut -d' ' -f1)
        ;;
    *) exit 2 ;;
esac

mkdir -p "$dest"
apk="$dest/$name-arm64-v8a.apk"
bundle="$dest/$name.aab"
"$tools/apksigner" sign --ks "$store" --ks-key-alias "$alias_name" \
    --ks-pass env:ANDROID_KEYSTORE_PASSWORD --v4-signing-enabled false \
    --out "$apk" "$input/app-release-unsigned.apk"
jarsigner -keystore "$store" -storepass:env ANDROID_KEYSTORE_PASSWORD \
    -signedjar "$bundle" "$input/app-release.aab" "$alias_name"
# Trust only this keystore for the self-signed app certificate.
jarsigner -verify -strict -keystore "$store" -storepass:env ANDROID_KEYSTORE_PASSWORD "$bundle" "$alias_name"
unset ANDROID_KEYSTORE_PASSWORD
"$tools/apksigner" verify --print-certs "$apk" > "$work/cert"
grep -Fq "certificate SHA-256 digest: $expected" "$work/cert"
"$tools/zipalign" -c -P 16 4 "$apk"
"$tools/aapt" dump badging "$apk" > "$work/badging"
grep -F "package: name='com.panandafog.karting' versionCode='$code' versionName='$version'" "$work/badging"
grep -Fx "sdkVersion:'28'" "$work/badging"
grep -Fx "native-code: 'arm64-v8a'" "$work/badging"
if grep -q '^application-debuggable' "$work/badging"; then exit 1; fi
cp "$input/mapping.txt" "$dest/mapping.txt"
(cd "$dest" && shasum -a 256 "$name-arm64-v8a.apk" > "$name-arm64-v8a.apk.sha256")
