#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?}" "${E2_SIGN_KEY_PASSWORD:?}"
: "${E2D1_WORK:?}" "${ANDROID_SDK:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${NIX_LD:?}" "${NIX_LD_LIBRARY_PATH:?}"
export JAVA_HOME NIX_LD NIX_LD_LIBRARY_PATH PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd); root=$(cd "$project/.." && pwd)
tools="$ANDROID_SDK/build-tools/36.0.0"; androidjar="$ANDROID_SDK/platforms/android-36.1/android.jar"
mkdir "$E2D1_WORK" "$E2D1_WORK/classes" "$E2D1_WORK/dex"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$androidjar" -d "$E2D1_WORK/classes" "$root/e2c1/common/src/org/motoprint/e2c1/"*.kt "$root/e2c1/simulation/src/org/motoprint/e2c1/"*.kt "$root/e2c2c-r1/app/src/org/motoprint/e2c2cr1/OneShot.kt" "$root/e2c2c-r1/app/src/org/motoprint/e2c2cr1/LifecyclePolicy.kt" "$root/e2c2c-r1/app/src/org/motoprint/e2c2cr1/ReportExport.kt" "$project/app/src/org/motoprint/e2d1/"*.kt
jar cf "$E2D1_WORK/classes.jar" -C "$E2D1_WORK/classes" .
bash "$ANDROID_SDK/build-tools/37.0.0/d8" --min-api 24 --lib "$androidjar" --output "$E2D1_WORK/dex" "$E2D1_WORK/classes.jar" "$KOTLIN_HOME/lib/kotlin-stdlib.jar"
"$tools/aapt2" link -I "$androidjar" --manifest "$project/app/AndroidManifest.xml" --min-sdk-version 24 --target-sdk-version 28 -o "$E2D1_WORK/base.apk"
python3 - "$E2D1_WORK" <<'PY'
import pathlib, sys, zipfile
w=pathlib.Path(sys.argv[1])
with zipfile.ZipFile(w/'base.apk', 'a') as z:
    for p in sorted((w/'dex').glob('*.dex')): z.write(p,p.name)
PY
"$tools/zipalign" -f 4 "$E2D1_WORK/base.apk" "$E2D1_WORK/aligned.apk"
keytool -genkeypair -keystore "$E2D1_WORK/test.keystore" -storepass:env E2_SIGN_STORE_PASSWORD -keypass:env E2_SIGN_KEY_PASSWORD -alias e2d1 -dname 'CN=E2D1 simulation' -keyalg RSA -keysize 2048 -validity 30 -noprompt >/dev/null 2>&1
bash "$tools/apksigner" sign --ks "$E2D1_WORK/test.keystore" --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$E2D1_WORK/e2d1-debug.apk" "$E2D1_WORK/aligned.apk"
bash "$tools/apksigner" verify --verbose "$E2D1_WORK/e2d1-debug.apk"
"$tools/aapt" dump permissions "$E2D1_WORK/e2d1-debug.apk"
sha256sum "$E2D1_WORK/e2d1-debug.apk"
