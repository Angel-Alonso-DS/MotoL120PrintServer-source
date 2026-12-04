#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${E0_WORK:?Set E0_WORK to verified E0 directory}"
: "${E1A_WORK:?Set E1A_WORK to E1-A library-only directory}"
: "${TEST_DIR:?Set TEST_DIR to a new temporary directory}"
project=$(cd "$(dirname "$0")/.." && pwd)
mkdir "$TEST_DIR"
python3 "$project/tools/prepare-testpattern.py" "$E1A_WORK/gutenprint-5.3.5/src/testpattern" "$TEST_DIR/native-src"
gcc -std=c99 -D_POSIX_C_SOURCE=200809L -DHAVE_CONFIG_H -I"$TEST_DIR/native-src" -I"$E0_WORK/gutenprint-5.3.5" -I"$E0_WORK/gutenprint-5.3.5/include" -I"$E0_WORK/stage/include" \
  "$project/tools/test-host.c" "$TEST_DIR/native-src/testpatterny.c" "$TEST_DIR/native-src/testpatternl.c" -L"$E0_WORK/stage/lib" -Wl,-rpath,"$E0_WORK/stage/lib" -lgutenprint -lm -o "$TEST_DIR/test-host"
"$TEST_DIR/test-host" "$project/../../docs/research/e0-evidencia/l120.pattern" "$TEST_DIR/first.prn" "$TEST_DIR/second.prn"
for file in "$TEST_DIR/first.prn" "$TEST_DIR/second.prn"; do
  printf '%s  %s\n' '75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e' "$file"
done | sha256sum -c -
cmp "$TEST_DIR/first.prn" "$TEST_DIR/second.prn"
