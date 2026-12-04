#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?Set TEST_DIR to a new temporary directory}"
: "${KOTLIN_HOME:?Set Kotlin compiler root}"
: "${JAVA_HOME:?Set JDK root}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
mkdir "$TEST_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -include-runtime "$project/app/src/main/kotlin/org/motoprint/e2b/Diagnostic.kt" "$project/tests/DiagnosticTest.kt" -d "$TEST_DIR/tests.jar"
java -jar "$TEST_DIR/tests.jar"
