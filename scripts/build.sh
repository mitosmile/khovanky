#!/usr/bin/env bash
# Builds the APK and runs the unit tests. Uses the JDK and Android SDK in the home folder if present.
set -euo pipefail
cd "$(dirname "$0")/.."
JDK=$(ls -d "$HOME"/.local/share/jdk/jdk-17* 2>/dev/null | head -1 || true)
[ -n "$JDK" ] && export JAVA_HOME="$JDK"
grep -q '^sdk.dir=' local.properties 2>/dev/null || echo "sdk.dir=$HOME/Android/Sdk" >> local.properties
./gradlew --console=plain :app:testDebugUnitTest :app:assembleDebug
mkdir -p dist
cp app/build/outputs/apk/debug/app-debug.apk dist/khovanky.apk
echo "APK: $(pwd)/dist/khovanky.apk"
