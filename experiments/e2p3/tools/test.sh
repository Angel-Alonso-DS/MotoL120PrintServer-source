#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${SQLITE_JDBC:?}" "${SLF4J_API:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
root="$project/.."
mkdir "$TEST_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/tests/org/motoprint/persistence/JdbcTestDriver.kt" \
  "$project/src/org/motoprint/e2p3/"*.kt "$project/tests/org/motoprint/e2p3/"*.kt -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e2p3.CoordinatorTestsKt
