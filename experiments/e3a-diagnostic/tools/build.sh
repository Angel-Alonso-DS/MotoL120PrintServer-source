#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set +x
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?Se requiere E2_SIGN_STORE_PASSWORD exportada}" "${E2_SIGN_KEY_PASSWORD:?Se requiere E2_SIGN_KEY_PASSWORD exportada}"
: "${BUILD_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${ANDROID_SDK:?}" "${NIX_LD:?}" "${NIX_LD_LIBRARY_PATH:?}"
export JAVA_HOME NIX_LD NIX_LD_LIBRARY_PATH PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
persistence="$project/../e2c2c-persistence"
tools="$ANDROID_SDK/build-tools/36.0.0"
androidjar="$ANDROID_SDK/platforms/android-36.1/android.jar"
mkdir "$BUILD_DIR" "$BUILD_DIR/classes" "$BUILD_DIR/dex"
app_sources=()
for source in "$project/src/org/motoprint/e3a/"*.kt; do
    [[ "$source" == */SafeAndroidSqlite.kt ]] || app_sources+=("$source")
done
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$androidjar" -d "$BUILD_DIR/classes" "$persistence/common/src/org/motoprint/persistence/"*.kt "$persistence/android/src/org/motoprint/persistence/AndroidSqlDriver.kt" "${app_sources[@]}"
jar cf "$BUILD_DIR/classes.jar" -C "$BUILD_DIR/classes" .
java -cp "$tools/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 24 --lib "$androidjar" --pg-conf "$project/tools/r8-rules.pro" --output "$BUILD_DIR/dex" "$BUILD_DIR/classes.jar" "$KOTLIN_HOME/lib/kotlin-stdlib.jar"
"$tools/aapt2" link -I "$androidjar" --manifest "$project/AndroidManifest.xml" --min-sdk-version 24 --target-sdk-version 28 -o "$BUILD_DIR/base.apk"
python3 - "$BUILD_DIR" <<'PY'
import pathlib, sys, zipfile
p = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(p / 'base.apk', 'a') as z:
    for dex in sorted((p / 'dex').glob('*.dex')): z.write(dex, dex.name)
PY
"$tools/zipalign" -f 4 "$BUILD_DIR/base.apk" "$BUILD_DIR/aligned.apk"
if [[ -n "${E3A_KEYSTORE:-}" ]]; then
    signing_store="$E3A_KEYSTORE"
else
    signing_store="$BUILD_DIR/test.keystore"
    keytool -genkeypair -keystore "$signing_store" -storepass:env E2_SIGN_STORE_PASSWORD -keypass:env E2_SIGN_KEY_PASSWORD -alias e3a -dname 'CN=E3A diagnostic' -keyalg RSA -keysize 2048 -validity 30 -noprompt >/dev/null 2>&1
fi
bash "$tools/apksigner" sign --ks "$signing_store" --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$BUILD_DIR/e3a-diagnostic.apk" "$BUILD_DIR/aligned.apk"
bash "$tools/apksigner" verify --verbose "$BUILD_DIR/e3a-diagnostic.apk"
"$tools/aapt" dump badging "$BUILD_DIR/e3a-diagnostic.apk"
sha256sum "$BUILD_DIR/e3a-diagnostic.apk"
