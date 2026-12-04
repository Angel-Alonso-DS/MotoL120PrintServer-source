#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?}" "${E2_SIGN_KEY_PASSWORD:?}"
: "${E1B_WORK:?Choose a new temporary build directory}"
: "${E1A_WORK:?Set to the existing verified E1-A library-only directory}"
: "${E0_WORK:?Set to the existing E0 directory}"
: "${ANDROID_NDK:?Set to verified NDK r30}"
: "${ANDROID_SDK:?Set to Android SDK root}"
: "${KOTLIN_HOME:?Set to Kotlin compiler root}"
: "${JAVA_HOME:?Set to JDK root}"
: "${NIX_LD:?Set NixOS dynamic linker}"
: "${NIX_LD_LIBRARY_PATH:?Set host zlib and libstdc++ library paths}"
export JAVA_HOME NIX_LD NIX_LD_LIBRARY_PATH
export PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
ndkbin="$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
lib="$E1A_WORK/build/src/main/.libs/libgutenprint.so"
source="$E1A_WORK/gutenprint-5.3.5"
xml="$E0_WORK/stage/share/gutenprint/5.3/xml"
pattern="$project/../../docs/research/e0-evidencia/l120.pattern"
sdktools="$ANDROID_SDK/build-tools/36.0.0"
androidjar="$ANDROID_SDK/platforms/android-36.1/android.jar"
printf '%s  %s\n' '2c62feb999e14fc7eebdb51505dd17ba034adcbc2f1cfe7567c936a4656b7044' "$lib" | sha256sum -c -
printf '%s  %s\n' 'f5a9f47de28530b1ae2069cfbc647a9a641baeeabe809bb0ef2b3ec5b9668d70' "$E0_WORK/gutenprint-5.3.5.tar.xz" | sha256sum -c -
grep -Fx 'Pkg.Revision = 30.0.16248370' "$ANDROID_NDK/source.properties"
python3 - "$xml" "$source/src/testpattern" "$E0_WORK/gutenprint-5.3.5.tar.xz" <<'PY'
import pathlib, sys, tarfile
installed, testpattern, archive = map(pathlib.Path, sys.argv[1:])
expected = {'gutenprint-5.3.5/src/xml/' + f.relative_to(installed).as_posix(): f for f in installed.rglob('*.xml')}
for name in ('testpattern.c', 'testpattern.h', 'testpatternl.c', 'testpatterny.c', 'testpatterny.h'):
    expected['gutenprint-5.3.5/src/testpattern/' + name] = testpattern / name
with tarfile.open(archive) as tar:
    for member in tar:
        if member.name in expected:
            if not member.isfile() or expected[member.name].read_bytes() != tar.extractfile(member).read():
                raise SystemExit('source mismatch: ' + member.name)
            del expected[member.name]
if expected:
    raise SystemExit('files missing from verified tarball: ' + str(sorted(expected)))
PY
mkdir -p "$E1B_WORK/assets" "$E1B_WORK/native-src" "$E1B_WORK/classes" "$E1B_WORK/dex" "$E1B_WORK/lib/armeabi-v7a"
python3 "$project/tools/prepare-testpattern.py" "$source/src/testpattern" "$E1B_WORK/native-src"
python3 "$project/tools/prepare-assets.py" "$xml" "$pattern" "$E1B_WORK/assets" > "$E1B_WORK/assets-info.txt"
tar -xOf "$E0_WORK/gutenprint-5.3.5.tar.xz" gutenprint-5.3.5/COPYING > "$E1B_WORK/assets/COPYING"
manifest_hash=$(sed -n 's/^manifest_sha256=//p' "$E1B_WORK/assets-info.txt")
printf 'package org.motoprint.e1b\nobject BuildData { const val XML_MANIFEST_SHA256 = "%s" }\n' "$manifest_hash" > "$E1B_WORK/BuildData.kt"
"$ndkbin/clang" --target=armv7a-linux-androideabi24 -shared -fPIC -fvisibility=hidden -O2 -std=c99 -D_POSIX_C_SOURCE=200809L -DHAVE_CONFIG_H \
  -I"$E1B_WORK/native-src" -I"$E1A_WORK/build" -I"$E1A_WORK/build/include" -I"$source/include" \
  "$project/app/src/main/cpp/e1b_jni.c" "$E1B_WORK/native-src/testpatterny.c" "$E1B_WORK/native-src/testpatternl.c" \
  "$lib" -lm -Wl,--no-undefined -Wl,-soname,libe1b.so -o "$E1B_WORK/lib/armeabi-v7a/libe1b.so"
cp "$lib" "$E1B_WORK/lib/armeabi-v7a/libgutenprint.so"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$androidjar" -d "$E1B_WORK/classes" "$project/app/src/main/kotlin/org/motoprint/e1b/MainActivity.kt" "$E1B_WORK/BuildData.kt"
jar cf "$E1B_WORK/classes.jar" -C "$E1B_WORK/classes" .
bash "$ANDROID_SDK/build-tools/37.0.0/d8" --min-api 24 --lib "$androidjar" --output "$E1B_WORK/dex" "$E1B_WORK/classes.jar" "$KOTLIN_HOME/lib/kotlin-stdlib.jar"
"$sdktools/aapt2" link -I "$androidjar" --manifest "$project/app/src/main/AndroidManifest.xml" --min-sdk-version 24 --target-sdk-version 28 -A "$E1B_WORK/assets" -o "$E1B_WORK/base.apk"
python3 - "$E1B_WORK" <<'PY'
import pathlib, sys, zipfile
w = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(w/'base.apk', 'a') as z:
    for p in sorted((w/'dex').glob('*.dex')): z.write(p, p.name)
    for p in sorted((w/'lib').rglob('*.so')): z.write(p, p.relative_to(w).as_posix(), compress_type=zipfile.ZIP_STORED)
PY
"$sdktools/zipalign" -f 4 "$E1B_WORK/base.apk" "$E1B_WORK/aligned.apk"
if [[ ! -f "$E1B_WORK/e1b-test.keystore" ]]; then
  keytool -genkeypair -keystore "$E1B_WORK/e1b-test.keystore" -storepass:env E2_SIGN_STORE_PASSWORD -keypass:env E2_SIGN_KEY_PASSWORD -alias e1b -dname 'CN=E1B local diagnostic' -keyalg RSA -keysize 2048 -validity 30 -noprompt >/dev/null 2>&1
fi
bash "$sdktools/apksigner" sign --ks "$E1B_WORK/e1b-test.keystore" --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$E1B_WORK/e1b-debug.apk" "$E1B_WORK/aligned.apk"
bash "$sdktools/apksigner" verify --verbose "$E1B_WORK/e1b-debug.apk"
"$sdktools/aapt" dump permissions "$E1B_WORK/e1b-debug.apk"
sha256sum "$E1B_WORK/e1b-debug.apk"
