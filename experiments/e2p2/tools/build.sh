#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set +x
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?Se requiere E2_SIGN_STORE_PASSWORD exportada}" "${E2_SIGN_KEY_PASSWORD:?Se requiere E2_SIGN_KEY_PASSWORD exportada}"
: "${BUILD_DIR:?Choose a new directory}" "${ANDROID_SDK:?Set SDK root}" "${JAVA_HOME:?Set JDK root}" "${NIX_LD:?Set host loader}" "${NIX_LD_LIBRARY_PATH:?Set host libraries}"
export JAVA_HOME NIX_LD NIX_LD_LIBRARY_PATH PATH="$JAVA_HOME/bin:$PATH"
root=$(cd "$(dirname "$0")/.." && pwd)
bt="$ANDROID_SDK/build-tools/36.0.0"
jar="$ANDROID_SDK/platforms/android-36.1/android.jar"
mkdir "$BUILD_DIR" "$BUILD_DIR/classes" "$BUILD_DIR/dex"
"$JAVA_HOME/bin/javac" --release 8 -classpath "$jar" -d "$BUILD_DIR/classes" "$root/app/src/org/motoprint/e2p2/"*.java
"$JAVA_HOME/bin/jar" cf "$BUILD_DIR/classes.jar" -C "$BUILD_DIR/classes" .
bash "$ANDROID_SDK/build-tools/37.0.0/d8" --min-api 24 --lib "$jar" --output "$BUILD_DIR/dex" "$BUILD_DIR/classes.jar"
"$bt/aapt2" link -I "$jar" --manifest "$root/app/AndroidManifest.xml" -o "$BUILD_DIR/base.apk"
python3 - "$BUILD_DIR" <<'PY'
import pathlib,sys,zipfile
p=pathlib.Path(sys.argv[1])
with zipfile.ZipFile(p/'base.apk','a') as z:
    for dex in sorted((p/'dex').glob('*.dex')): z.write(dex,dex.name)
PY
"$bt/zipalign" -f 4 "$BUILD_DIR/base.apk" "$BUILD_DIR/aligned.apk"
keytool -genkeypair -keystore "$BUILD_DIR/local.keystore" -storepass:env E2_SIGN_STORE_PASSWORD -keypass:env E2_SIGN_KEY_PASSWORD -alias diagnostic -dname 'CN=E2P2 local diagnostic' -keyalg RSA -keysize 2048 -validity 30 -noprompt >/dev/null 2>&1
bash "$bt/apksigner" sign --ks "$BUILD_DIR/local.keystore" --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$BUILD_DIR/e2p2-diagnostic.apk" "$BUILD_DIR/aligned.apk"
bash "$bt/apksigner" verify --verbose --print-certs "$BUILD_DIR/e2p2-diagnostic.apk"
