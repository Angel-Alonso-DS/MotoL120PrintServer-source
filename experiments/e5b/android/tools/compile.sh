#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Component jar and dex only: no APK, no manifest, no signing, no device. Pattern of e2p4/android/tools/compile.sh.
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
for tool in grep jar javap java sed tr awk diff cmp; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
[[ -x "$KOTLIN_HOME/bin/kotlinc" ]] || die 'missing tool: kotlinc'
[[ -f "$ANDROID_BUILD_TOOLS/d8" ]] || die 'missing tool: d8'
[[ -f "$ANDROID_JAR" ]] || die 'missing ANDROID_JAR file'
project=$(cd "$(dirname "$0")/../.." && pwd)
root=$(cd "$project/.." && pwd)
mkdir "$BUILD_DIR"
selftest "$BUILD_DIR/selftest.txt"

# >>> host identity
# The USB host of E5-B is a copy of the one that printed in E2-P4-D. Package and imports are outside the class
# and the class name is neutralised; any other difference between the two class blocks, whitespace included, fails.
original_source="$root/e2p4/android/src/org/motoprint/e2p4android/AndroidPhysicalFactory.kt"
copy_source="$project/android/src/org/motoprint/e5bandroid/AndroidLanQueue.kt"
original_host=AndroidUsbHost
copy_host=AndroidUsbHost
# The class block, from its declaration to the brace that closes it. Fails unless that brace is a line of its own
# at column 0, so that a brace inside a string or comment cannot silently shorten the block.
host_block() {
  local file=$1 name=$2
  awk -v declaration="^([a-z]+ )*class ${name}([^A-Za-z0-9_]|\$)" '
    !found && $0 ~ declaration { found = 1 }
    found && !closed {
      print
      line = $0
      opens = gsub(/[{]/, "", line); closes = gsub(/[}]/, "", line)
      depth += opens - closes
      if (opens > 0) started = 1
      if (started && depth <= 0) { closed = 1; last = $0 }
    }
    END { if (!closed || depth != 0 || last != "}") exit 1 }
  ' "$file" | sed "s/\b${name}\b/HOST_CLASS/g"
}
# 0: identical; 1: they differ (diff on stdout); 2: a block could not be extracted or compared.
same_host() {
  host_block "$original_source" "$original_host" > "$BUILD_DIR/host-original.kt" || return 2
  host_block "$1" "$copy_host" > "$BUILD_DIR/host-copy.kt" || return 2
  diff -u "$BUILD_DIR/host-original.kt" "$BUILD_DIR/host-copy.kt"
}
status=0; same_host "$copy_source" || status=$?
case $status in
  0) ;;
  1) die 'the E5-B USB host differs from the E2-P4 original (diff above)' ;;
  *) die 'could not compare the USB host class blocks' ;;
esac
# Self-test: one space added inside the body of a temporary copy must be reported as a difference.
sed 's/return manager\.hasPermission(d)/return  manager.hasPermission(d)/' "$copy_source" > "$BUILD_DIR/host-mutant.kt"
! cmp -s "$copy_source" "$BUILD_DIR/host-mutant.kt" || die 'self-test: the probe change was not applied'
status=0; same_host "$BUILD_DIR/host-mutant.kt" > "$BUILD_DIR/host-selftest.diff" || status=$?
[[ $status == 1 ]] || die 'self-test: a one-character change in the host body was not detected'
echo 'USB host class identical to the E2-P4 original; one-character change detected'
# <<< host identity

jar_file="$BUILD_DIR/e5b-components.jar"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$ANDROID_JAR" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/android/src/org/motoprint/persistence/AndroidSqlDriver.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$root/e2p4/src/org/motoprint/e2p4/UsbContracts.kt" \
  "$root/e2p4/src/org/motoprint/e2p4/UsbHostFacade.kt" \
  "$project/src/org/motoprint/e5b/"*.kt \
  "$project/android/src/org/motoprint/e5bandroid/"*.kt -d "$jar_file"

jar tf "$jar_file" > "$BUILD_DIR/classes.list"
grep -E '^org/motoprint/' "$BUILD_DIR/classes.list" > "$BUILD_DIR/own.list"
forbid 'E2-P1, test, physical-authority or forbidden USB classes in jar' \
  'org/motoprint/(e2p1|e2p31|e2p32)/|JdbcTestDriver|Tests|Mock|Fake|Injection|Crash|AndroidUsbPort|OpenOnlyDiagnostic|PhysicalAuthority' "$BUILD_DIR/own.list"

# Platform USB operations: only the private AndroidUsbHost may reference them.
allowed='org.motoprint.e5bandroid.AndroidUsbHost'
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
javap -classpath "$jar_file" -p org.motoprint.e5b.LanQueueAuthority org.motoprint.e2p4.UsbPermissionRequester \
  org.motoprint.e5bandroid.AndroidLanQueue org.motoprint.e5bandroid.AndroidLanQueueFactory > "$BUILD_DIR/members.txt"
usb_type='org\.motoprint\.(e2p4\.(UsbPermissionPort|UsbConnectionPort|UsbHostFacade|UsbConnectionFacade|FacadeUsbPort)|e5b\.LanQueueAuthority\$QueueTransport|e2c1\.UsbTransport|e5bandroid\.AndroidUsbHost) [A-Za-z0-9_$]+[(;]'
grep -qE "^  private .*$usb_type" "$BUILD_DIR/members.txt"
status=0; grep -vE '^  private ' "$BUILD_DIR/members.txt" > "$BUILD_DIR/visible-members.txt" || status=$?
[[ $status -le 1 ]] || die 'could not filter members'
forbid 'USB port, facade or transport exposed' "$usb_type" "$BUILD_DIR/visible-members.txt"

cat > "$BUILD_DIR/External.kt" <<'KOTLIN'
package outside
import org.motoprint.e5bandroid.AndroidUsbHost
fun bypass() = AndroidUsbHost(TODO(), TODO())
KOTLIN
if "$KOTLIN_HOME/bin/kotlinc" -classpath "$jar_file:$ANDROID_JAR" "$BUILD_DIR/External.kt" -d "$BUILD_DIR/external.jar" > "$BUILD_DIR/external.log" 2>&1; then
  echo 'ERROR: private AndroidUsbHost accessible to caller' >&2; exit 1
fi
if ! grep -qiE 'cannot access .*AndroidUsbHost.*private' "$BUILD_DIR/external.log"; then cat "$BUILD_DIR/external.log" >&2; exit 1; fi

mkdir "$BUILD_DIR/dex"
bash "$ANDROID_BUILD_TOOLS/d8" --min-api 24 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" "$jar_file"
echo 'E5-B component compile, separation and dex min-api 24 PASS'
