#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${SQLITE_JDBC:?}" "${SLF4J_API:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
root=$(cd "$project/.." && pwd)
mkdir "$TEST_DIR"

integrated=(
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt
  "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt"
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt"
  "$root/e2p1/src/org/motoprint/e2p1/PhysicalUsb.kt"
  "$project/src/org/motoprint/e2p4/PhysicalAuthority.kt"
)

# Authority.kt is compiled only into the test jar, to build a foreign database (C07).
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime \
  "${integrated[@]}" \
  "$root/e2c2c-persistence/tests/org/motoprint/persistence/JdbcTestDriver.kt" \
  "$root/e2p3/authority/src/org/motoprint/e2p31/Authority.kt" \
  "$project/tests/org/motoprint/e2p4/PhysicalAuthorityTests.kt" -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e2p4.PhysicalAuthorityTestsKt

"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 "${integrated[@]}" -d "$TEST_DIR/integrated.jar"

reject_external() {
  local name=$1 expression=$2
  cat > "$TEST_DIR/$name.kt" <<END
import org.motoprint.e2p4.PhysicalAuthority
fun bypass() = $expression
END
  if "$KOTLIN_HOME/bin/kotlinc" -classpath "$TEST_DIR/integrated.jar" "$TEST_DIR/$name.kt" -d "$TEST_DIR/$name.jar" > "$TEST_DIR/$name.log" 2>&1; then
    echo "ERROR: private $name accessible to caller" >&2; exit 1
  fi
  if ! grep -qiE "cannot access .*$name.*private" "$TEST_DIR/$name.log"; then cat "$TEST_DIR/$name.log" >&2; exit 1; fi
  echo "External access to private $name: compilation rejected"
}
reject_external Capability 'PhysicalAuthority.Capability(TODO(), "nonce")'
reject_external CountedTransport 'PhysicalAuthority.CountedTransport(TODO(), TODO())'

jar tf "$TEST_DIR/integrated.jar" > "$TEST_DIR/integrated.list"
grep -q 'org/motoprint/e2p4/PhysicalAuthority.class' "$TEST_DIR/integrated.list"
if grep -qE 'Test|Mock|Fake|Injection|AndroidUsbPort|org/motoprint/e2p31/' "$TEST_DIR/integrated.list"; then
  echo 'ERROR: test or Android USB classes in integrated jar' >&2; exit 1
fi
echo 'Integrated artifact: no test classes and no AndroidUsbPort'
