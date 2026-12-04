#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${SQLITE_JDBC:?}" "${SLF4J_API:?}" "${PRN_FILE:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
core="$project/../e2c2c-persistence"
mkdir "$TEST_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime "$core/common/src/org/motoprint/persistence/"*.kt "$core/tests/org/motoprint/persistence/JdbcTestDriver.kt" "$project/src/org/motoprint/e3a/Continuity.kt" "$project/src/org/motoprint/e3a/ProcessLease.kt" "$project/src/org/motoprint/e3a/SafeDiagnostics.kt" "$project/src/org/motoprint/e3a/FlowControl.kt" "$project/src/org/motoprint/e3a/DiagnosticRunner.kt" "$project/src/org/motoprint/e3a/Journal.kt" "$project/tests/DiagnosticTests.kt" "$project/tests/LeaseChild.kt" -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e3a.DiagnosticTestsKt "$PRN_FILE" "$TEST_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -include-runtime "$core/common/src/org/motoprint/persistence/"*.kt "$project/src/org/motoprint/e3a/Continuity.kt" "$project/src/org/motoprint/e3a/SafeDiagnostics.kt" "$project/src/org/motoprint/e3a/AndroidInventory.kt" "$project/src/org/motoprint/e3a/ProcessLease.kt" "$project/src/org/motoprint/e3a/SessionDatabase.kt" "$project/tests/continuity-stubs/"*.kt "$project/tests/ContinuityAndroidTests.kt" -d "$TEST_DIR/continuity-tests.jar"
java -cp "$TEST_DIR/continuity-tests.jar" org.motoprint.e3a.ContinuityAndroidTestsKt "$TEST_DIR"
