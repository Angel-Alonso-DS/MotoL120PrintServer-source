#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${BUILD_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${ANDROID_SDK:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/.." && pwd)
mkdir "$BUILD_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$ANDROID_SDK/platforms/android-36.1/android.jar" -d "$BUILD_DIR/classes" "$project/common/src/org/motoprint/persistence/"*.kt "$project/android/src/org/motoprint/persistence/"*.kt
printf 'PASS compilación del adaptador Android contra android.jar 36.1 (no ejecución Android)\n'
