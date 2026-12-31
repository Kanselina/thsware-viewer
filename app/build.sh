#!/bin/bash
set -e
cd "$(dirname "$0")"
TOOLS="${TOOLS:-$HOME/android-tools}" # JDK17 + SDK 目录，见 README 构建方法
export JAVA_HOME="$TOOLS/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$TOOLS/sdk/build-tools/34.0.0"
AJAR="$TOOLS/sdk/platforms/android-34/android.jar"
rm -rf build && mkdir -p build/classes build/dex
javac -encoding UTF-8 -source 17 -target 17 -classpath "$AJAR:libs/jackcess-4.0.8.jar:libs/commons-lang3-3.12.0.jar:libs/commons-logging-1.2.jar" \
  -d build/classes src/com/kan/thswareviewer/*.java
"$BT/d8" --lib "$AJAR" --min-api 26 --output build/dex \
  build/classes/com/kan/thswareviewer/*.class \
  libs/jackcess-4.0.8.jar libs/commons-lang3-3.12.0.jar libs/commons-logging-1.2.jar
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$AJAR" --manifest AndroidManifest.xml build/res.zip \
  --min-sdk-version 26 --target-sdk-version 34 --version-code 19 --version-name 1.9 -A assets
cd build/dex && zip -q ../unsigned.apk classes*.dex && cd ../..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -alias debug -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass android -keypass android -dname "CN=THSware Viewer Debug,O=Kan,C=CN"
fi
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out thsware-viewer-v1.9.apk build/aligned.apk
echo BUILD_OK; ls -lh thsware-viewer-v1.9.apk
