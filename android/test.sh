#!/bin/bash
set -eu
cd "$(dirname "$0")"
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PWD/tools/android-15:$PATH"
b=$(mktemp -d "$PWD/tools/test.XXXXXXXX")
mkdir "$b/classes"
sdk=tools/android-35/android.jar
javac -encoding UTF-8 --release 8 -classpath "$sdk" -d "$b/classes" $(find "${1:-src}" -name '*.java') test/Properties.java
jar cf "$b/code.jar" -C "$b/classes" .
d8 --lib "$sdk" --min-api 26 --output "$b/dex.jar" "$b/code.jar"
adb -s emulator-5584 shell rm -f /data/local/tmp/racso-test.jar
adb -s emulator-5584 push "$b/dex.jar" /data/local/tmp/racso-test.jar
adb -s emulator-5584 shell 'chmod 444 /data/local/tmp/racso-test.jar; CLASSPATH=/data/local/tmp/racso-test.jar app_process / com.racso.player.Properties'
