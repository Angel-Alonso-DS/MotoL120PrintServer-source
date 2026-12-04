#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?Directorio nuevo}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
mkdir "$TEST_DIR" "$TEST_DIR/spool"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -include-runtime "$project/common/src/org/motoprint/e2c1/"*.kt "$project/simulation/src/org/motoprint/e2c1/"*.kt "$project/tests/IntegrityRegression.kt" -d "$TEST_DIR/integrity.jar"
if [[ -n "${PRN_FILE:-}" ]]; then java -jar "$TEST_DIR/integrity.jar" "$TEST_DIR/spool" "$PRN_FILE"; else java -jar "$TEST_DIR/integrity.jar" "$TEST_DIR/spool"; fi
