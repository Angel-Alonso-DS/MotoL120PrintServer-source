#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Host only: controller, factory transformer, audit self-test and the unchanged E2-P4 suite.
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
for tool in grep java python3; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
[[ -x "$KOTLIN_HOME/bin/kotlinc" ]] || die 'missing tool: kotlinc'
dryrun=$(cd "$(dirname "$0")/.." && pwd)
e2p4=$(cd "$dryrun/.." && pwd)
root=$(cd "$e2p4/.." && pwd)
mkdir "$TEST_DIR"
printf 'forbidden-marker\n' > "$TEST_DIR/selftest.txt"
if (forbid 'expected' 'forbidden-marker' "$TEST_DIR/selftest.txt") 2>/dev/null; then die 'self-test: a present pattern was not detected'; fi

"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/tests/org/motoprint/persistence/JdbcTestDriver.kt" \
  "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$e2p4/src/org/motoprint/e2p4/"*.kt \
  "$dryrun/src/org/motoprint/e2p4dryrun/"*.kt \
  "$dryrun/tests/org/motoprint/e2p4dryrun/"*.kt -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e2p4dryrun.RehearsalTestsKt

transform="$dryrun/tools/make-dryrun-factory.py"
factory="$e2p4/android/src/org/motoprint/e2p4android/AndroidPhysicalFactory.kt"
python3 -I "$transform" "$factory" "$TEST_DIR/AndroidPhysicalFactory.kt"
forbid 'bulkTransfer survived the transformation' 'bulkTransfer' "$TEST_DIR/AndroidPhysicalFactory.kt"
grep -qF 'throw TransportException(ErrorCode.WRITE, "DRY_RUN: this build contains no bulk transfer")' "$TEST_DIR/AndroidPhysicalFactory.kt"
grep -qF 'c.claimInterface(d.getInterface(interfaceIndex), false)' "$TEST_DIR/AndroidPhysicalFactory.kt"
printf 'fun a() = c.send(x)\n' > "$TEST_DIR/zero.kt"
printf 'fun a() = c.bulkTransfer(x)\nfun b() = c.bulkTransfer(y)\n' > "$TEST_DIR/two.kt"
printf '// bulkTransfer\nfun a() = c.bulkTransfer(x)\n' > "$TEST_DIR/comment.kt"
for bad in zero two comment; do
  if python3 -I "$transform" "$TEST_DIR/$bad.kt" "$TEST_DIR/$bad.out.kt" 2> "$TEST_DIR/$bad.log"; then die "D08: transformer accepted $bad"; fi
  grep -q 'expected exactly one bulkTransfer call' "$TEST_DIR/$bad.log"
  [[ ! -e "$TEST_DIR/$bad.out.kt" ]] || die "D08: output written for $bad"
done
if python3 -I "$transform" "$factory" "$dryrun/forbidden-output.kt" 2> "$TEST_DIR/tree.log"; then die 'D08: transformer wrote into the source tree'; fi
grep -q 'outside the source tree' "$TEST_DIR/tree.log"
[[ ! -e "$dryrun/forbidden-output.kt" ]] || die 'D08: file left in the source tree'
echo 'D08 transformer refuses zero, two or commented calls and source-tree output PASS'
python3 -I "$dryrun/tools/audit-apk.py" --self-test
bash -n "$dryrun/tools/build.sh"
bash -n "$dryrun/tools/check-usb-calls.sh"

echo '--- unchanged E2-P4 suite'
TEST_DIR="$TEST_DIR/e2p4" bash "$e2p4/tools/test.sh"
