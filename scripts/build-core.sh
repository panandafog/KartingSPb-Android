#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/env.sh
if [[ ! -f "$sdk/ndk-sysroot/usr/include/jni.h" ]]; then
    bash "$sdk/scripts/setup-android-sdk.sh"
fi
out=app/build/generated/swiftBridge/arm64-v8a
mkdir -p "$out" core/.build
"$ndk/bin/aarch64-linux-android28-clang" -O2 -fPIC -c core/Sources/Bridge/bridge.c -o core/.build/bridge.o
modules=core/.build/android-arm64
mkdir -p "$modules"
flags=(-swift-version 6 -O -whole-module-optimization -target aarch64-unknown-linux-android28
    -sdk "$sdk/ndk-sysroot" -resource-dir "$sdk/swift-resources/usr/lib/swift_static-aarch64" -static-stdlib)
sources=()
while IFS= read -r file; do sources+=("$file"); done < <(
    find core/.build/checkouts/KartingCore/Sources/KartingCore -name '*.swift' -type f | LC_ALL=C sort
)
swiftc "${flags[@]}" -module-name KartingCore -parse-as-library -emit-object -emit-module \
    -emit-module-path "$modules/KartingCore.swiftmodule" "${sources[@]}" -o "$modules/KartingCore.o"
swiftc "${flags[@]}" -emit-library -module-name KartingAndroid -I "$modules" \
    -Xclang-linker "-resource-dir=$ndk/lib/clang/21" -Xclang-linker -fuse-ld=lld \
    -Xlinker -z -Xlinker max-page-size=16384 -Xlinker --gc-sections \
    -Xlinker --no-undefined -Xlinker --exclude-libs=ALL \
    core/Sources/KartingAndroid/*.swift "$modules/KartingCore.o" core/.build/bridge.o -o "$out/libKartingAndroid.so"
"$ndk/bin/llvm-strip" --strip-unneeded "$out/libKartingAndroid.so"
"$ndk/bin/llvm-readelf" -d "$out/libKartingAndroid.so" | grep NEEDED
"$ndk/bin/llvm-strip" --strip-unneeded "$ndk/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" -o "$out/libc++_shared.so"
