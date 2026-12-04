#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${SQLITE_JDBC:?}" "${SLF4J_API:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd); root="$project/.."; core="$root/e2c2c-persistence"; e3a="$root/e3a-diagnostic"
mkdir "$TEST_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime "$core/common/src/org/motoprint/persistence/"*.kt "$core/tests/org/motoprint/persistence/JdbcTestDriver.kt" "$e3a/src/org/motoprint/e3a/SafeDiagnostics.kt" "$project/src/org/motoprint/sqliteprobe/ProbeCore.kt" "$project/tests/ProbeTests.kt" -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.sqliteprobe.ProbeTestsKt "$TEST_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -include-runtime "$core/common/src/org/motoprint/persistence/"*.kt "$e3a/src/org/motoprint/e3a/SafeDiagnostics.kt" "$e3a/src/org/motoprint/e3a/SafeAndroidSqlite.kt" "$project/tests/stubs/"*.kt "$project/tests/HandlerTests.kt" -d "$TEST_DIR/handler-tests.jar"
java -cp "$TEST_DIR/handler-tests.jar" org.motoprint.sqliteprobe.HandlerTestsKt "$TEST_DIR"
