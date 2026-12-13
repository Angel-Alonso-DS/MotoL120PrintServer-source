#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Component jar and dex only: no APK, no manifest, no signing, no device.
set -euo pipefail
: "${BUILD_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${ANDROID_JAR:?}" "${ANDROID_BUILD_TOOLS:?}"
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
for tool in grep jar javap java sed tr; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
[[ -x "$KOTLIN_HOME/bin/kotlinc" ]] || die 'missing tool: kotlinc'
[[ -f "$ANDROID_BUILD_TOOLS/d8" ]] || die 'missing tool: d8'
[[ -f "$ANDROID_JAR" ]] || die 'missing ANDROID_JAR file'
project=$(cd "$(dirname "$0")/../.." && pwd)
root=$(cd "$project/.." && pwd)
mkdir "$BUILD_DIR"
selftest "$BUILD_DIR/selftest.txt"
jar_file="$BUILD_DIR/e2p4-components.jar"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$ANDROID_JAR" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/android/src/org/motoprint/persistence/AndroidSqlDriver.kt" \
  "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$project/src/org/motoprint/e2p4/"*.kt \
  "$project/android/src/org/motoprint/e2p4android/"*.kt -d "$jar_file"

jar tf "$jar_file" > "$BUILD_DIR/classes.list"
grep -E '^org/motoprint/' "$BUILD_DIR/classes.list" > "$BUILD_DIR/own.list"
forbid 'E2-P1, test or forbidden USB classes in jar' \
  'org/motoprint/(e2p1|e2p31)/|JdbcTestDriver|Tests|Mock|Fake|Injection|AndroidUsbPort|OpenOnlyDiagnostic' "$BUILD_DIR/own.list"

# Platform USB operations: only the private AndroidUsbHost may reference them.
allowed='org.motoprint.e2p4android.AndroidUsbHost'
operations='android/hardware/usb/Usb[A-Za-z]*\.(openDevice|claimInterface|bulkTransfer|releaseInterface|requestPermission):'
mkdir "$BUILD_DIR/classes"
(cd "$BUILD_DIR/classes" && jar xf "$jar_file")
# Every class of the jar whose constant pool names the USB package, wherever it comes from.
# Written to files so that a failing step stops the script; no match at all is also a failure.
(cd "$BUILD_DIR/classes" && grep -rlE 'android/hardware/usb' .) > "$BUILD_DIR/usb-files.list"
sed -n 's/^\.\/\(.*\)\.class$/\1/p' "$BUILD_DIR/usb-files.list" | tr / . > "$BUILD_DIR/usb-classes.list"
mapfile -t usb_classes < "$BUILD_DIR/usb-classes.list"
[[ ${#usb_classes[@]} -gt 0 ]] || die 'no class references the USB package'
for class in "${usb_classes[@]}"; do
  javap -classpath "$jar_file" -c -p -verbose "$class" > "$BUILD_DIR/usb-class.txt"
  [[ $class == "$allowed" ]] || forbid "platform USB operation outside $allowed: $class" "$operations" "$BUILD_DIR/usb-class.txt"
done
# Positive control: the allowed class really holds all five, so the search above is not vacuous.
javap -classpath "$jar_file" -c -p -verbose "$allowed" > "$BUILD_DIR/allowed.txt"
for operation in openDevice claimInterface bulkTransfer releaseInterface requestPermission; do
  grep -qE "android/hardware/usb/Usb[A-Za-z]*\.$operation:" "$BUILD_DIR/allowed.txt" || { echo "ERROR: $operation not found in $allowed" >&2; exit 1; }
done

sed -n 's/^\(org\/motoprint\/.*\)\.class$/\1/p' "$BUILD_DIR/own.list" | tr / . > "$BUILD_DIR/own-classes.list"
mapfile -t classes < "$BUILD_DIR/own-classes.list"
[[ ${#classes[@]} -gt 0 ]] || die 'no component classes in jar'
javap -classpath "$jar_file" -p -verbose "${classes[@]}" > "$BUILD_DIR/javap.txt"
forbid 'JDBC dependency in jar' 'java/sql/|org/sqlite/' "$BUILD_DIR/javap.txt"

# Nothing non-private may hand out a port, facade or transport.
javap -classpath "$jar_file" -p org.motoprint.e2p4.PhysicalAuthority org.motoprint.e2p4.UsbPermissionRequester \
  org.motoprint.e2p4android.AndroidPhysical org.motoprint.e2p4android.AndroidPhysicalFactory > "$BUILD_DIR/members.txt"
usb_type='org\.motoprint\.(e2p4\.(UsbPermissionPort|UsbConnectionPort|UsbHostFacade|UsbConnectionFacade|FacadeUsbPort|PhysicalAuthority\$CountedTransport)|e2c1\.UsbTransport|e2p4android\.AndroidUsbHost) [A-Za-z0-9_$]+[(;]'
grep -qE "^  private .*$usb_type" "$BUILD_DIR/members.txt"
status=0; grep -vE '^  private ' "$BUILD_DIR/members.txt" > "$BUILD_DIR/visible-members.txt" || status=$?
[[ $status -le 1 ]] || die 'could not filter members'
forbid 'USB port, facade or transport exposed' "$usb_type" "$BUILD_DIR/visible-members.txt"

cat > "$BUILD_DIR/External.kt" <<'KOTLIN'
package outside
import org.motoprint.e2p4android.AndroidUsbHost
fun bypass() = AndroidUsbHost(TODO(), TODO())
KOTLIN
if "$KOTLIN_HOME/bin/kotlinc" -classpath "$jar_file:$ANDROID_JAR" "$BUILD_DIR/External.kt" -d "$BUILD_DIR/external.jar" > "$BUILD_DIR/external.log" 2>&1; then
  echo 'ERROR: private AndroidUsbHost accessible to caller' >&2; exit 1
fi
if ! grep -qiE 'cannot access .*AndroidUsbHost.*private' "$BUILD_DIR/external.log"; then cat "$BUILD_DIR/external.log" >&2; exit 1; fi

mkdir "$BUILD_DIR/dex"
bash "$ANDROID_BUILD_TOOLS/d8" --min-api 24 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" "$jar_file"
echo 'E2-P4-B component compile, separation and dex min-api 24 PASS'
