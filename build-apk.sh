#!/usr/bin/env bash
# Minimal standalone build with a local Android SDK, JDK 17+ and zip.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to the SDK root}"
bt="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/35.0.0}"
android="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-36/android.jar}"
src=app/src/main
out=build/native
rm -rf "$out"
mkdir -p "$out"/{dex,res,classes,gen}
sed 's/<manifest /<manifest package="cn.tongwang.cam" android:versionCode="2" android:versionName="1.1.0" /' "$src/AndroidManifest.xml" >"$out/AndroidManifest.xml"
"$bt/aapt2" compile --dir "$src/res" -o "$out/res"
"$bt/aapt2" link -o "$out/base.apk" -I "$android" --manifest "$out/AndroidManifest.xml" --min-sdk-version 24 --target-sdk-version 36 --java "$out/gen" -A "$src/assets" "$out"/res/*.flat
java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -Xlint:-options -source 8 -target 8 -bootclasspath "$android" -classpath "$bt/core-lambda-stubs.jar" -d "$out/classes" $(find "$out/gen" "$src/java" -name '*.java')
"$bt/d8" --release --min-api 24 --lib "$android" --output "$out/dex" $(find "$out/classes" -name '*.class')
(cd "$out/dex" && zip -q ../base.apk classes.dex)
"$bt/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"
if [ -z "${SIGNING_STORE:-}" ]; then
  echo "Unsigned: $out/aligned.apk. Set SIGNING_STORE, SIGNING_ALIAS and STORE_PASS to sign."
  exit 0
fi
"$bt/apksigner" sign --ks "$SIGNING_STORE" --ks-key-alias "${SIGNING_ALIAS:-tongwang}" --ks-pass env:STORE_PASS --out "$out/TongwangCam-1.1.apk" "$out/aligned.apk"
"$bt/apksigner" verify --verbose "$out/TongwangCam-1.1.apk"
"$bt/zipalign" -c 4 "$out/TongwangCam-1.1.apk"

