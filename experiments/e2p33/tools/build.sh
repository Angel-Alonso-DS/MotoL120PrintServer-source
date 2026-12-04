#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set +x
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?Se requiere E2_SIGN_STORE_PASSWORD exportada}" "${E2_SIGN_KEY_PASSWORD:?Se requiere E2_SIGN_KEY_PASSWORD exportada}"
: "${BUILD_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${ANDROID_JAR:?}" "${ANDROID_BUILD_TOOLS:?}" "${E2P33_KEYSTORE:?Ruta de clave local de pruebas}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd); root="$project/.."
mkdir "$BUILD_DIR" "$BUILD_DIR/dex"
python3 - "$root/e2p3/authority/src/org/motoprint/e2p31/Authority.kt" "$BUILD_DIR/Authority.kt" <<'PY'
import sys
s=open(sys.argv[1]).read()
def remove(s, marker):
    start=s.index(marker); brace=s.index('{',start); depth=0
    for i in range(brace,len(s)):
        if s[i]=='{': depth+=1
        elif s[i]=='}':
            depth-=1
            if depth==0:return s[:start]+s[i+1:]
    raise Exception('unbalanced')
s=remove(s,'    private class PrivatePhysicalBackend(')
s='\n'.join(line for line in s.split('\n') if 'fun runStoredPhysicalMock(' not in line)
old='val fake: CountedTransport = if (mode == Mode.SIMULATED) PrivateFake(observer) else PrivatePhysicalBackend(cap.binding.device)'
assert s.count(old)==1
s=s.replace(old,'check(mode == Mode.SIMULATED); val fake: CountedTransport = PrivateFake(observer)')
assert 'PrivatePhysicalBackend' not in s and 'runStoredPhysicalMock' not in s and 'runPhysicalWithPortsForTest' not in s
open(sys.argv[2],'w').write(s)
PY
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$ANDROID_JAR" -include-runtime \
 "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
 "$root/e2c2c-persistence/android/src/org/motoprint/persistence/AndroidSqlDriver.kt" \
 "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
 "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt" \
 "$root/e2p3/android/src/org/motoprint/e2p3android/AndroidStores.kt" \
 "$BUILD_DIR/Authority.kt" "$project/app/src/org/motoprint/e2p33/"*.kt -d "$BUILD_DIR/classes.jar"
bash "$ANDROID_BUILD_TOOLS/d8" --min-api 24 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" "$BUILD_DIR/classes.jar"
"$ANDROID_BUILD_TOOLS/aapt2" link -I "$ANDROID_JAR" --manifest "$project/app/AndroidManifest.xml" -o "$BUILD_DIR/base.apk"
python3 - "$BUILD_DIR" <<'PY'
import pathlib,sys,zipfile
p=pathlib.Path(sys.argv[1])
with zipfile.ZipFile(p/'base.apk','a') as z:
    for dex in sorted((p/'dex').glob('*.dex')): z.write(dex,dex.name)
PY
"$ANDROID_BUILD_TOOLS/zipalign" -f 4 "$BUILD_DIR/base.apk" "$BUILD_DIR/aligned.apk"
bash "$ANDROID_BUILD_TOOLS/apksigner" sign --ks "$E2P33_KEYSTORE" --ks-key-alias diagnostic --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$BUILD_DIR/e2p33-diagnostic.apk" "$BUILD_DIR/aligned.apk"
bash "$ANDROID_BUILD_TOOLS/apksigner" verify --verbose --print-certs "$BUILD_DIR/e2p33-diagnostic.apk"
