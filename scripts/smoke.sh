#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/Library/Java/JavaVirtualMachines/openjdk.jdk/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"
scripts/build-host.sh
javac -encoding UTF-8 -d core/.build app/src/main/java/com/panandafog/karting/NativeArchive.java scripts/Smoke.java
java -Djava.library.path=core/.build/debug -cp core/.build com.panandafog.karting.Smoke "$@"
