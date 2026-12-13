#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the E2-P4-D print APK, which DOES transfer to the printer. It never installs it or talks to a device.
set +x
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?Se requiere E2_SIGN_STORE_PASSWORD exportada}" "${E2_SIGN_KEY_PASSWORD:?Se requiere E2_SIGN_KEY_PASSWORD exportada}"
: "${BUILD_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${ANDROID_JAR:?}" "${ANDROID_BUILD_TOOLS:?}" "${PRN_FILE:?}" "${E2P4D_KEYSTORE:?}" "${E2P4D_KEY_ALIAS:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"

die() { echo "ERROR: $*" >&2; exit 1; }
# 0: pattern absent; 1: present; 2: the search itself failed.
absent() {
  local status=0
  grep -qE "$@" || status=$?
  case $status in 1) return 0 ;; 0) return 1 ;; *) return 2 ;; esac
}
# Negative check: passes only when grep ran and found nothing.
forbid() {
  local message=$1 status=0; shift
  absent "$@" || status=$?
  case $status in 0) ;; 1) die "$message" ;; *) die "search failed while checking: $message" ;; esac
}
selftest() {
  local probe=$1 status
  printf 'forbidden-marker\n' > "$probe"
  status=0; absent 'forbidden-marker' "$probe" || status=$?; [[ $status == 1 ]] || die 'self-test: a present pattern was not detected'
  status=0; absent 'not-there' "$probe" || status=$?; [[ $status == 0 ]] || die 'self-test: an absent pattern was reported'
  status=0; absent 'x' "$probe.missing" 2>/dev/null || status=$?; [[ $status == 2 ]] || die 'self-test: a search error was not detected'
}
for tool in grep jar java javap keytool python3 sha256sum stat cp sed; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
[[ -x "$KOTLIN_HOME/bin/kotlinc" ]] || die 'missing tool: kotlinc'
for tool in d8 apksigner; do [[ -f "$ANDROID_BUILD_TOOLS/$tool" ]] || die "missing tool: $tool"; done
for tool in aapt2 zipalign; do [[ -x "$ANDROID_BUILD_TOOLS/$tool" ]] || die "missing tool: $tool"; done
[[ -f "$ANDROID_JAR" && -f "$PRN_FILE" && -f "$E2P4D_KEYSTORE" ]] || die 'ANDROID_JAR, PRN_FILE or E2P4D_KEYSTORE is not a file'

print=$(cd "$(dirname "$0")/.." && pwd)
e2p4=$(cd "$print/.." && pwd)
dryrun="$e2p4/dryrun"   # shared: controller, event log, generator, call check and audit
root=$(cd "$e2p4/.." && pwd)
mkdir "$BUILD_DIR" "$BUILD_DIR/dex" "$BUILD_DIR/assets"
selftest "$BUILD_DIR/selftest.txt"
python3 -I "$dryrun/tools/audit-apk.py" --print --self-test

prn_length=1674316
prn_sha256=75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e
cp "$PRN_FILE" "$BUILD_DIR/assets/e1b.prn"
[[ $(stat -c %s "$BUILD_DIR/assets/e1b.prn") == "$prn_length" ]] || die 'PRN_FILE length mismatch'
printf '%s  %s\n' "$prn_sha256" "$BUILD_DIR/assets/e1b.prn" | sha256sum -c --quiet || die 'PRN_FILE SHA-256 mismatch'

python3 -I "$dryrun/tools/make-dryrun-factory.py" --mode print "$e2p4/android/src/org/motoprint/e2p4android/AndroidPhysicalFactory.kt" "$BUILD_DIR/AndroidPhysicalFactory.kt"
[[ $(grep -cE 'c\.bulkTransfer\(' "$BUILD_DIR/AndroidPhysicalFactory.kt") == 1 ]] || die 'expected exactly one bulkTransfer call in the generated factory'
grep -qF 'writeTimeoutMs = 60_000' "$BUILD_DIR/AndroidPhysicalFactory.kt" || die 'the generated factory does not set the write timeout'

"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$ANDROID_JAR" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/android/src/org/motoprint/persistence/AndroidSqlDriver.kt" \
  "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$e2p4/src/org/motoprint/e2p4/"*.kt \
  "$e2p4/android/src/org/motoprint/e2p4android/AndroidPhysicalStores.kt" \
  "$BUILD_DIR/AndroidPhysicalFactory.kt" \
  "$dryrun/src/org/motoprint/e2p4dryrun/"*.kt \
  "$dryrun/app/src/org/motoprint/e2p4/dryrun/EventLog.kt" \
  "$print/app/src/org/motoprint/e2p4/print/"*.kt -d "$BUILD_DIR/classes.jar"
