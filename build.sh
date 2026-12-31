#!/bin/bash
set -eu
SDK=${SDK:-../tools}
BT=${BT:-$SDK/android-15}
PLATFORM=${PLATFORM:-$SDK/android-35/android.jar}
mkdir -p build
OUT=$(mktemp -d build/work.XXXXXX)
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/app.apk" -I "$PLATFORM" --manifest AndroidManifest.xml "$OUT/res.zip"
java -jar "$SDK/ecj.jar" -proc:none -8 -encoding UTF-8 -warn:-deprecation -bootclasspath "$PLATFORM:$BT/core-lambda-stubs.jar" -d "$OUT/classes" src
"$BT/d8" --min-api 30 --lib "$PLATFORM" --output "$OUT" $(find "$OUT/classes" -name '*.class')
(cd "$OUT" && zip -q -0 app.apk classes.dex)
"$BT/zipalign" -f 4 "$OUT/app.apk" "$OUT/aligned.apk"
KEYDIR=${KEYDIR:-../signing}
if [ ! -f "$KEYDIR/album.p12" ]; then
  mkdir -p -m 700 "$KEYDIR"
  (umask 077; openssl rand -hex 32 > "$KEYDIR/password")
  keytool -genkeypair -keystore "$KEYDIR/album.p12" -alias album -keyalg RSA -keysize 3072 -validity 11000 -startdate "2025/01/01 00:00:00" -dname "CN=Cangguang Album" -storepass:file "$KEYDIR/password"
fi
"$BT/apksigner" sign --ks "$KEYDIR/album.p12" --ks-pass "file:$KEYDIR/password" --out build/Cangguang.apk "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose build/Cangguang.apk
