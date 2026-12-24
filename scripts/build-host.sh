#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
jdk="${JNI_JDK:-/Library/Java/JavaVirtualMachines/openjdk.jdk/Contents/Home}"
swift build --build-system native --package-path core --force-resolved-versions -Xcc "-I$jdk/include" -Xcc "-I$jdk/include/darwin"
