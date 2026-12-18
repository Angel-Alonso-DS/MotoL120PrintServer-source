#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Host only: the server over the real queue (JDBC, mock USB port, fake renderer) and the native part.
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${SQLITE_JDBC:?}" "${SLF4J_API:?}" "${GP_WORK:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
die() { echo "ERROR: $*" >&2; exit 1; }
for tool in jar java; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
project=$(cd "$(dirname "$0")/.." && pwd)
root=$(cd "$project/.." && pwd)
mkdir "$TEST_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/tests/org/motoprint/persistence/JdbcTestDriver.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$root/e2p4/src/org/motoprint/e2p4/UsbContracts.kt" "$root/e2p4/src/org/motoprint/e2p4/UsbHostFacade.kt" \
  "$root/e5b/src/org/motoprint/e5b/"*.kt "$project/server/src/org/motoprint/e5c/"*.kt \
  "$project/tests/org/motoprint/e5c/ServerTests.kt" -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e5c.ServerTestsKt 2> "$TEST_DIR/server.stderr" \
  || { cat "$TEST_DIR/server.stderr" >&2; die 'server tests failed'; }
# Only the JVM and SLF4J notices are expected on stderr: no thread may have died with an exception.
if grep -q 'Exception' "$TEST_DIR/server.stderr"; then cat "$TEST_DIR/server.stderr" >&2; die 'exception on stderr'; fi

echo '--- native'
TEST_DIR="$TEST_DIR/native" GP_WORK="$GP_WORK" bash "$project/native/tools/test-native.sh"
echo 'E5-C1 host tests PASS'
