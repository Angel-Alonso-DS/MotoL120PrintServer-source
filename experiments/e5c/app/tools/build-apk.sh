#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds one of the two LAN applications. Run through dryrun/tools/build.sh or print/tools/build.sh, which set
# MODE (dryrun: no bulk transfer; print: it DOES transfer), KEYSTORE and KEY_ALIAS. It never installs the APK or
# talks to a device. NATIVE_LIB is libmotoprint.so and GUTENPRINT_ASSETS holds xml.zip, xml-manifest.tsv and
# COPYING, both from native/tools/cross-build.sh.
set +x
set -euo pipefail
: "${E2_SIGN_STORE_PASSWORD:?Se requiere E2_SIGN_STORE_PASSWORD exportada}" "${E2_SIGN_KEY_PASSWORD:?Se requiere E2_SIGN_KEY_PASSWORD exportada}"
: "${BUILD_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${ANDROID_JAR:?}" "${ANDROID_BUILD_TOOLS:?}"
: "${NATIVE_LIB:?}" "${GUTENPRINT_ASSETS:?}" "${MODE:?}" "${KEYSTORE:?}" "${KEY_ALIAS:?}"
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
for tool in grep jar java javap keytool python3 sha256sum stat cp awk diff sed cmp; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
[[ -x "$KOTLIN_HOME/bin/kotlinc" ]] || die 'missing tool: kotlinc'
for tool in d8 apksigner; do [[ -f "$ANDROID_BUILD_TOOLS/$tool" ]] || die "missing tool: $tool"; done
for tool in aapt2 zipalign; do [[ -x "$ANDROID_BUILD_TOOLS/$tool" ]] || die "missing tool: $tool"; done
[[ -f "$ANDROID_JAR" && -f "$NATIVE_LIB" && -d "$GUTENPRINT_ASSETS" && -f "$KEYSTORE" ]] || die 'ANDROID_JAR, NATIVE_LIB, GUTENPRINT_ASSETS or the keystore is missing'

app=$(cd "$(dirname "$0")/.." && pwd)
e5c=$(cd "$app/.." && pwd)
root=$(cd "$e5c/.." && pwd)
tools="$e5c/dryrun/tools"   # shared: generator, host identity and audit
case $MODE in
  dryrun) variant="$e5c/dryrun"; package=org.motoprint.e5c.dryrun; label='E5-C2 LAN sin envío'; version_code=1; version_name=0.1; name=e5c2-dryrun; done_line='E5-C2 dry-run build PASS'
          audit=(); confine=() ;;
  print)  variant="$e5c/print"; package=org.motoprint.e5c.print; label='E5-E Impresión LAN'; version_code=2; version_name=0.2-e5e; name=e5e-print; done_line='E5-E print build PASS'
          audit=(--print); confine=(--require-bulk) ;;
  *) die "unknown MODE: $MODE" ;;
esac
mkdir "$BUILD_DIR" "$BUILD_DIR/dex" "$BUILD_DIR/gen" "$BUILD_DIR/assets" "$BUILD_DIR/assets/gutenprint" \
  "$BUILD_DIR/native" "$BUILD_DIR/native/lib" "$BUILD_DIR/native/lib/armeabi-v7a"
selftest "$BUILD_DIR/selftest.txt"
python3 -I "$tools/audit-apk.py" "${audit[@]}" --self-test

# The library and the XML of the audited cross-build with the top margin (E5-E); a new cross-build means updating these.
native_sha256=8f4efe326f7364b7fafdbbca6fae139737ad3c72326c230cd8a84dd7daf88220
xml_sha256=b3191e88199f3820b8ee760fb87fd3f5b3a0ccc7eecddf3bf2edc00cc967f506
manifest_sha256=4e9bb905c43a95605e6ab0444e423356382ade11bda02ec72ed2c9f79a50d339
copying_sha256=231f7edcc7352d7734a96eef0b8030f77982678c516876fcb81e25b32d68564c
# Copies first, then checks the copies: what is verified is what is packaged.
copy_checked() {
  cp "$1" "$2"
  printf '%s  %s\n' "$3" "$2" | sha256sum -c --quiet || die "SHA-256 mismatch: $(basename "$2")"
}
copy_checked "$NATIVE_LIB" "$BUILD_DIR/native/lib/armeabi-v7a/libmotoprint.so" "$native_sha256"
copy_checked "$GUTENPRINT_ASSETS/xml.zip" "$BUILD_DIR/assets/gutenprint/xml.zip" "$xml_sha256"
copy_checked "$GUTENPRINT_ASSETS/xml-manifest.tsv" "$BUILD_DIR/assets/gutenprint/xml-manifest.tsv" "$manifest_sha256"
copy_checked "$GUTENPRINT_ASSETS/COPYING" "$BUILD_DIR/assets/gutenprint/COPYING" "$copying_sha256"

