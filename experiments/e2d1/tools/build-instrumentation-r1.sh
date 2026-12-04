#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?}" "${E2_SIGN_KEY_PASSWORD:?}"
: "${E2D1_WORK:?}" "${E2D1_TEST_WORK:?}" "${ANDROID_SDK:?}" "${JAVA_HOME:?}" "${NIX_LD:?}" "${NIX_LD_LIBRARY_PATH:?}"
export JAVA_HOME NIX_LD NIX_LD_LIBRARY_PATH PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
androidjar="$ANDROID_SDK/platforms/android-36.1/android.jar"
buildtools="$ANDROID_SDK/build-tools/36.0.0"
mkdir "$E2D1_TEST_WORK" "$E2D1_TEST_WORK/classes" "$E2D1_TEST_WORK/dex"
javac --release 8 -classpath "$androidjar" -d "$E2D1_TEST_WORK/classes" "$project/androidTest-r1/src/org/motoprint/e2d1/test/LifecycleInstrumentation.java"
jar cf "$E2D1_TEST_WORK/classes.jar" -C "$E2D1_TEST_WORK/classes" .
bash "$ANDROID_SDK/build-tools/37.0.0/d8" --min-api 24 --lib "$androidjar" --output "$E2D1_TEST_WORK/dex" "$E2D1_TEST_WORK/classes.jar"
"$buildtools/aapt2" link -I "$androidjar" --manifest "$project/androidTest/AndroidManifest.xml" --min-sdk-version 24 --target-sdk-version 28 -o "$E2D1_TEST_WORK/base.apk"
python3 - "$E2D1_TEST_WORK" <<'PY'
import pathlib, sys, zipfile
w = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(w / 'base.apk', 'a') as z:
    for p in sorted((w / 'dex').glob('*.dex')): z.write(p, p.name)
PY
"$buildtools/zipalign" -f 4 "$E2D1_TEST_WORK/base.apk" "$E2D1_TEST_WORK/aligned.apk"
bash "$buildtools/apksigner" sign --ks "$E2D1_WORK/test.keystore" --ks-key-alias e2d1 --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$E2D1_TEST_WORK/e2d1-test-r1.apk" "$E2D1_TEST_WORK/aligned.apk"
bash "$buildtools/apksigner" verify --verbose --print-certs "$E2D1_TEST_WORK/e2d1-test-r1.apk"
sha256sum "$E2D1_TEST_WORK/e2d1-test-r1.apk"
