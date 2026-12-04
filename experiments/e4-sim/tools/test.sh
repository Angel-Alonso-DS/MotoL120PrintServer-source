#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${SQLITE_JDBC:?}" "${SLF4J_API:?}" "${PRN_FILE:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd); root="$project/.."; core="$root/e2c2c-persistence"
mkdir "$TEST_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$SQLITE_JDBC:$SLF4J_API" -include-runtime "$core/common/src/org/motoprint/persistence/"*.kt "$core/tests/org/motoprint/persistence/JdbcTestDriver.kt" "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" "$root/e2c1/simulation/src/org/motoprint/e2c1/FakeUsbTransport.kt" "$root/e2c2c-r2/app/src/org/motoprint/e2c2cr2/ProfiledFake.kt" "$project/src/org/motoprint/e4sim/SimulationCoordinator.kt" "$project/tests/CoordinatorTests.kt" "$project/tests/MemoryProbe.kt" -d "$TEST_DIR/tests.jar"
java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e4sim.CoordinatorTestsKt "$PRN_FILE" "$TEST_DIR"

java -cp "$TEST_DIR/tests.jar:$SQLITE_JDBC:$SLF4J_API" org.motoprint.e4sim.MemoryProbeKt "$PRN_FILE" "$TEST_DIR"
