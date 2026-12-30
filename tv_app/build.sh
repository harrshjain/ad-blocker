#!/bin/sh
# Tests the ad timing against a simulated Hotstar, and what happens to the other apps' packets and
# connections, then builds nonstop.apk.
# Needs a JDK (17 or newer) and the Android SDK with platform 34 and build tools 34.0.0:
#   ANDROID_HOME=/path/to/sdk ./build.sh
# The first time, it downloads the libraries in libs.txt: Google's media3, and what that needs.
set -eu
cd "$(dirname "$0")"
android=$ANDROID_HOME/platforms/android-34/android.jar
tools=$ANDROID_HOME/build-tools/34.0.0

rm -rf build
mkdir -p build/test build/java build/classes build/libs libs

javac -cp "$android" -d build/test src/app/fastads/AdLogic.java src/app/fastads/Packets.java \
    src/app/fastads/PrimeLogic.java src/app/fastads/Relay.java test/app/fastads/*.java
java -cp build/test app.fastads.Simulation
java -cp build/test app.fastads.PrimeTest

while read -r checksum path; do
    file=${path##*/}
    case $path in
        androidx/* | com/android/*) server=https://dl.google.com/android/maven2 ;;
        *) server=https://repo1.maven.org/maven2 ;;
    esac
    if [ ! -f "libs/$file" ]; then
        curl -fsS -o "libs/$file.part" "$server/$path"
        mv "libs/$file.part" "libs/$file"
    fi
    echo "$checksum  libs/$file" | shasum -a 256 -c - > /dev/null
    lib=build/libs/${file%.*}
    case $file in
        r8-*) d8=libs/$file ;; # a tool, not a part of the app
        *.jar) cp "libs/$file" "$lib.jar" ;;
        *.aar)
            unzip -q "libs/$file" -d "$lib"
            mv "$lib/classes.jar" "$lib.jar"
            if [ -d "$lib/res" ]; then
                "$tools/aapt2" compile --dir "$lib/res" -o "$lib.zip"
            fi ;;
    esac
done < libs.txt

"$tools/aapt2" compile --dir res -o build/res.zip
"$tools/aapt2" link -o build/app.apk --manifest AndroidManifest.xml -I "$android" \
    --java build/java --extra-packages androidx.media3.session \
    --auto-add-overlay $(printf -- '-R %s ' build/libs/*.zip) build/res.zip
javac -Xlint:-options -source 11 -target 11 -cp "$android:build/libs/*" -d build/classes \
    src/app/fastads/*.java $(find build/java -name R.java)
# Don't let R8 shrink this. It leaves out classes that Hotstar's player sends by name, such as the one
# for encrypted movies, and then the app can't connect to it. The SDK's own d8 is too old for media3.
java -cp "$d8" com.android.tools.r8.D8 --release --min-api 29 --lib "$android" --output build \
    $(find build/classes -name '*.class') build/libs/*.jar
mkdir build/assets
cp LICENSE-libraries.txt build/assets
(cd build && zip -q app.apk classes*.dex assets/*)
"$tools/zipalign" -f 4 build/app.apk nonstop.apk

# The TV only accepts an update that is signed with the same key, so this file is kept.
if [ ! -f signing.ks ]; then
    keytool -genkeypair -keystore signing.ks -storepass android -alias fastads \
        -dname "CN=Nonstop" -keyalg RSA -keysize 2048 -validity 10000
fi
"$tools/apksigner" sign --ks signing.ks --ks-pass pass:android nonstop.apk
rm -f nonstop.apk.idsig
echo "Built $(pwd)/nonstop.apk"
