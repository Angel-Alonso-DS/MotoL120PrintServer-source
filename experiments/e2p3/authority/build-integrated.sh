#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${OUTPUT_JAR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")" && pwd); root="$project/../.."
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2p3/src/org/motoprint/e2p3/SimulatedCoordinator.kt" \
  "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$project/src/org/motoprint/e2p31/"*.kt -d "$OUTPUT_JAR"
