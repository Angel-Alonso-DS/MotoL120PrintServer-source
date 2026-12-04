#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${BUILD_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}" "${ANDROID_JAR:?}" "${ANDROID_BUILD_TOOLS:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
project=$(cd "$(dirname "$0")/../.." && pwd); root="$project/.."
mkdir "$BUILD_DIR"
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -classpath "$ANDROID_JAR" -include-runtime \
  "$root/e2c2c-persistence/common/src/org/motoprint/persistence/"*.kt \
  "$root/e2c2c-persistence/android/src/org/motoprint/persistence/AndroidSqlDriver.kt" \
  "$root/e2c1/common/src/org/motoprint/e2c1/Core.kt" \
  "$project/src/org/motoprint/e2p3/SimulatedCoordinator.kt" \
  "$project/custody/src/org/motoprint/e2p32/Custody.kt" \
  "$project/authority/src/org/motoprint/e2p31/"*.kt \
  "$project/android/src/org/motoprint/e2p3android/"*.kt -d "$BUILD_DIR/android-components.jar"
if jar tf "$BUILD_DIR/android-components.jar" | rg -q 'org/motoprint/e2p1/|JdbcTestDriver|InjectionTests|test.support'; then echo 'forbidden host/test classes' >&2; exit 1; fi
if javap -classpath "$BUILD_DIR/android-components.jar" -verbose org.motoprint.e2p31.Authority org.motoprint.e2p32.Custody org.motoprint.persistence.AndroidSqlDriver org.motoprint.e2p3android.AndroidStores | rg -q 'java/sql/|org/sqlite/'; then echo 'JDBC dependency in integrated component' >&2; exit 1; fi
if javap -classpath "$BUILD_DIR/android-components.jar" -p org.motoprint.e2p31.Authority | rg -q 'runPhysicalWithPortsForTest|UsbPermissionPort|PhysicalUsbTransport'; then echo 'injection API found' >&2; exit 1; fi
if javap -classpath "$BUILD_DIR/android-components.jar" -p org.motoprint.e2p3android.IsolatedUsb | rg -q 'UsbManager|UsbDevice|Adapter'; then echo 'USB adapter entry exposed' >&2; exit 1; fi
cat > "$BUILD_DIR/ExternalUsb.kt" <<'END'
package outside
import org.motoprint.e2p3android.IsolatedUsb
fun bypass() = IsolatedUsb.Adapter(null, null)
END
if "$KOTLIN_HOME/bin/kotlinc" -classpath "$BUILD_DIR/android-components.jar:$ANDROID_JAR" "$BUILD_DIR/ExternalUsb.kt" -d "$BUILD_DIR/external.jar" > "$BUILD_DIR/external.log" 2>&1; then echo 'private Android USB adapter accessible' >&2; exit 1; fi
if ! rg -qi 'private|internal' "$BUILD_DIR/external.log"; then cat "$BUILD_DIR/external.log" >&2; exit 1; fi
mkdir "$BUILD_DIR/dex"
bash "$ANDROID_BUILD_TOOLS/d8" --min-api 24 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" "$BUILD_DIR/android-components.jar"
echo 'Android component compile, separation and dex min-api 24 PASS'
