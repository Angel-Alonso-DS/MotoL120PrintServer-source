#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Component jar and dex only: no APK, no signing, no USB port implementation.
set -euo pipefail
: "${BUILD_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${ANDROID_JAR:?}" "${ANDROID_BUILD_TOOLS:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/../.." && pwd)
root=$(cd "$project/.." && pwd)
mkdir "$BUILD_DIR"
jar_file="$BUILD_DIR/e2p4-components.jar"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$ANDROID_JAR" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/android/src/org/motoprint/persistence/AndroidSqlDriver.kt" \
  "$root/e2p3/custody/src/org/motoprint/e2p32/Custody.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$root/e2p1/src/org/motoprint/e2p1/PhysicalUsb.kt" \
  "$project/src/org/motoprint/e2p4/PhysicalAuthority.kt" -d "$jar_file"

jar tf "$jar_file" > "$BUILD_DIR/classes.list"
if grep -qE 'JdbcTestDriver|PhysicalAuthorityTests|AndroidUsbPort|AndroidConnection' "$BUILD_DIR/classes.list"; then
  echo 'ERROR: test or real USB port classes in jar' >&2; exit 1
fi
mapfile -t classes < <(sed -n 's/^\(org\/motoprint\/.*\)\.class$/\1/p' "$BUILD_DIR/classes.list" | tr / .)
[[ ${#classes[@]} -gt 0 ]]
javap -classpath "$jar_file" -p -verbose "${classes[@]}" > "$BUILD_DIR/javap.txt"
if grep -qE 'android/hardware|android\.hardware|AndroidUsbPort' "$BUILD_DIR/javap.txt"; then
  echo 'ERROR: Android USB reference in jar' >&2; exit 1
fi
if grep -qE 'java/sql/|org/sqlite/' "$BUILD_DIR/javap.txt"; then echo 'ERROR: JDBC dependency in jar' >&2; exit 1; fi
# No constructible real port: the only implementer is the private decorator over a caller-supplied port.
javap -classpath "$jar_file" -p "${classes[@]}" > "$BUILD_DIR/signatures.txt"
ports=$(grep -E '(class|interface) .*(implements|extends) .*org\.motoprint\.e2p1\.Usb(Permission|Connection)Port' "$BUILD_DIR/signatures.txt" || true)
if [[ -n $ports ]] && grep -qvE 'org\.motoprint\.e2p4\.PhysicalAuthority\$CountedTransport\$' <<<"$ports"; then
  echo 'ERROR: USB port implementation or factory in jar:' >&2; echo "$ports" >&2; exit 1
fi
if grep -E '\);$' "$BUILD_DIR/signatures.txt" | grep -qE '(public|protected) .*static .*org\.motoprint\.e2p1\.Usb(Permission|Connection)Port [A-Za-z_$]+\('; then
  echo 'ERROR: USB port factory in jar' >&2; exit 1
fi

mkdir "$BUILD_DIR/dex"
bash "$ANDROID_BUILD_TOOLS/d8" --min-api 24 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" "$jar_file"
echo 'E2-P4-A component compile, separation and dex min-api 24 PASS'
