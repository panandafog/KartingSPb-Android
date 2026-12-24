#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."

out=.tools/update-demo
mkdir -p "$out"
for patch in 1 2; do
    ./gradlew :app:assembleUpdateDemo -PkartingVersion="0.1.$patch" -PkartingVersionCode="100$patch"
    cp app/build/outputs/apk/updateDemo/app-updateDemo.apk "$out/0.1.$patch.apk"
done
