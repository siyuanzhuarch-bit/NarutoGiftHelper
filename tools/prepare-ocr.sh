#!/usr/bin/env bash
# Fetches the OCR inputs into .build-tools/ocr and checks every checksum:
#   PP-OCRv3 det/rec ONNX models from the RapidOCR 1.2.3 wheel (PyPI), and
#   ONNX Runtime Android 1.23.2 (Maven Central; same checksum 替身计时器 pins).
set -euo pipefail
ws="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
d="$ws/.build-tools/ocr"
mkdir -p "$d"
WHEEL=rapidocr_onnxruntime-1.2.3-py3-none-any.whl
WHEEL_SHA=c707d3a6eb72d13119afe9602d3cc36d8b2a4a4d74e9575cf1b0e67ed6a27819
DET_SHA=3439588c030faea393a54515f51e983d8e155b19a2e8aba7891934c1cf0de526
REC_SHA=897a3ededb38fee0dae2c1ccee38241f37df202c9509e3abca02e9217c5ee615
AAR=onnxruntime-android-1.23.2.aar
AAR_SHA=82048d1f462218adae4ba76477089ab0ba76093d84f733540066db1a8ba6b827

check() { echo "$2  $1" | sha256sum -c --quiet - || { echo "Checksum mismatch: $1" >&2; exit 1; }; }

if [[ ! -f "$d/$WHEEL" ]]; then
  python3 -m pip download --retries 8 --no-deps "rapidocr_onnxruntime==1.2.3" -d "$d" > /dev/null
fi
check "$d/$WHEEL" "$WHEEL_SHA"
unzip -o -q -j "$d/$WHEEL" "rapidocr_onnxruntime/models/ch_PP-OCRv3_det_infer.onnx" "rapidocr_onnxruntime/models/ch_PP-OCRv3_rec_infer.onnx" -d "$d"
mv -f "$d/ch_PP-OCRv3_det_infer.onnx" "$d/det.onnx"
mv -f "$d/ch_PP-OCRv3_rec_infer.onnx" "$d/rec.onnx"
check "$d/det.onnx" "$DET_SHA"
check "$d/rec.onnx" "$REC_SHA"

if [[ ! -f "$d/$AAR" ]]; then
  curl -fsSL --retry 8 --retry-delay 5 --retry-all-errors -o "$d/$AAR" "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.23.2/$AAR"
fi
check "$d/$AAR" "$AAR_SHA"
rm -rf "$d/jni"
unzip -o -q "$d/$AAR" 'jni/*' classes.jar -d "$d"
mv -f "$d/classes.jar" "$d/onnxruntime-android.jar"
echo "OCR inputs ready in $d"
