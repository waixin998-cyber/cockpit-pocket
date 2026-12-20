#!/bin/bash
set -eu
cd "$(dirname "$0")"
SDK=${SDK:-/tmp/pocket-android34.jar}
D8=${D8:-/opt/android-bt34/android-14/lib/d8.jar}
mkdir -p out/classes
rm -f out/classes/io/cockpit/pocket/*.class
cp ../src-tauri/icons/128x128.png res/drawable/icon.png
aapt package -f -M AndroidManifest.xml -S res -I "$SDK" -F out/base.apk
javac -encoding UTF-8 --release 8 -classpath "$SDK" -d out/classes *.java
java -cp "$D8" com.android.tools.r8.D8 --min-api 23 --lib "$SDK" --output out out/classes/io/cockpit/pocket/*.class
cd out
aapt add base.apk classes.dex
zipalign -f 4 base.apk aligned.apk
if [ ! -f local.jks ]; then umask 077; keytool -genkeypair -keystore local.jks -storepass changeit -keypass changeit -alias pocket -dname CN=CockpitPocket -keyalg RSA -validity 10000; fi
apksigner sign --ks local.jks --ks-pass pass:changeit --out CockpitPocket.apk aligned.apk
apksigner verify --verbose CockpitPocket.apk
