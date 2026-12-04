#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set +x
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?Se requiere E2_SIGN_STORE_PASSWORD exportada}" "${E2_SIGN_KEY_PASSWORD:?Se requiere E2_SIGN_KEY_PASSWORD exportada}"
: "${E2D1B_WORK:?}" "${ANDROID_SDK:?}" "${JAVA_HOME:?}" "${NIX_LD:?}" "${NIX_LD_LIBRARY_PATH:?}"
export JAVA_HOME NIX_LD NIX_LD_LIBRARY_PATH PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
androidjar="$ANDROID_SDK/platforms/android-36.1/android.jar"
buildtools="$ANDROID_SDK/build-tools/36.0.0"
mkdir "$E2D1B_WORK" "$E2D1B_WORK/classes" "$E2D1B_WORK/dex"
javac --release 8 -classpath "$androidjar" -d "$E2D1B_WORK/classes" "$project/app/src/org/motoprint/installprobe/e2d1b/MainActivity.java"
jar cf "$E2D1B_WORK/classes.jar" -C "$E2D1B_WORK/classes" .
bash "$ANDROID_SDK/build-tools/37.0.0/d8" --min-api 24 --lib "$androidjar" --output "$E2D1B_WORK/dex" "$E2D1B_WORK/classes.jar"
keytool -genkeypair -keystore "$E2D1B_WORK/diagnostic.keystore" -storepass:env E2_SIGN_STORE_PASSWORD -keypass:env E2_SIGN_KEY_PASSWORD -alias e2d1b -dname 'CN=E2-D1-B test only' -keyalg RSA -keysize 2048 -validity 3650 -noprompt
for variant in A B; do
  "$buildtools/aapt2" link -I "$androidjar" --manifest "$project/app/AndroidManifest-$variant.xml" --min-sdk-version 24 --target-sdk-version 28 -o "$E2D1B_WORK/base-$variant.apk"
  python3 - "$E2D1B_WORK" "$variant" <<'PY'
import pathlib, sys, zipfile
w, variant = pathlib.Path(sys.argv[1]), sys.argv[2]
with zipfile.ZipFile(w / f'base-{variant}.apk', 'a') as z:
    for p in sorted((w / 'dex').glob('*.dex')): z.write(p, p.name)
PY
  "$buildtools/zipalign" -f 4 "$E2D1B_WORK/base-$variant.apk" "$E2D1B_WORK/aligned-$variant.apk"
  bash "$buildtools/apksigner" sign --ks "$E2D1B_WORK/diagnostic.keystore" --ks-key-alias e2d1b --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$E2D1B_WORK/E2D1B-$variant.apk" "$E2D1B_WORK/aligned-$variant.apk"
  bash "$buildtools/apksigner" verify --verbose --print-certs "$E2D1B_WORK/E2D1B-$variant.apk"
done
sha256sum "$E2D1B_WORK/E2D1B-A.apk" "$E2D1B_WORK/E2D1B-B.apk"
