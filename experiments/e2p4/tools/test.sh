#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${SQLITE_JDBC:?}" "${SLF4J_API:?}"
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
for tool in grep jar javap java; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
[[ -x "$KOTLIN_HOME/bin/kotlinc" ]] || die 'missing tool: kotlinc'
project=$(cd "$(dirname "$0")/.." && pwd)
root=$(cd "$project/.." && pwd)
mkdir "$TEST_DIR"
selftest "$TEST_DIR/selftest.txt"

integrated=(
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt
  "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt"
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt"
  "$project/src/org/motoprint/e2p4/"*.kt
)

# Authority.kt is compiled only into the test jar, to build a foreign database (C07).
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime \
  "${integrated[@]}" \
  "$root/e2c2c-persistence/tests/org/motoprint/persistence/JdbcTestDriver.kt" \
  "$root/e2p3/authority/src/org/motoprint/e2p31/Authority.kt" \
  "$project/tests/org/motoprint/e2p4/"*.kt -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e2p4.PhysicalAuthorityTestsKt
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e2p4.UsbBackendTestsKt

"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 "${integrated[@]}" -d "$TEST_DIR/integrated.jar"

reject_external() {
  local visibility=$1 name=$2 expression=$3
  cat > "$TEST_DIR/$name.kt" <<END
import org.motoprint.e2p4.*
fun bypass() = $expression
END
  if "$KOTLIN_HOME/bin/kotlinc" -classpath "$TEST_DIR/integrated.jar" "$TEST_DIR/$name.kt" -d "$TEST_DIR/$name.jar" > "$TEST_DIR/$name.log" 2>&1; then
    echo "ERROR: $name accessible to caller" >&2; exit 1
  fi
  if ! grep -qiE "cannot access .*$name.*$visibility" "$TEST_DIR/$name.log"; then cat "$TEST_DIR/$name.log" >&2; exit 1; fi
  echo "External access to $visibility $name: compilation rejected"
}
reject_external private Capability 'PhysicalAuthority.Capability(TODO(), "nonce")'
reject_external private CountedTransport 'PhysicalAuthority.CountedTransport(TODO(), TODO())'
reject_external internal FacadeUsbPort 'FacadeUsbPort(TODO())'
reject_external internal UsbPermissionRequester 'UsbPermissionRequester(TODO())'

jar tf "$TEST_DIR/integrated.jar" > "$TEST_DIR/integrated.list"
grep -q 'org/motoprint/e2p4/PhysicalAuthority.class' "$TEST_DIR/integrated.list"
forbid 'test, E2-P1 or Android USB classes in integrated jar' \
  'Test|Mock|Fake|Injection|AndroidUsbPort|OpenOnlyDiagnostic|org/motoprint/(e2p1|e2p31)/' "$TEST_DIR/integrated.list"
echo 'Integrated artifact: no test classes and no E2-P1 classes'

# Same member check as compile.sh: nothing non-private may hand out a port, facade or transport.
javap -classpath "$TEST_DIR/integrated.jar" -p org.motoprint.e2p4.PhysicalAuthority org.motoprint.e2p4.UsbPermissionRequester > "$TEST_DIR/members.txt"
usb_type='org\.motoprint\.(e2p4\.(UsbPermissionPort|UsbConnectionPort|UsbHostFacade|UsbConnectionFacade|FacadeUsbPort|PhysicalAuthority\$CountedTransport)|e2c1\.UsbTransport) [A-Za-z0-9_$]+[(;]'
grep -qE "^  private .*$usb_type" "$TEST_DIR/members.txt"
status=0; grep -vE '^  private ' "$TEST_DIR/members.txt" > "$TEST_DIR/visible-members.txt" || status=$?
[[ $status -le 1 ]] || die 'could not filter members'
forbid 'USB port, facade or transport exposed' "$usb_type" "$TEST_DIR/visible-members.txt"
echo 'PhysicalAuthority and UsbPermissionRequester: no non-private USB members'
