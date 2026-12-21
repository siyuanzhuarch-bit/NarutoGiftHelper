#!/usr/bin/env bash
# Builds and signs the APK without Gradle (the same proven pipeline as 替身计时器):
# aapt2 → ecj → d8 → zipalign → apksigner. Needs ANDROID_SDK_ROOT with android-35 and build-tools 35.0.0.
set -euo pipefail
project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
workspace_dir="$(dirname "$project_dir")"
sdk_dir="${ANDROID_SDK_ROOT:?Set ANDROID_SDK_ROOT}"
ecj="$workspace_dir/tools/dependencies/ecj-3.40.0.jar"
key_path="${GIFT_KEYSTORE:-$workspace_dir/.build-tools/gift.jks}"
version="$(grep -o 'android:versionName="[^"]*"' "$project_dir/AndroidManifest.xml" | cut -d'"' -f2)"
android_jar="$sdk_dir/platforms/android-35/android.jar"
build_tools="$sdk_dir/build-tools/35.0.0"
build_dir="$workspace_dir/.build-tools/apk"
out_dir="${GIFT_OUT:-$workspace_dir/deliverables}"
rules_file="${GIFT_RULES:-$workspace_dir/rules/rules.json}"
manifest="$project_dir/AndroidManifest.xml"

ocr_dir="$workspace_dir/.build-tools/ocr"
abis="${GIFT_ABIS:-arm64-v8a}"   # the test build adds x86_64 for the emulator

python3 "$workspace_dir/tools/check-rules.py" "$rules_file"
bash "$workspace_dir/tools/prepare-ocr.sh"

rm -rf "$build_dir"
mkdir -p "$build_dir/"{classes,gen,dex,assets/ocr,assets/licenses} "$out_dir"
cp "$rules_file" "$build_dir/assets/rules.json"
cp "$ocr_dir/det.onnx" "$ocr_dir/rec.onnx" "$workspace_dir/tools/ocr/labels.txt" "$build_dir/assets/ocr/"
cp "$workspace_dir"/tools/ocr/licenses/* "$build_dir/assets/licenses/"
for abi in $abis; do
    mkdir -p "$build_dir/lib/$abi"
    cp "$ocr_dir/jni/$abi/"*.so "$build_dir/lib/$abi/"
done
if [[ "${GIFT_DEBUGGABLE:-0}" == 1 ]]; then
    # test build only: lets the emulator test read the app's files with run-as
    sed 's/<application /<application android:debuggable="true" /' "$manifest" > "$build_dir/AndroidManifest.xml"
    manifest="$build_dir/AndroidManifest.xml"
fi

"$build_tools/aapt2" compile --dir "$project_dir/res" -o "$build_dir/resources.zip"
"$build_tools/aapt2" link -I "$android_jar" --manifest "$manifest" \
    -A "$build_dir/assets" --java "$build_dir/gen" -o "$build_dir/unsigned.apk" "$build_dir/resources.zip"
mapfile -t sources < <(find "$project_dir/src" "$build_dir/gen" -name '*.java' | sort)
java -jar "$ecj" -source 8 -target 8 -encoding UTF-8 -proc:none \
    -bootclasspath "$android_jar:$build_tools/core-lambda-stubs.jar" -classpath "$ocr_dir/onnxruntime-android.jar" \
    -nowarn -d "$build_dir/classes" "${sources[@]}"
mapfile -t class_files < <(find "$build_dir/classes" -name '*.class' | sort)
"$build_tools/d8" --release --lib "$android_jar" --min-api 26 --output "$build_dir/dex" "${class_files[@]}" \
    "$ocr_dir/onnxruntime-android.jar"
zip -q -j "$build_dir/unsigned.apk" "$build_dir/dex/classes.dex"
(cd "$build_dir" && zip -q -r unsigned.apk lib)
"$build_tools/zipalign" -f -p 4 "$build_dir/unsigned.apk" "$build_dir/aligned.apk"

if [[ ! -f "$key_path" ]]; then
    mkdir -p "$(dirname "$key_path")"
    keytool -genkeypair -keystore "$key_path" -storepass android -keypass android \
        -alias giftclaim -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Naruto Gift Helper' >/dev/null
    echo "Created a new signing key at $key_path"
fi
# Works with any single-key keystore (password android), e.g. the 替身计时器 review key.
alias_name="$(keytool -list -keystore "$key_path" -storepass android 2>/dev/null | grep -i 'PrivateKeyEntry' | head -1 | cut -d, -f1)"
"$build_tools/apksigner" sign --ks "$key_path" --ks-key-alias "$alias_name" \
    --ks-pass pass:android --key-pass pass:android --out "$build_dir/signed.apk" "$build_dir/aligned.apk"
"$build_tools/apksigner" verify --verbose --print-certs "$build_dir/signed.apk" | grep -E "Verified using|certificate SHA-256"
cp "$build_dir/signed.apk" "$out_dir/NarutoGiftHelper.apk"
cp "$build_dir/signed.apk" "$out_dir/NarutoGiftHelper-$version.apk"
echo "Built $version"
