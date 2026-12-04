#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${ANDROID_JAR:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
root=$(cd "$project/.." && pwd)
mkdir "$TEST_DIR"
common="$root/e2c1/common/src/org/motoprint/e2c1/Core.kt"
gate="$root/e2c2c-r1/app/src/org/motoprint/e2c2cr1/OneShot.kt"
policy="$root/e2c2c-r1/app/src/org/motoprint/e2c2cr1/LifecyclePolicy.kt"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -include-runtime "$common" "$gate" "$policy" "$project/src/org/motoprint/e2p1/PhysicalUsb.kt" "$project/src/org/motoprint/e2p1/PhysicalJob.kt" "$project/tests/PhysicalTests.kt" -d "$TEST_DIR/tests.jar"
java -jar "$TEST_DIR/tests.jar"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$ANDROID_JAR" "$common" "$gate" "$policy" "$project/src/org/motoprint/e2p1/PhysicalUsb.kt" "$project/src/org/motoprint/e2p1/PhysicalJob.kt" "$project/android/src/org/motoprint/e2p1/AndroidPorts.kt" -d "$TEST_DIR/android-classes.jar"
printf 'Android adapter compiled against SDK stubs (no device).\n'
