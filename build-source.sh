#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_SDK_ROOT:?Set ANDROID_SDK_ROOT}"
sdk="$ANDROID_SDK_ROOT"
bt="$sdk/build-tools/35.0.0"
jar="$sdk/platforms/android-34/android.jar"
out="${OUT_DIR:-build}"
mkdir -p "$out/generated" "$out/classes" "$out/dex"
"$bt/aapt2" compile --dir res -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml --min-sdk-version 24 --target-sdk-version 28 --java "$out/generated" --auto-add-overlay -o "$out/resources.apk" "$out/res.zip"
find src "$out/generated" -name '*.java' -print | sort > "$out/java.list"
javac --release 8 -classpath "$jar" -d "$out/classes" @"$out/java.list"
jar --create --file "$out/classes.jar" -C "$out/classes" .
"$bt/d8" --release --min-api 24 --lib "$jar" --output "$out/dex" "$out/classes.jar"
