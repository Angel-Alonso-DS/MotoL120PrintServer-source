#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Host tests of the core and of img2prn. GP_WORK is a directory built by build-gutenprint.sh.
set -euo pipefail
: "${GP_WORK:?}" "${TEST_DIR:?}"
die() { echo "ERROR: $*" >&2; exit 1; }
for tool in gcc python3 magick cmp; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
project=$(cd "$(dirname "$0")/.." && pwd)
stage=$(cd "$GP_WORK/stage" && pwd)
export STP_DATA_PATH="$stage/share/gutenprint/5.3/xml"
mkdir "$TEST_DIR"

flags=(-std=c99 -D_DEFAULT_SOURCE -g -O2 -Wall -Wextra -Werror -I"$stage/include" -I"$project/native")
libs=(-L"$stage/lib" -Wl,-rpath,"$stage/lib" -lgutenprint -lm)
gcc "${flags[@]}" -fsanitize=address,undefined -fno-sanitize-recover=all "$project/native/render_core.c" \
  "$project/tests/test_render_core.c" "${libs[@]}" -o "$TEST_DIR/test-asan"
gcc "${flags[@]}" "$project/native/render_core.c" "$project/tests/test_render_core.c" "${libs[@]}" -o "$TEST_DIR/test-plain"
gcc "${flags[@]}" "$project/native/render_core.c" "$project/tools/img2prn.c" "${libs[@]}" -o "$TEST_DIR/img2prn"

# Negative control: a leak must make the sanitizer build fail here, or "no leaks" would mean nothing.
printf '#include <stdlib.h>\nvoid *volatile p;\nint main(void) { p = malloc(100); p = 0; return 0; }\n' > "$TEST_DIR/leak.c"
gcc "${flags[@]}" -fsanitize=address "$TEST_DIR/leak.c" -o "$TEST_DIR/leak"
if ASAN_OPTIONS=detect_leaks=1 "$TEST_DIR/leak" 2> "$TEST_DIR/leak.log"; then die 'LeakSanitizer did not report a deliberate leak'; fi
grep -q 'LeakSanitizer: detected memory leaks' "$TEST_DIR/leak.log" || die 'the deliberate leak failed for another reason'
echo 'negative control: a deliberate leak is detected'

echo '--- AddressSanitizer, LeakSanitizer and UBSan'
ASAN_OPTIONS=detect_leaks=1 "$TEST_DIR/test-asan"
echo '--- plain build'
"$TEST_DIR/test-plain"

echo '--- img2prn and to-ppm.sh'
magick -size 90x120 gradient:red-blue -depth 8 "$TEST_DIR/in.png"
bash "$project/tools/to-ppm.sh" "$TEST_DIR/in.png" "$TEST_DIR/in.ppm"
"$TEST_DIR/img2prn" --set Quality=Draft "$TEST_DIR/in.ppm" "$TEST_DIR/a.prn"
"$TEST_DIR/img2prn" --set Quality=Draft "$TEST_DIR/in.ppm" "$TEST_DIR/b.prn" 2>/dev/null
cmp "$TEST_DIR/a.prn" "$TEST_DIR/b.prn"
refused() {
  local name=$1; shift
  if "$TEST_DIR/img2prn" "$@" 2> "$TEST_DIR/$name.log"; then die "img2prn accepted: $name"; fi
}
refused existing "$TEST_DIR/in.ppm" "$TEST_DIR/a.prn"
cmp "$TEST_DIR/a.prn" "$TEST_DIR/b.prn" || die 'an existing output was touched'
head -c 200 "$TEST_DIR/in.ppm" > "$TEST_DIR/truncated.ppm"
refused truncated "$TEST_DIR/truncated.ppm" "$TEST_DIR/truncated.prn"
refused png "$TEST_DIR/in.png" "$TEST_DIR/png.prn"
printf 'P6\n0 10\n255\n' > "$TEST_DIR/zero.ppm"
refused zero "$TEST_DIR/zero.ppm" "$TEST_DIR/zero.prn"
refused option --set Quality=Sublime "$TEST_DIR/in.ppm" "$TEST_DIR/option.prn"
for name in truncated png zero option; do [[ ! -e "$TEST_DIR/$name.prn" ]] || die "output left behind: $name"; done
echo 'img2prn: deterministic; existing, truncated, non-PPM, empty and bad-option inputs refused PASS'
"$TEST_DIR/img2prn" --list-options > "$TEST_DIR/options.txt"
grep -q '^Quality type=string_list' "$TEST_DIR/options.txt"
echo "list-options: $(head -1 "$TEST_DIR/options.txt")"
echo 'E5-A host tests PASS'
