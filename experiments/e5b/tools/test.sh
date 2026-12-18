#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Host only: queue, custody and authorisation with JDBC and a mock USB host, plus separation checks (Q11).
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${SQLITE_JDBC:?}" "${SLF4J_API:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"

die() { echo "ERROR: $*" >&2; exit 1; }
# Negative check: passes only when grep ran and found nothing.
forbid() {
  local message=$1 status=0; shift
  grep -qE "$@" || status=$?
  case $status in 1) ;; 0) die "$message" ;; *) die "search failed while checking: $message" ;; esac
}
for tool in grep jar javap java; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
[[ -x "$KOTLIN_HOME/bin/kotlinc" ]] || die 'missing tool: kotlinc'
project=$(cd "$(dirname "$0")/.." && pwd)
root=$(cd "$project/.." && pwd)
mkdir "$TEST_DIR"
printf 'forbidden-marker\n' > "$TEST_DIR/selftest.txt"
if (forbid 'expected' 'forbidden-marker' "$TEST_DIR/selftest.txt") 2>/dev/null; then die 'self-test: a present pattern was not detected'; fi

integrated=(
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt"
  "$root/e2p4/src/org/motoprint/e2p4/UsbContracts.kt"
  "$root/e2p4/src/org/motoprint/e2p4/UsbHostFacade.kt"
  "$project/src/org/motoprint/e5b/"*.kt
)
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime \
  "${integrated[@]}" "$root/e2c2c-persistence/tests/org/motoprint/persistence/JdbcTestDriver.kt" \
  "$project/tests/org/motoprint/e5b/"*.kt -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e5b.QueueTestsKt

echo '--- Q11 separation'
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 "${integrated[@]}" -d "$TEST_DIR/integrated.jar"
reject_external() {
  local visibility=$1 name=$2 expression=$3
  cat > "$TEST_DIR/$name.kt" <<KOTLIN
import org.motoprint.e5b.*
fun bypass(a: LanQueueAuthority) = $expression
KOTLIN
  if "$KOTLIN_HOME/bin/kotlinc" -classpath "$TEST_DIR/integrated.jar" "$TEST_DIR/$name.kt" -d "$TEST_DIR/$name.jar" > "$TEST_DIR/$name.log" 2>&1; then
    die "$name accessible to caller"
  fi
  grep -qiE "cannot access .*$name.*$visibility" "$TEST_DIR/$name.log" || { cat "$TEST_DIR/$name.log" >&2; exit 1; }
  echo "External access to $visibility $name: compilation rejected"
}
reject_external private QueueTransport 'LanQueueAuthority.QueueTransport(TODO(), TODO())'
reject_external private port 'a.port'
reject_external internal matchingDigest 'matchingDigest(ByteArray(0), emptyList())'

jar tf "$TEST_DIR/integrated.jar" > "$TEST_DIR/integrated.list"
grep -q 'org/motoprint/e5b/LanQueueAuthority.class' "$TEST_DIR/integrated.list"
grep -E '^org/motoprint/' "$TEST_DIR/integrated.list" > "$TEST_DIR/own.list"
forbid 'test, E2-P1, E2-P3 authority or physical-authority classes in the integrated jar' \
  'Test|Mock|Fake|Injection|Crash|AndroidUsbPort|OpenOnlyDiagnostic|org/motoprint/(e2p1|e2p31)/|PhysicalAuthority' "$TEST_DIR/own.list"
echo 'Integrated artifact: no test, E2-P1, E2-P3 or PhysicalAuthority classes'

javap -classpath "$TEST_DIR/integrated.jar" -p org.motoprint.e5b.LanQueueAuthority > "$TEST_DIR/members.txt"
usb_type='org\.motoprint\.(e2p4\.(UsbPermissionPort|UsbConnectionPort|UsbHostFacade|UsbConnectionFacade|FacadeUsbPort)|e5b\.LanQueueAuthority\$QueueTransport|e2c1\.UsbTransport) [A-Za-z0-9_$]+[(;]'
grep -qE "^  private .*$usb_type" "$TEST_DIR/members.txt" || die 'the private port member was not found: the check below would be vacuous'
status=0; grep -vE '^  private ' "$TEST_DIR/members.txt" > "$TEST_DIR/visible-members.txt" || status=$?
[[ $status -le 1 ]] || die 'could not filter members'
forbid 'USB port, facade or transport exposed' "$usb_type" "$TEST_DIR/visible-members.txt"
echo 'LanQueueAuthority: no non-private USB members'
