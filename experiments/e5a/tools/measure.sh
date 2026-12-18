#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Measurement matrix on the host: size, SHA-256, time, peak memory, determinism and parse-escp2 per case.
# Host timings do not predict the phone. GP_WORK is a directory built by build-gutenprint.sh.
set -euo pipefail
: "${GP_WORK:?}" "${WORK_DIR:?}"
export LC_ALL=C
die() { echo "ERROR: $*" >&2; exit 1; }
for tool in gcc python3 sha256sum stat cmp grep sed sort uniq; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
time_bin=$(type -P time) || die 'missing tool: GNU time'
"$time_bin" --version 2>&1 | grep -q 'GNU' || die 'time is not GNU time'
project=$(cd "$(dirname "$0")/.." && pwd)
stage=$(cd "$GP_WORK/stage" && pwd)
parser=$(cd "$GP_WORK/gutenprint-5.3.5/test" && pwd)/parse-escp2
[[ -x "$parser" ]] || die 'parse-escp2 not found in GP_WORK'
export STP_DATA_PATH="$stage/share/gutenprint/5.3/xml"
mkdir "$WORK_DIR"
work=$(cd "$WORK_DIR" && pwd)

gcc -std=c99 -D_DEFAULT_SOURCE -O2 -Wall -Wextra -Werror -I"$stage/include" -I"$project/native" \
  "$project/native/render_core.c" "$project/tools/img2prn.c" -L"$stage/lib" -Wl,-rpath,"$stage/lib" -lgutenprint -lm -o "$work/img2prn"
python3 -I "$project/tools/make-test-images.py" "$work/images"

echo "host: $(uname -m), $(nproc) cpus, $(gcc --version | head -1); single-threaded renders"
"$time_bin" -f 'peak RSS of img2prn --list-options (library and XML, no image): %M kB' -o "$work/base.time" "$work/img2prn" --list-options > /dev/null
cat "$work/base.time"
echo 'fixed settings: PageSize=Letter MediaType=Plain PrintingMode=Color'
echo '| image | Quality | ImageType | dpi | rot/passes | PRN bytes | time s (run 1, run 2) | peak RSS kB | identical | raster cmds by colour id | Job end | SHA-256 |'
echo '|---|---|---|---|---|---:|---:|---:|---|---|---|---|'

measure() {
  local image=$1 quality=$2 type=$3 run info colours end bytes hash
  local args=(--set MediaType=Plain --set PrintingMode=Color --set "Quality=$quality" --set "ImageType=$type")
  # Extra img2prn options, word-split on purpose: MEASURE_ARGS='--top-margin 0' reproduces the matrix of E5-A.
  # shellcheck disable=SC2206
  args+=(${MEASURE_ARGS:-})
  for run in 1 2; do
    "$time_bin" -f '%e %M' -o "$work/time$run" "$work/img2prn" "${args[@]}" "$work/images/$image.ppm" "$work/out$run.prn" 2> "$work/info$run"
  done
  cmp -s "$work/out1.prn" "$work/out2.prn" || die "$image $quality: two runs differ"
  "$parser" -v < "$work/out1.prn" > "$work/parse.out" 2> "$work/parse.err" || die "$image $quality: parse-escp2 failed"
  [[ ! -s "$work/parse.err" ]] || die "$image $quality: parse-escp2 wrote to stderr"
  colours=$(sed -n 's/^[0-9a-f]*  1b  i \([0-9a-f][0-9a-f]\) .*/\1/p' "$work/parse.out" | sort | uniq -c | while read -r n id; do printf '%s:%s ' "$id" "$n"; done)
  [[ -n $colours ]] || die "$image $quality: no raster commands"
  end=$(grep -c '(Job end)' "$work/parse.out") || die "$image $quality: no job end"
  info=$(cat "$work/info1")
  bytes=$(stat -c %s "$work/out1.prn")
  hash=$(sha256sum "$work/out1.prn"); hash=${hash%% *}
  read -r t1 m1 < "$work/time1"; read -r t2 m2 < "$work/time2"
  echo "| $image | $quality | $type | $(sed 's/.* dpi=\([^ ]*\).*/\1/' <<<"$info") | $(sed 's/.* rotated=\([01]\) passes=\([0-9]*\).*/\1\/\2/' <<<"$info") | $bytes | $t1, $t2 | $((m1 > m2 ? m1 : m2)) | yes | ${colours% } | $end | $hash |"
  rm "$work/out1.prn" "$work/out2.prn" "$work/parse.out"
}

# Lowest, standard and high resolutions the driver offers, for every image; noise-letter bounds the size.
for image in camera portrait small noise-letter; do
  for quality in Economy Standard High Photo; do measure "$image" "$quality" Photo; done
done
# For comparison: the intermediate 360 dpi preset and the driver's default ImageType.
measure camera Draft Photo
measure camera Standard TextGraphics
echo 'E5-A measurement matrix complete'
