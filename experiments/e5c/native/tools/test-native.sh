#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Host tests of the native part. GP_WORK is a directory built by e5a's build-gutenprint.sh.
set -euo pipefail
: "${GP_WORK:?}" "${TEST_DIR:?}" "${KOTLIN_HOME:?}" "${JAVA_HOME:?}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
die() { echo "ERROR: $*" >&2; exit 1; }
for tool in gcc python3 cmp; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
native=$(cd "$(dirname "$0")/.." && pwd)
experiments=$(cd "$native/../.." && pwd)
core="$experiments/e5a/native"
stage=$(cd "$GP_WORK/stage" && pwd)
export STP_DATA_PATH="$stage/share/gutenprint/5.3/xml"
mkdir "$TEST_DIR" "$TEST_DIR/work" "$TEST_DIR/jni-out"
flags=(-std=c99 -D_DEFAULT_SOURCE -g -O2 -Wall -Wextra -Werror -I"$stage/include" -I"$core" -I"$native")
libs=(-L"$stage/lib" -Wl,-rpath,"$stage/lib" -lgutenprint -lm)
gcc "${flags[@]}" -fsanitize=address,undefined -fno-sanitize-recover=all "$core/render_core.c" "$native/rgb_source.c" \
  "$native/tests/test_rgb_source.c" "${libs[@]}" -o "$TEST_DIR/test-asan"
ASAN_OPTIONS=detect_leaks=1 "$TEST_DIR/test-asan" "$TEST_DIR/work"

# The same JNI source as on the phone, built for the host, against img2prn with the same settings.
gcc "${flags[@]}" -shared -fPIC -Wno-unused-parameter -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
  "$native/e5c_jni.c" "$native/rgb_source.c" "$core/render_core.c" "${libs[@]}" -pthread -o "$TEST_DIR/libmotoprint.so"
gcc "${flags[@]}" "$core/render_core.c" "$experiments/e5a/tools/img2prn.c" "${libs[@]}" -o "$TEST_DIR/img2prn"
python3 -I - "$TEST_DIR" <<'PY'
import pathlib, sys
d = pathlib.Path(sys.argv[1]); w, h = 320, 200
data = bytes(v for y in range(h) for x in range(w) for v in (x * 255 // w, y * 255 // h, (x ^ y) & 255))
(d / 'in.rgb').write_bytes(data)
(d / 'in.ppm').write_bytes(b'P6\n%d %d\n255\n' % (w, h) + data)
PY
"$KOTLIN_HOME/bin/kotlinc" -jvm-target 1.8 -include-runtime "$native/kotlin/org/motoprint/e5c/NativeRender.kt" \
  "$experiments/e5c/tests/org/motoprint/e5c/JniCheck.kt" -d "$TEST_DIR/jni.jar"
java -cp "$TEST_DIR/jni.jar" org.motoprint.e5c.JniCheckKt "$TEST_DIR/libmotoprint.so" "$STP_DATA_PATH" \
  "$TEST_DIR/in.rgb" 320 200 "$TEST_DIR/jni-out"
"$TEST_DIR/img2prn" --set Quality=Standard --set ImageType=Photo --set MediaType=Plain --set PrintingMode=Color \
  "$TEST_DIR/in.ppm" "$TEST_DIR/img2prn.prn" 2>/dev/null
cmp "$TEST_DIR/img2prn.prn" "$TEST_DIR/jni-out/jni.prn" || die 'JNI output differs from img2prn'
echo 'N04 the JNI output is byte-identical to img2prn with the same profile PASS'
