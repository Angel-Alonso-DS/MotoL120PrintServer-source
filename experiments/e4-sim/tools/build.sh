#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set +x
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?Se requiere E2_SIGN_STORE_PASSWORD exportada}" "${E2_SIGN_KEY_PASSWORD:?Se requiere E2_SIGN_KEY_PASSWORD exportada}"
: "${BUILD_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${ANDROID_SDK:?}" "${NIX_LD:?}" "${NIX_LD_LIBRARY_PATH:?}"
export JAVA_HOME NIX_LD NIX_LD_LIBRARY_PATH PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd); root="$project/.."; core="$root/e2c2c-persistence"; e3a="$root/e3a-diagnostic"
tools="$ANDROID_SDK/build-tools/36.0.0"; androidjar="$ANDROID_SDK/platforms/android-36.1/android.jar"
mkdir "$BUILD_DIR" "$BUILD_DIR/classes" "$BUILD_DIR/dex"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$androidjar" -d "$BUILD_DIR/classes" "$core/common/src/org/motoprint/persistence/"*.kt "$core/android/src/org/motoprint/persistence/AndroidSqlDriver.kt" "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" "$root/e2c1/simulation/src/org/motoprint/e2c1/FakeUsbTransport.kt" "$root/e2c2c-r2/app/src/org/motoprint/e2c2cr2/ProfiledFake.kt" "$e3a/src/org/motoprint/e3a/Continuity.kt" "$e3a/src/org/motoprint/e3a/AndroidInventory.kt" "$e3a/src/org/motoprint/e3a/ProcessLease.kt" "$e3a/src/org/motoprint/e3a/SessionDatabase.kt" "$e3a/src/org/motoprint/e3a/SafeDiagnostics.kt" "$e3a/src/org/motoprint/e3a/SafeAndroidSqlite.kt" "$e3a/src/org/motoprint/e3a/FlowControl.kt" "$e3a/src/org/motoprint/e3a/DiagnosticRunner.kt" "$project/src/org/motoprint/e4sim/"*.kt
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
if [[ -n "${E4SIM_KEYSTORE:-}" ]]; then signing_store="$E4SIM_KEYSTORE"; else
    signing_store="$BUILD_DIR/e4sim.keystore"
    keytool -genkeypair -keystore "$signing_store" -storepass:env E2_SIGN_STORE_PASSWORD -keypass:env E2_SIGN_KEY_PASSWORD -alias e4sim -dname 'CN=E4-SIM test' -keyalg RSA -keysize 2048 -validity 30 -noprompt >/dev/null 2>&1
fi
bash "$tools/apksigner" sign --ks "$signing_store" --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$BUILD_DIR/e4-sim.apk" "$BUILD_DIR/aligned.apk"
bash "$tools/apksigner" verify --verbose --print-certs "$BUILD_DIR/e4-sim.apk"
"$tools/aapt" dump badging "$BUILD_DIR/e4-sim.apk"
sha256sum "$BUILD_DIR/e4-sim.apk"
