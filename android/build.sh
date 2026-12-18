#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PWD/tools/android-15:$PATH"
sdk=tools/android-35/android.jar
mkdir -p ../outputs
keydir="$HOME/.local/share/racso-android-signing"
b=$(mktemp -d "$PWD/tools/build.XXXXXXXX")
mkdir "$b/classes"
javac -encoding UTF-8 --release 8 -classpath "$sdk" -d "$b/classes" $(find src -name '*.java')
jar cf "$b/code.jar" -C "$b/classes" .
d8 --lib "$sdk" --min-api 26 --output "$b" "$b/code.jar"
aapt2 compile --dir res -o "$b/res.zip"
aapt2 link -A assets "$b/res.zip" -I "$sdk" --manifest AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 35 --version-code 2 --version-name 1.1.0 -o "$b/raw.apk"
(cd "$b"; zip -q raw.apk classes.dex)
zipalign -f 4 "$b/raw.apk" "$b/aligned.apk"
if [ "${1:-}" = check ]; then exit 0; fi
umask 077
if [ ! -d "$keydir" ]; then
 mkdir "$keydir"
 openssl rand -hex 24 > "$keydir/pass"
 keytool -genkeypair -keystore "$keydir/key.p12" -storepass:file "$keydir/pass" -alias racso -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Racso Player Android"
fi
out=../outputs/Racso-Player-Android-1.1.0.apk
apksigner sign --ks "$keydir/key.p12" --ks-pass "file:$keydir/pass" --out "$out" "$b/aligned.apk"
apksigner verify --verbose "$out"
aapt2 dump badging "$out" | sed -n "1,12p"
shasum -a 256 "$out"