jar tf "$BUILD_DIR/classes.jar" > "$BUILD_DIR/classes.list"
grep -E '^org/motoprint/' "$BUILD_DIR/classes.list" > "$BUILD_DIR/own.list"
forbid 'E2-P1, E2-P3 authority or test classes in jar' 'org/motoprint/(e2p1|e2p31)/|JdbcTestDriver|Tests|Mock|Fake|Injection' "$BUILD_DIR/own.list"

# Before dexing: which classes may talk to the USB devices of the platform.
usb_host_class=org.motoprint.e2p4android.AndroidUsbHost   # the host class of the generated factory
activity_class=org.motoprint.e2p4.print.MainActivity
bash "$dryrun/tools/check-usb-calls.sh" "$BUILD_DIR/classes.jar" "$usb_host_class" "$activity_class" "$BUILD_DIR/usb-calls" --require-bulk

bash "$ANDROID_BUILD_TOOLS/d8" --min-api 24 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" "$BUILD_DIR/classes.jar"
"$ANDROID_BUILD_TOOLS/aapt2" link -I "$ANDROID_JAR" --manifest "$print/app/AndroidManifest.xml" -A "$BUILD_DIR/assets" -o "$BUILD_DIR/base.apk"
python3 -I - "$BUILD_DIR" <<'PY'
import pathlib, sys, zipfile
p = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(p / 'base.apk', 'a') as z:
    for dex in sorted((p / 'dex').glob('*.dex')):
        z.write(dex, dex.name)
PY
"$ANDROID_BUILD_TOOLS/zipalign" -f 4 "$BUILD_DIR/base.apk" "$BUILD_DIR/aligned.apk"
apk="$BUILD_DIR/e2p4d-print.apk"
bash "$ANDROID_BUILD_TOOLS/apksigner" sign --ks "$E2P4D_KEYSTORE" --ks-key-alias "$E2P4D_KEY_ALIAS" \
  --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$apk" "$BUILD_DIR/aligned.apk"
bash "$ANDROID_BUILD_TOOLS/apksigner" verify --verbose --print-certs "$apk" > "$BUILD_DIR/signature.txt"
# signature.txt carries the certificate fingerprint: it stays in BUILD_DIR and is not printed.
grep -qF 'Verified using v2 scheme (APK Signature Scheme v2): true' "$BUILD_DIR/signature.txt" || die 'APK v2 signature not verified'
echo 'APK signature verified (v2)'

python3 -I "$dryrun/tools/audit-apk.py" --print "$apk" e1b.prn "$prn_sha256"
"$ANDROID_BUILD_TOOLS/aapt2" dump xmltree --file AndroidManifest.xml "$apk" > "$BUILD_DIR/manifest.txt"
forbid 'manifest declares permissions, receivers, services or providers' 'E: (uses-permission|permission|receiver|service|provider)' "$BUILD_DIR/manifest.txt"
[[ $(grep -cE 'E: activity' "$BUILD_DIR/manifest.txt") == 1 ]] || die 'expected exactly one activity'

keytool -exportcert -keystore "$E2P4D_KEYSTORE" -storepass:env E2_SIGN_STORE_PASSWORD -alias "$E2P4D_KEY_ALIAS" -file "$BUILD_DIR/certificate.der" 2>/dev/null
certificate_sha256=$(sha256sum "$BUILD_DIR/certificate.der"); certificate_sha256=${certificate_sha256%% *}
grep -qF "certificate SHA-256 digest: $certificate_sha256" "$BUILD_DIR/signature.txt" || die 'APK signer differs from the keystore certificate'
"$ANDROID_BUILD_TOOLS/aapt2" dump badging "$apk" > "$BUILD_DIR/badging.txt"
grep -qF "package: name='org.motoprint.e2p4.print'" "$BUILD_DIR/badging.txt" || die 'unexpected package'
grep -qF "application: label='E2-P4-D Impresión L120'" "$BUILD_DIR/badging.txt" || die 'unexpected label'
grep -E "^(package:|application: )" "$BUILD_DIR/badging.txt"
apk_sha256=$(sha256sum "$apk"); apk_sha256=${apk_sha256%% *}
echo "APK bytes=$(stat -c %s "$apk") sha256=$apk_sha256"
echo 'E2-P4-D print build PASS'
