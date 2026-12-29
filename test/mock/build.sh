#!/usr/bin/env bash
# Builds the fake gift app and the fake desktop used by the emulator test (throwaway key).
set -euo pipefail
ws="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
sdk="${ANDROID_SDK_ROOT:?}"
bt="$sdk/build-tools/35.0.0"; jar="$sdk/platforms/android-35/android.jar"
out="${1:-$ws/deliverables-test}"
build() {   # source folder, apk name
here="$ws/test/$1"; b="$ws/.build-tools/$1"
rm -rf "$b"; mkdir -p "$b/classes" "$b/dex" "$out"
"$bt/aapt2" link -I "$jar" --manifest "$here/AndroidManifest.xml" -o "$b/unsigned.apk"
java -jar "$ws/tools/dependencies/ecj-3.40.0.jar" -source 8 -target 8 -encoding UTF-8 -proc:none \
    -bootclasspath "$jar:$bt/core-lambda-stubs.jar" -nowarn -d "$b/classes" $(find "$here/src" -name '*.java')
"$bt/d8" --release --lib "$jar" --min-api 26 --output "$b/dex" $(find "$b/classes" -name '*.class')
zip -q -j "$b/unsigned.apk" "$b/dex/classes.dex"
"$bt/zipalign" -f -p 4 "$b/unsigned.apk" "$b/aligned.apk"
key="$ws/.build-tools/test.jks"
[[ -f "$key" ]] || keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias test \
    -keyalg RSA -keysize 2048 -validity 1000 -dname 'CN=test' >/dev/null
"$bt/apksigner" sign --ks "$key" --ks-key-alias test --ks-pass pass:android --key-pass pass:android \
    --out "$out/$2.apk" "$b/aligned.apk"
echo "Built $out/$2.apk"
}
build mock GiftMock
build mock-home GiftHome
