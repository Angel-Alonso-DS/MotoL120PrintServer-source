#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?Choose a new directory}" "${JAVA_HOME:?Set JDK root}"
root=$(cd "$(dirname "$0")/.." && pwd)
mkdir "$TEST_DIR"
"$JAVA_HOME/bin/javac" --release 8 -d "$TEST_DIR" "$root/app/src/org/motoprint/e2p2/Diagnostic.java" "$root/tests/DiagnosticTests.java"
"$JAVA_HOME/bin/java" -cp "$TEST_DIR" org.motoprint.e2p2.DiagnosticTests