source_queue="$root/e5b/android/src/org/motoprint/e5bandroid/AndroidLanQueue.kt"
queue="$BUILD_DIR/gen/AndroidLanQueue.kt"
python3 -I "$tools/make-dryrun-queue.py" --mode "$MODE" "$source_queue" "$queue"
if [[ $MODE == dryrun ]]; then
  forbid 'bulkTransfer in the generated queue' 'bulkTransfer' "$queue"
  bash "$tools/check-host-identity.sh" "$queue" "$BUILD_DIR/identity"
else
  [[ $(grep -cE 'c\.bulkTransfer\(' "$queue") == 1 ]] || die 'expected exactly one bulkTransfer call in the generated queue'
  grep -qF 'writeTimeoutMs = 60_000' "$queue" || die 'the generated queue does not set the write timeout'
  bash "$tools/check-host-identity.sh" --print "$queue" "$BUILD_DIR/identity"
  python3 -I "$tools/make-dryrun-queue.py" "$source_queue" "$BUILD_DIR/gen-dryrun.kt"
  python3 -I "$e5c/print/tools/check-composition.py" "$BUILD_DIR/gen-dryrun.kt" "$queue"
fi

# -no-reflect: -include-runtime would otherwise pack kotlin-reflect, which nothing uses and which opens URL connections.
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -no-reflect -classpath "$ANDROID_JAR" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/android/src/org/motoprint/persistence/AndroidSqlDriver.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$root/e2p4/src/org/motoprint/e2p4/UsbContracts.kt" \
  "$root/e2p4/src/org/motoprint/e2p4/UsbHostFacade.kt" \
  "$root/e5b/src/org/motoprint/e5b/"*.kt \
  "$BUILD_DIR/gen/AndroidLanQueue.kt" \
  "$e5c/server/src/org/motoprint/e5c/"*.kt \
  "$e5c/native/kotlin/org/motoprint/e5c/NativeRender.kt" \
  "$e5c/android/src/org/motoprint/e5candroid/"*.kt \
  "$app/src/org/motoprint/e5c/app/"*.kt \
  "$variant/app/variant/"*.kt -d "$BUILD_DIR/classes.jar"
jar tf "$BUILD_DIR/classes.jar" > "$BUILD_DIR/classes.list"
grep -E '^org/motoprint/' "$BUILD_DIR/classes.list" > "$BUILD_DIR/own.list"
forbid 'E2-P1, test, physical-authority or forbidden USB classes in jar' \
  'org/motoprint/(e2p1|e2p31|e2p32)/|JdbcTestDriver|Tests|JniCheck|Mock|Fake|Injection|Crash|AndroidUsbPort|OpenOnlyDiagnostic|PhysicalAuthority' "$BUILD_DIR/own.list"

# Location check, before dexing, with E2-P4-C's script: which classes may talk to the platform's USB devices.
usb_host_class=org.motoprint.e5bandroid.AndroidUsbHost
activity_class=org.motoprint.e5c.app.MainActivity
bash "$root/e2p4/dryrun/tools/check-usb-calls.sh" "$BUILD_DIR/classes.jar" "$usb_host_class" "$activity_class" "$BUILD_DIR/usb-calls" "${confine[@]}"

