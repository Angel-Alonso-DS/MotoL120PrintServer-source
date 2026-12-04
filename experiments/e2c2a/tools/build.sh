#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?}" "${E2_SIGN_KEY_PASSWORD:?}"
: "${E2C2A_WORK:?}" "${ANDROID_SDK:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${NIX_LD:?}" "${NIX_LD_LIBRARY_PATH:?}"
export JAVA_HOME NIX_LD NIX_LD_LIBRARY_PATH PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd); shared=$(cd "$project/../e2c1" && pwd)
tools="$ANDROID_SDK/build-tools/36.0.0"; androidjar="$ANDROID_SDK/platforms/android-36.1/android.jar"
mkdir "$E2C2A_WORK" "$E2C2A_WORK/classes" "$E2C2A_WORK/dex" "$E2C2A_WORK/physical"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$androidjar" -d "$E2C2A_WORK/classes" "$project/diagnostic/src/org/motoprint/e2c2a/"*.kt
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$androidjar" -d "$E2C2A_WORK/physical" "$shared/common/src/org/motoprint/e2c1/"*.kt "$project/bridge/src/org/motoprint/e2c2a/"*.kt "$project/physical/src/org/motoprint/e2c2a/"*.kt
jar cf "$E2C2A_WORK/classes.jar" -C "$E2C2A_WORK/classes" .
bash "$ANDROID_SDK/build-tools/37.0.0/d8" --min-api 24 --lib "$androidjar" --output "$E2C2A_WORK/dex" "$E2C2A_WORK/classes.jar" "$KOTLIN_HOME/lib/kotlin-stdlib.jar"
"$tools/aapt2" link -I "$androidjar" --manifest "$project/diagnostic/AndroidManifest.xml" --min-sdk-version 24 --target-sdk-version 28 -o "$E2C2A_WORK/base.apk"
python3 - "$E2C2A_WORK" <<'PY'
import pathlib, sys, zipfile
w=pathlib.Path(sys.argv[1])
with zipfile.ZipFile(w/'base.apk', 'a') as z:
    for p in sorted((w/'dex').glob('*.dex')): z.write(p,p.name)
PY
"$tools/zipalign" -f 4 "$E2C2A_WORK/base.apk" "$E2C2A_WORK/aligned.apk"
keytool -genkeypair -keystore "$E2C2A_WORK/test.keystore" -storepass:env E2_SIGN_STORE_PASSWORD -keypass:env E2_SIGN_KEY_PASSWORD -alias e2c2a -dname 'CN=E2C2A diagnostic' -keyalg RSA -keysize 2048 -validity 30 -noprompt >/dev/null 2>&1
bash "$tools/apksigner" sign --ks "$E2C2A_WORK/test.keystore" --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$E2C2A_WORK/e2c2a-debug.apk" "$E2C2A_WORK/aligned.apk"
bash "$tools/apksigner" verify --verbose "$E2C2A_WORK/e2c2a-debug.apk"
"$tools/aapt" dump permissions "$E2C2A_WORK/e2c2a-debug.apk"
sha256sum "$E2C2A_WORK/e2c2a-debug.apk"
