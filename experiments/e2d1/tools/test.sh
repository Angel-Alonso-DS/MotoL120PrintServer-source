#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${PRN_FILE:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd); root=$(cd "$project/.." && pwd)
mkdir "$TEST_DIR" "$TEST_DIR/spool"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -include-runtime "$root/e2c1/common/src/org/motoprint/e2c1/"*.kt "$root/e2c1/simulation/src/org/motoprint/e2c1/"*.kt "$root/e2c2c-r1/app/src/org/motoprint/e2c2cr1/OneShot.kt" "$project/app/src/org/motoprint/e2d1/ProfiledFake.kt" "$project/app/src/org/motoprint/e2d1/SimulatedPermission.kt" "$project/tests/ProfiledFakeTest.kt" -d "$TEST_DIR/tests.jar"
java -jar "$TEST_DIR/tests.jar" "$PRN_FILE" "$TEST_DIR/spool"
