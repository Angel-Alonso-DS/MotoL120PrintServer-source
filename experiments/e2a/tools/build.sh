#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?}" "${E2_SIGN_KEY_PASSWORD:?}"
: "${E2A_WORK:?Set E2A_WORK to a new temporary build directory}"
: "${ANDROID_SDK:?Set Android SDK root}"
: "${KOTLIN_HOME:?Set Kotlin compiler root}"
: "${JAVA_HOME:?Set JDK root}"
: "${NIX_LD:?Set NixOS dynamic linker}"
: "${NIX_LD_LIBRARY_PATH:?Set host zlib path}"
export JAVA_HOME NIX_LD NIX_LD_LIBRARY_PATH
export PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
tools="$ANDROID_SDK/build-tools/36.0.0"
androidjar="$ANDROID_SDK/platforms/android-36.1/android.jar"
mkdir "$E2A_WORK"
mkdir "$E2A_WORK/classes" "$E2A_WORK/dex"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$androidjar" -d "$E2A_WORK/classes" "$project/app/src/main/kotlin/org/motoprint/e2a/"*.kt
jar cf "$E2A_WORK/classes.jar" -C "$E2A_WORK/classes" .
bash "$ANDROID_SDK/build-tools/37.0.0/d8" --min-api 24 --lib "$androidjar" --output "$E2A_WORK/dex" "$E2A_WORK/classes.jar" "$KOTLIN_HOME/lib/kotlin-stdlib.jar"
"$tools/aapt2" link -I "$androidjar" --manifest "$project/app/src/main/AndroidManifest.xml" --min-sdk-version 24 --target-sdk-version 28 -o "$E2A_WORK/base.apk"
python3 - "$E2A_WORK" <<'PY'
import pathlib, sys, zipfile
w = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(w / 'base.apk', 'a') as z:
    for p in sorted((w / 'dex').glob('*.dex')): z.write(p, p.name)
PY
"$tools/zipalign" -f 4 "$E2A_WORK/base.apk" "$E2A_WORK/aligned.apk"
keytool -genkeypair -keystore "$E2A_WORK/e2a-test.keystore" -storepass:env E2_SIGN_STORE_PASSWORD -keypass:env E2_SIGN_KEY_PASSWORD -alias e2a -dname 'CN=E2A local diagnostic' -keyalg RSA -keysize 2048 -validity 30 -noprompt >/dev/null 2>&1
bash "$tools/apksigner" sign --ks "$E2A_WORK/e2a-test.keystore" --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$E2A_WORK/e2a-debug.apk" "$E2A_WORK/aligned.apk"
bash "$tools/apksigner" verify --verbose "$E2A_WORK/e2a-debug.apk"
"$tools/aapt" dump permissions "$E2A_WORK/e2a-debug.apk"
sha256sum "$E2A_WORK/e2a-debug.apk"
