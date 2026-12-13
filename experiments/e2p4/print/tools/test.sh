#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Host only: print cases, the two generator modes, the print audit self-test and the E2-P4-C and E2-P4 suites.
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${SQLITE_JDBC:?}" "${SLF4J_API:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
die() { echo "ERROR: $*" >&2; exit 1; }
for tool in grep java python3 sha256sum; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
[[ -x "$KOTLIN_HOME/bin/kotlinc" ]] || die 'missing tool: kotlinc'
print=$(cd "$(dirname "$0")/.." && pwd)
e2p4=$(cd "$print/.." && pwd)
root=$(cd "$e2p4/.." && pwd)
dryrun="$e2p4/dryrun"
mkdir "$TEST_DIR"

"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/tests/org/motoprint/persistence/JdbcTestDriver.kt" \
  "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$e2p4/src/org/motoprint/e2p4/"*.kt \
  "$dryrun/src/org/motoprint/e2p4dryrun/"*.kt \
  "$print/tests/org/motoprint/e2p4print/"*.kt -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e2p4print.PrintTestsKt

transform="$dryrun/tools/make-dryrun-factory.py"
factory="$e2p4/android/src/org/motoprint/e2p4android/AndroidPhysicalFactory.kt"
python3 -I "$transform" --mode dryrun "$factory" "$TEST_DIR/dryrun.kt"
python3 -I "$transform" --mode print "$factory" "$TEST_DIR/print.kt"

python3 -I - "$factory" "$TEST_DIR/dryrun.kt" "$TEST_DIR/print.kt" <<'PY'
import sys
original, dry, real = (open(p, encoding='utf-8').read() for p in sys.argv[1:4])
assert real.count('bulkTransfer') == 1 and real.count('c.bulkTransfer(') == 1, 'G01: not exactly one call'
assert real.startswith(original) and 'DRY_RUN:' not in real, 'G01: factory changed'
marker = '\n// --- E2-P4-C: appended'
a, b = dry[dry.index(marker):].split('\n'), real[real.index(marker):].split('\n')
differ = [(x, y) for x, y in zip(a, b) if x != y]
assert len(a) == len(b) and len(differ) == 1, f'G01: compositions differ in {len(differ)} lines'
assert differ[0][1].replace(', writeTimeoutMs = 60_000', '') == differ[0][0], 'G01: not only the timeout'
PY
printf 'fun a() = c.send(x)\n' > "$TEST_DIR/zero.kt"
printf 'fun a() = c.bulkTransfer(x)\nfun b() = c.bulkTransfer(y)\n' > "$TEST_DIR/two.kt"
for bad in zero two; do
  if python3 -I "$transform" --mode print "$TEST_DIR/$bad.kt" "$TEST_DIR/$bad.out.kt" 2> "$TEST_DIR/$bad.log"; then die "G01: print mode accepted $bad"; fi
  grep -q 'expected exactly one bulkTransfer call' "$TEST_DIR/$bad.log"
  [[ ! -e "$TEST_DIR/$bad.out.kt" ]] || die "G01: output written for $bad"
done
echo 'G01 print mode: one bulkTransfer call, composition identical to dryrun except the timeout PASS'

# Output of the E2-P4-C generator at 15d7704, before it had modes. Changing the factory changes this hash.
reference=94280777a00a5af70c84c383674245b6c8bf7db16446d91565d760f9a1cf4151
printf '%s  %s\n' "$reference" "$TEST_DIR/dryrun.kt" | sha256sum -c --quiet || die 'G02: dryrun output differs from the reference'
echo "G02 dryrun output identical to the reference PASS ($reference)"

python3 -I "$dryrun/tools/audit-apk.py" --print --self-test
bash -n "$print/tools/build.sh"

echo '--- E2-P4-C suite (includes E2-P4)'
TEST_DIR="$TEST_DIR/c" bash "$dryrun/tools/test.sh"
