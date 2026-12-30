#!/bin/sh
# Tests which films the page shows, then builds nonstop-home.apk.
# Needs a JDK (17 or newer) and the Android SDK with platform 34 and build tools 34.0.0:
#   ANDROID_HOME=/path/to/sdk ./build.sh
set -eu
cd "$(dirname "$0")"
android=$ANDROID_HOME/platforms/android-34/android.jar
tools=$ANDROID_HOME/build-tools/34.0.0
key=../tv_app/signing.ks # the same one as for Nonstop

rm -rf build
mkdir -p build/test build/java build/classes build/assets

javac -d build/test src/app/nonstop/home/Film.java test/app/nonstop/home/*.java
java -cp build/test app.nonstop.home.FilmTest

"$tools/aapt2" compile --dir res -o build/res.zip
"$tools/aapt2" link -o build/app.apk --manifest AndroidManifest.xml -I "$android" --java build/java build/res.zip
javac -Xlint:all,-options -source 11 -target 11 -cp "$android" -d build/classes \
    src/app/nonstop/home/*.java build/java/app/nonstop/home/R.java
"$tools/d8" --release --min-api 29 --lib "$android" --output build $(find build/classes -name '*.class')
cp LICENSE-fonts.txt build/assets
(cd build && zip -q app.apk classes.dex assets/*)
"$tools/zipalign" -f 4 build/app.apk nonstop-home.apk

# The TV only accepts an update that is signed with the same key, so this file is kept.
if [ ! -f "$key" ]; then
    keytool -genkeypair -keystore "$key" -storepass android -alias fastads \
        -dname "CN=Nonstop" -keyalg RSA -keysize 2048 -validity 10000
fi
"$tools/apksigner" sign --ks "$key" --ks-pass pass:android nonstop-home.apk
rm -f nonstop-home.apk.idsig
echo "Built $(pwd)/nonstop-home.apk"
