set -eu
src=$(cd "$(dirname "$0")" && pwd)
sdk="$ANDROID_HOME/platforms/android-36/android.jar"
tools="$ANDROID_HOME/build-tools/37.0.0"
out=$1
mkdir -p "$out"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/classes"
"$tools/aapt2" compile --dir "$src/res" -o "$work/res.zip"
"$tools/aapt2" link -I "$sdk" --manifest "$src/AndroidManifest.xml" "$work/res.zip" -o "$work/unsigned.apk"
javac --release 17 -cp "$sdk" -d "$work/classes" "$src/Stall.java"
"$tools/d8" --lib "$sdk" --min-api 29 --output "$work" "$work/classes/org/vium/stalltts/"*.class
(cd "$work" && zip -q unsigned.apk classes.dex)
"$tools/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out "$out/probe.apk" "$work/unsigned.apk"
