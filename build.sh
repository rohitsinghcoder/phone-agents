#!/data/data/com.termux/files/usr/bin/bash
set -eu
cd "$(dirname "$0")"
sdk="$HOME/android-sdk"
jar="$sdk/platforms/android-36/android.jar"
tools="$sdk/build-tools/36.0.0"
out="$(mktemp -d "$PWD/build.XXXXXXXX")"
trap 'python -c "import sys,shutil; shutil.rmtree(sys.argv[1])" "$out"' EXIT
aapt2 compile --dir res -o "$out/res.zip"
aapt2 link -o "$out/base.apk" --manifest AndroidManifest.xml -I "$jar" "$out/res.zip"
javac --release 11 -classpath "$jar" -d "$out/classes" *.java
java -Xmx512m -cp "$tools/lib/d8.jar" com.android.tools.r8.D8 --lib "$jar" --min-api 29 --output "$out" "$out"/classes/dev/rohit/phoneagents/*.class
(cd "$out" && zip -q -0 base.apk classes.dex)
java -jar "$tools/lib/apksigner.jar" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out PhoneAgents.apk "$out/base.apk"
java -jar "$tools/lib/apksigner.jar" verify PhoneAgents.apk
