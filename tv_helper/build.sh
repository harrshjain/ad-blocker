#!/bin/sh
# Rebuilds tv-test.jar after a change to TvTest.java.
# Needs a JDK, and the Android SDK for these two files:
#   ANDROID_JAR=.../platforms/android-34/android.jar  D8_JAR=.../build-tools/34.0.0/lib/d8.jar  ./build.sh
set -eu
cd "$(dirname "$0")"
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
javac -source 11 -target 11 -cp "$ANDROID_JAR" -d "$classes" TvTest.java
java -cp "$D8_JAR" com.android.tools.r8.D8 --release --min-api 24 --lib "$ANDROID_JAR" \
    --output tv-test.jar "$classes"/*.class
