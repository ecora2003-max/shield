#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
: "${SDK:?Set ANDROID_SDK_ROOT}"
BT="$SDK/build-tools/${BUILD_TOOLS_VERSION:-35.0.0}"
JAR="$SDK/platforms/android-${COMPILE_SDK:-36}/android.jar"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}"
mkdir -p build/classes build/dex
rm -f build/resources.zip build/base.apk build/unaligned.apk build/aligned.apk build/shield-diagnose.apk
"$BT/aapt2" compile --dir app/src/main/res -o build/resources.zip
"$BT/aapt2" link -I "$JAR" --manifest app/src/main/AndroidManifest.xml -A app/src/main/assets -0 mp4 -o build/base.apk build/resources.zip
"${JAVA}javac" --release 8 -Xlint:deprecation -classpath "$JAR" -d build/classes $(find app/src/main/java -name '*.java' -print)
"$BT/d8" --lib "$JAR" --min-api 23 --output build/dex $(find build/classes -name '*.class' -print)
cp build/base.apk build/unaligned.apk
(cd build/dex; zip -q -0 ../unaligned.apk classes.dex)
"$BT/zipalign" -f 4 build/unaligned.apk build/aligned.apk
KEYSTORE="${SHIELD_KEYSTORE:-$PWD/build/diagnostic-debug.keystore}"
if [ ! -f "$KEYSTORE" ]; then
  "${JAVA}keytool" -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android -alias shield-diagnostic -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Shield Diagnostic Development"
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias shield-diagnostic --ks-pass pass:android --key-pass pass:android --out build/shield-diagnose.apk build/aligned.apk
"$BT/apksigner" verify --verbose --print-certs build/shield-diagnose.apk
"$BT/aapt" dump badging build/shield-diagnose.apk | head -25
sha256sum build/shield-diagnose.apk