bash "$ANDROID_BUILD_TOOLS/d8" --min-api 24 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" "$BUILD_DIR/classes.jar"
"$ANDROID_BUILD_TOOLS/aapt2" link -I "$ANDROID_JAR" --manifest "$variant/app/AndroidManifest.xml" -A "$BUILD_DIR/assets" -o "$BUILD_DIR/base.apk"
python3 -I - "$BUILD_DIR" <<'PY'
import pathlib, sys, zipfile
p = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(p / 'base.apk', 'a', compression=zipfile.ZIP_DEFLATED) as z:
    for dex in sorted((p / 'dex').glob('*.dex')):
        z.write(dex, dex.name)
    z.write(p / 'native/lib/armeabi-v7a/libmotoprint.so', 'lib/armeabi-v7a/libmotoprint.so')
PY
"$ANDROID_BUILD_TOOLS/zipalign" -f -p 4 "$BUILD_DIR/base.apk" "$BUILD_DIR/aligned.apk"
apk="$BUILD_DIR/$name.apk"
bash "$ANDROID_BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass env:E2_SIGN_STORE_PASSWORD --key-pass env:E2_SIGN_KEY_PASSWORD --out "$apk" "$BUILD_DIR/aligned.apk"
bash "$ANDROID_BUILD_TOOLS/apksigner" verify --verbose --print-certs "$apk" > "$BUILD_DIR/signature.txt"
# signature.txt carries the certificate fingerprint: it stays in BUILD_DIR and is not printed.
grep -qF 'Verified using v2 scheme (APK Signature Scheme v2): true' "$BUILD_DIR/signature.txt" || die 'APK v2 signature not verified'
echo 'APK signature verified (v2)'

python3 -I "$tools/audit-apk.py" "${audit[@]}" "$apk" "$native_sha256" "gutenprint/xml.zip=$xml_sha256" \
  "gutenprint/xml-manifest.tsv=$manifest_sha256" "gutenprint/COPYING=$copying_sha256"
"$ANDROID_BUILD_TOOLS/aapt2" dump xmltree --file AndroidManifest.xml "$apk" > "$BUILD_DIR/manifest.txt"
forbid 'manifest declares receivers, services or providers' 'E: (permission|receiver|service|provider)' "$BUILD_DIR/manifest.txt"
[[ $(grep -cE 'E: activity' "$BUILD_DIR/manifest.txt") == 1 ]] || die 'expected exactly one activity'
[[ $(grep -cE 'E: uses-permission' "$BUILD_DIR/manifest.txt") == 2 ]] || die 'expected exactly two permissions'
for permission in INTERNET ACCESS_WIFI_STATE; do
  grep -qF "\"android.permission.$permission\"" "$BUILD_DIR/manifest.txt" || die "missing permission $permission"
done
for attribute in 'allowBackup\(0x[0-9a-f]+\)=false' 'debuggable\(0x[0-9a-f]+\)=true' 'largeHeap\(0x[0-9a-f]+\)=true'; do
  grep -qE "$attribute" "$BUILD_DIR/manifest.txt" || die "manifest attribute not as expected: ${attribute%%\\*}"
done

keytool -exportcert -keystore "$KEYSTORE" -storepass:env E2_SIGN_STORE_PASSWORD -alias "$KEY_ALIAS" -file "$BUILD_DIR/certificate.der" 2>/dev/null
certificate_sha256=$(sha256sum "$BUILD_DIR/certificate.der"); certificate_sha256=${certificate_sha256%% *}
grep -qF "certificate SHA-256 digest: $certificate_sha256" "$BUILD_DIR/signature.txt" || die 'APK signer differs from the keystore certificate'
"$ANDROID_BUILD_TOOLS/aapt2" dump badging "$apk" > "$BUILD_DIR/badging.txt"
grep -qF "package: name='$package'" "$BUILD_DIR/badging.txt" || die 'unexpected package'
grep -qF "application: label='$label'" "$BUILD_DIR/badging.txt" || die 'unexpected label'
grep -qE "^package: name='$package' versionCode='$version_code' versionName='$version_name' " "$BUILD_DIR/badging.txt" || die 'unexpected versionCode or versionName'
grep -E '^(package:|application: )' "$BUILD_DIR/badging.txt"
apk_sha256=$(sha256sum "$apk"); apk_sha256=${apk_sha256%% *}
echo "APK bytes=$(stat -c %s "$apk") sha256=$apk_sha256"
echo "$done_line"
