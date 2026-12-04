#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
mkdir "$TEST_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -include-runtime "$project/app/src/org/motoprint/e2c2c/OneShot.kt" "$project/app/src/org/motoprint/e2c2c/ReportExport.kt" "$project/tests/OneShotTest.kt" -d "$TEST_DIR/tests.jar"
java -jar "$TEST_DIR/tests.jar"
