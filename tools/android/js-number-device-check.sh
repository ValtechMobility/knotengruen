#!/usr/bin/env bash
# Runs core-model's formatJsNumber on Android ART over the Node.js-generated corpus.
# Usage: tools/android/js-number-device-check.sh <adb serial>   (project AVD: knotengruen-aaos-33)
# Builds the core-model JVM jar, dexes it with kotlin-stdlib and JsNumberCheck.java (d8 from the Android SDK),
# runs it with dalvikvm on the device and fails if any value differs from JS String(x).
set -euo pipefail
SERIAL=$1
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
sdk="${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' "$root/local.properties" 2>/dev/null)}"
sdk="${sdk:-$HOME/Android/Sdk}"
adb="$sdk/platform-tools/adb -s $SERIAL"
d8="$(ls -d "$sdk"/build-tools/*/d8 | sort -V | tail -1)"
work="$root/build/js-number-device-check"
rm -rf "$work" && mkdir -p "$work/classes"

"$root/gradlew" -p "$root" -q :core-model:jvmJar
jar="$(ls "$root"/core-model/build/libs/core-model-jvm-*.jar | grep -v sources | head -1)"
stdlib="$(find "$HOME/.gradle/caches/modules-2" -name 'kotlin-stdlib-2.2.0.jar' | head -1)"
javac --release 8 -nowarn -cp "$jar" -d "$work/classes" "$here/JsNumberCheck.java"
"$d8" --min-api 26 --output "$work" "$work"/classes/*.class "$jar" "$stdlib" 2> "$work/d8.log" || { cat "$work/d8.log"; exit 1; }
$adb push "$work/classes.dex" /data/local/tmp/js-number-check.dex > /dev/null
$adb push "$root/tools/reference/js-number-corpus.txt" /data/local/tmp/js-number-corpus.txt > /dev/null
echo "API level $($adb shell getprop ro.build.version.sdk | tr -d '\r')"
$adb shell dalvikvm -cp /data/local/tmp/js-number-check.dex JsNumberCheck /data/local/tmp/js-number-corpus.txt
