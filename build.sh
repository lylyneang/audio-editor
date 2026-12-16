#!/bin/bash
set -e
export JAVA_HOME=$HOME/Android/jdk-11
export PATH=$JAVA_HOME/bin:$PATH
BT=$HOME/Android/Sdk/build-tools/34.0.0
AJAR=$HOME/Android/Sdk/platforms/android-34/android.jar
ROOT=$(cd "$(dirname "$0")" && pwd)
BUILD=$ROOT/build
OUT=$ROOT/AudioEditor-v1.12-code13-YYYYMMDD.apk
rm -rf $BUILD && mkdir -p $BUILD/classes $BUILD/dex $BUILD/res-compiled

# Resources
$BT/aapt2 compile --dir $ROOT/res -o $BUILD/res-compiled/res.zip
$BT/aapt2 link -o $BUILD/unsigned.apk \
  -I $AJAR \
  --manifest $ROOT/AndroidManifest.xml \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code 13 --version-name 1.12 \
  $BUILD/res-compiled/res.zip

# Java
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath $AJAR -d $BUILD/classes \
  $ROOT/src/com/lyly/audioeditor/*.java

# Dex
$BT/d8 --min-api 24 --lib $AJAR --output $BUILD/dex \
  $(find $BUILD/classes -name '*.class')

# Add dex to APK
cd $BUILD/dex && zip -q $BUILD/unsigned.apk classes.dex && cd $ROOT
# Native LAME MP3 encoder (arm64)
mkdir -p $BUILD/lib/arm64-v8a
cp $ROOT/native/lib/arm64-v8a/libmp3enc.so $BUILD/lib/arm64-v8a/
cd $BUILD && zip -q $BUILD/unsigned.apk lib/arm64-v8a/libmp3enc.so && cd $ROOT

# Align + sign. Keystore is NOT included in the handoff package.
# Set KEYSTORE / KEYSTORE_PASS / KEY_PASS (and KEY_ALIAS if needed)
# to your own signing key. See HANDOFF.md section 3: a different
# signing key cannot install over the owner's v1.11, and the cert
# hash in Security.java must be updated to match the key used.
$BT/zipalign -f -p 4 $BUILD/unsigned.apk $BUILD/aligned.apk
: "${KEYSTORE:?set KEYSTORE to your keystore path}"
: "${KEYSTORE_PASS:?set KEYSTORE_PASS}"
: "${KEY_PASS:?set KEY_PASS}"
$BT/apksigner sign --ks "$KEYSTORE" --ks-pass "pass:$KEYSTORE_PASS" \
  --key-pass "pass:$KEY_PASS" --out $OUT $BUILD/aligned.apk
echo BUILD_OK $OUT
