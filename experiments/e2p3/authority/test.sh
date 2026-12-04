#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${SQLITE_JDBC:?}" "${SLF4J_API:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")" && pwd)
root="$project/../.."
mkdir "$TEST_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/tests/org/motoprint/persistence/JdbcTestDriver.kt" \
  "$root/e2p3/src/org/motoprint/e2p3/SimulatedCoordinator.kt" \
  "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$project/src/org/motoprint/e2p31/"*.kt "$project/tests/org/motoprint/e2p31/"*.kt -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e2p31.AuthorityTestsKt
cat > "$TEST_DIR/External.kt" <<'END'
import org.motoprint.e2p31.Authority
fun bypass() = Authority.PrivatePhysicalBackend("mock-epson")
END
if "$KOTLIN_HOME/bin/kotlinc" -classpath "$TEST_DIR/tests.jar" "$TEST_DIR/External.kt" -d "$TEST_DIR/external.jar" > "$TEST_DIR/external.log" 2>&1; then
  echo "ERROR: backend private accessible to caller" >&2; exit 1
fi
if ! rg -qi 'private' "$TEST_DIR/external.log"; then cat "$TEST_DIR/external.log" >&2; exit 1; fi
echo "External access to private backend: compilation rejected"
OUTPUT_JAR="$TEST_DIR/integrated.jar" "$project/build-integrated.sh"
if jar tf "$TEST_DIR/integrated.jar" | rg -q 'org/motoprint/e2p1/|Injection'; then echo 'Unexpected test/USB port classes' >&2; exit 1; fi
if javap -classpath "$TEST_DIR/integrated.jar" -p org.motoprint.e2p31.Authority | rg -q 'runPhysicalWithPortsForTest|UsbPermissionPort|PhysicalUsbTransport|IntegratedPhysicalTransport'; then echo 'Unexpected injection API' >&2; exit 1; fi
cat > "$TEST_DIR/ExternalInjection.kt" <<'END'
import org.motoprint.e2p31.Authority
fun bypass(a: Authority) = a.runPhysicalWithPortsForTest(null, null, null)
END
if "$KOTLIN_HOME/bin/kotlinc" -classpath "$TEST_DIR/integrated.jar" "$TEST_DIR/ExternalInjection.kt" -d "$TEST_DIR/external-injection.jar" > "$TEST_DIR/external-injection.log" 2>&1; then echo 'Injection API accessible' >&2; exit 1; fi
if ! rg -qi 'unresolved reference.*runPhysicalWithPortsForTest' "$TEST_DIR/external-injection.log"; then cat "$TEST_DIR/external-injection.log" >&2; exit 1; fi
echo 'Integrated artifact: no injection API or E2-P1 port classes'
python3 - "$project/src/org/motoprint/e2p31/Authority.kt" "$project/test-support/PhysicalInjection.kt.inc" "$TEST_DIR/TestAuthority.kt" <<'PY'
import sys
source=open(sys.argv[1]).read(); fragment=open(sys.argv[2]).read()
marker='    /** Observation only; never mutates another instance'
assert source.count(marker)==1
source=source.replace('import org.motoprint.e2c1.*', 'import org.motoprint.e2c1.*\nimport org.motoprint.e2p1.*')
source=source.replace(marker, fragment+'\n'+marker)
open(sys.argv[3], 'w').write(source)
PY
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/tests/org/motoprint/persistence/JdbcTestDriver.kt" \
  "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" "$root/e2p1/src/org/motoprint/e2p1/PhysicalUsb.kt" \
  "$TEST_DIR/TestAuthority.kt" "$project/test-support/InjectionTests.kt" "$project/test-support/MatrixTests.kt" -d "$TEST_DIR/injection-tests.jar"
java -cp "$TEST_DIR/injection-tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e2p31.InjectionTestsKt

if [[ "${SKIP_MATRIX:-0}" != 1 ]]; then
  java -cp "$TEST_DIR/injection-tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e2p31.MatrixTestsKt
fi
