#!/usr/bin/env bash
# Run after ./gradlew :app:assembleDebug with one Android 13+ test emulator connected.
set -euo pipefail
cd "$(dirname "$0")/../.."
sdk="${ANDROID_HOME:-$(cd .. && pwd)/android/sdk}"
adb="$sdk/platform-tools/adb"
jar="$sdk/platforms/android-37.0/android.jar"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
javac --release 11 -encoding UTF-8 -cp "$jar" -d "$tmp" tests/radio/RadioParcel.java
"$sdk/build-tools/37.0.0/d8" --min-api 33 --lib "$jar" --output "$tmp" "$tmp/RadioParcel.class"
remote=$("$adb" shell mktemp -d /data/local/tmp/geoshift.XXXXXXXX)
[[ "$remote" =~ ^/data/local/tmp/geoshift\.[a-zA-Z0-9]+$ ]]
trap 'rm -rf "$tmp"; "$adb" shell rm -rf "$remote"' EXIT
"$adb" push "$tmp/classes.dex" app/build/outputs/apk/debug/app-debug.apk "$remote/"
"$adb" shell chmod 444 "$remote/classes.dex" "$remote/app-debug.apk"
"$adb" shell "CLASSPATH=$remote/classes.dex:$remote/app-debug.apk app_process /system/bin RadioParcel"
