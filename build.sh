#!/bin/bash
# Muse Reflex v8 build: manual aapt2/javac/d8/apksigner, no Gradle.
# OCR deps (ML Kit bundled text-recognition 16.0.1 + transitive) live in deps/
# as AAR/JAR downloaded from Google Maven / Maven Central. Only classes.jar,
# assets/ and arm64-v8a native libs are packaged; AAR res/ is skipped (ML Kit
# OCR path does not use library resources) and heavy unused AndroidX subtrees
# (appcompat/activity/fragment UI, kotlin) are pruned — see DEPS list below.
set -euo pipefail
cd "$(dirname "$0")"
TOOLS=~/workspace/tools/reflex-build
export JAVA_HOME=$TOOLS/jdk
export PATH=$JAVA_HOME/bin:$PATH
BT=~/workspace/tools/android-sdk/build-tools/36.0.0
AJAR=~/workspace/tools/android-sdk/platforms/android-36/android.jar

DEPS=(
  kotlinx-coroutines-android-1.8.1.jar
  kotlinx-coroutines-core-jvm-1.8.1.jar
  geckoview-arm64.aar
  core-1.13.1.aar
  annotation-1.8.2.jar
  collection-1.4.2.jar
  lifecycle-common-2.8.7.jar
  lifecycle-process-2.8.7.aar
  lifecycle-runtime-2.8.7.aar
  media3-common-1.4.1.aar
  media3-datasource-1.4.1.aar
  media3-decoder-1.4.1.aar
  play-services-fido-21.0.0.aar
  kotlin-stdlib-1.9.24.jar
  snakeyaml-2.2.jar
  annotation-experimental-1.4.1.aar
  concurrent-futures-1.2.0.jar
  text-recognition-16.0.1.aar
  text-recognition-bundled-common-17.0.0.aar
  common-18.11.0.aar
  vision-common-17.3.0.aar
  vision-interfaces-16.2.0.aar
  play-services-mlkit-text-recognition-19.0.1.aar
  play-services-mlkit-text-recognition-common-19.1.0.aar
  play-services-base-18.5.0.aar
  play-services-basement-18.4.0.aar
  play-services-tasks-18.2.0.aar
  transport-api-2.2.1.aar
  transport-backend-cct-2.3.3.aar
  transport-runtime-2.2.5.aar
  firebase-components-16.1.0.aar
  firebase-annotations-16.0.0.jar
  firebase-encoders-16.1.0.jar
  firebase-encoders-json-17.1.0.aar
  image-1.0.0-beta1.aar
  exifinterface-1.0.0.aar
  fragment-1.0.0.aar
  lifecycle-livedata-2.0.0.aar
  lifecycle-livedata-core-2.0.0.aar
  lifecycle-viewmodel-2.0.0.aar
  core-common-2.0.0.jar
  core-runtime-2.0.0.aar
  versionedparcelable-1.1.0.aar
  javax.inject-1.jar
  shizuku-api-13.1.5.aar
  shizuku-provider-13.1.5.aar
  shizuku-aidl-13.1.5.aar
  shizuku-shared-13.1.5.aar
)

# Upgrade only. Never silently replace signing identity or omit a baked token.
[[ -s debug.keystore ]] || { echo "Restore the previous signing keystore locally first."; exit 1; }
case "${SHARE:-0}" in
  0) [[ -s token.txt ]] || { echo "Restore original token.txt locally. For an existing device-only build use SHARE=1."; exit 1; } ;;
  1) ;;
  *) echo "Invalid SHARE"; exit 1 ;;
esac
rm -rf build && mkdir -p build/compiled build/classes build/deps build/apkroot
CP="$AJAR"
for d in "${DEPS[@]}"; do
  f="deps/$d"
  [ -f "$f" ] || { echo "missing dep $f"; exit 1; }
  if [[ "$d" == *.aar ]]; then
    mkdir -p "build/deps/${d%.aar}"
    (cd "build/deps/${d%.aar}" && unzip -oq "../../../$f" classes.jar 'assets/*' 'jni/arm64-v8a/*' 2>/dev/null || true)
    CP="$CP:build/deps/${d%.aar}/classes.jar"
    # stage assets + native libs into apk root
    if [ -d "build/deps/${d%.aar}/assets" ]; then
      mkdir -p build/apkroot/assets
      cp -r "build/deps/${d%.aar}/assets/." build/apkroot/assets/
    fi
    if [ -d "build/deps/${d%.aar}/jni" ]; then
      mkdir -p build/apkroot/lib
      cp -r "build/deps/${d%.aar}/jni/arm64-v8a" build/apkroot/lib/ 2>/dev/null || true
    fi
  else
    CP="$CP:$f"
  fi
done

$BT/aapt2 compile --dir res -o build/compiled.zip
$BT/aapt2 link -o build/unsigned.apk -I $AJAR --manifest AndroidManifest.xml \
  --min-sdk-version 30 --target-sdk-version 36 --version-code 126 --version-name 10.115 \
  build/compiled.zip
# Token injection: default user build bakes token.txt; SHARE=1 leaves empty
# so the shareable APK contains no shared secret (per-device token instead).
mkdir -p build/gensrc/com/muse/reflex
if [ "${SHARE:-0}" = "1" ] || [ ! -f token.txt ]; then BAKED=""; else BAKED=$(cat token.txt); fi
printf 'package com.muse.reflex;\npublic class Token { public static final String VALUE = "%s"; }\n' "$BAKED" > build/gensrc/com/muse/reflex/Token.java
find src -name '*.java' ! -name 'Token.java' > build/sources.txt
echo build/gensrc/com/muse/reflex/Token.java >> build/sources.txt
$JAVA_HOME/bin/javac -encoding UTF-8 -source 17 -target 17 -cp "$CP" -d build/classes @build/sources.txt
# dex app classes + all dep jars (d8 handles multidex if needed)
DEX_INPUTS=(build/classes/com/muse/reflex/*.class)
for d in "${DEPS[@]}"; do
  if [[ "$d" == *.aar ]]; then DEX_INPUTS+=("build/deps/${d%.aar}/classes.jar");
  else DEX_INPUTS+=("deps/$d"); fi
done
$BT/d8 --lib $AJAR --min-api 30 --output build "${DEX_INPUTS[@]}"
cd build && zip -q unsigned.apk classes*.dex && cd ..
if [ -d assets ]; then mkdir -p build/apkroot/assets; cp -r assets/. build/apkroot/assets/; fi
if [ -d build/apkroot/assets ] || [ -d build/apkroot/lib ]; then
  (cd build/apkroot && zip -qr ../unsigned.apk assets lib 2>/dev/null || true)
fi
$BT/zipalign -f 4 build/unsigned.apk build/aligned.apk
$BT/apksigner sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out reflex-helper.apk build/aligned.apk
$BT/apksigner verify --print-certs reflex-helper.apk | head -3
ls -l reflex-helper.apk && sha256sum reflex-helper.apk
