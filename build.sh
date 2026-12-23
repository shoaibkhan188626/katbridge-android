#!/bin/bash
# Manual build (no Gradle): aapt2 + javac + d8 + zipalign + apksigner
set -e
cd "$(dirname "$0")"
export JAVA_HOME="$PWD/toolchain/jdk17"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$PWD/toolchain/sdk/build-tools/34.0.0"
AJAR="$PWD/toolchain/sdk/platforms/android-34/android.jar"
rm -rf build && mkdir -p build/compiled build/classes build/dex
"$BT/aapt2" compile --dir app/src/main/res -o build/compiled/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$AJAR" --manifest app/src/main/AndroidManifest.xml build/compiled/res.zip
find app/src/main/java -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 17 -target 17 -cp "$AJAR" -d build/classes @build/sources.txt
"$BT/d8" --lib "$AJAR" --min-api 26 --output build/dex $(find build/classes -name '*.class')
cd build/dex && zip -q ../unsigned.apk classes.dex && cd ../..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=KatBridge Debug,O=Kat,C=IN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out ../your_files/kat-bridge-android.apk build/aligned.apk
"$BT/apksigner" verify ../your_files/kat-bridge-android.apk && echo SIGN_OK
ls -lh ../your_files/kat-bridge-android.apk
