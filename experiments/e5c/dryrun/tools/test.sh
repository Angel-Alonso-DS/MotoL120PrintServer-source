#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Host only: the queue transformer, the host identity check and the audit self-test. No Android SDK.
set -euo pipefail
: "${TEST_DIR:?}"
die() { echo "ERROR: $*" >&2; exit 1; }
tools=$(cd "$(dirname "$0")" && pwd)
project=$(cd "$tools/../.." && pwd)
experiments=$(cd "$project/.." && pwd)
mkdir "$TEST_DIR"
transform="$tools/make-dryrun-queue.py"
source_file="$experiments/e5b/android/src/org/motoprint/e5bandroid/AndroidLanQueue.kt"
python3 -I "$transform" "$source_file" "$TEST_DIR/AndroidLanQueue.kt"
# The dry-run output is what was rehearsed on the phone in E5-C2: it must not change.
printf '%s  %s\n' 5cf1462157557c28583e20b113adb8a96dbc88e9ed26213499869ec7bdd924e4 "$TEST_DIR/AndroidLanQueue.kt" | sha256sum -c --quiet \
  || die 'the dry-run output changed'
echo 'dry-run output identical to the reference SHA-256 PASS'
bash "$tools/check-host-identity.sh" "$TEST_DIR/AndroidLanQueue.kt" "$TEST_DIR/identity"
printf 'fun a() = c.send(x)\n' > "$TEST_DIR/zero.kt"
printf 'fun a() = c.bulkTransfer(x)\nfun b() = c.bulkTransfer(y)\n' > "$TEST_DIR/two.kt"
printf '// bulkTransfer\nfun a() = c.bulkTransfer(x)\n' > "$TEST_DIR/comment.kt"
for bad in zero two comment; do
  if python3 -I "$transform" "$TEST_DIR/$bad.kt" "$TEST_DIR/$bad.out.kt" 2> "$TEST_DIR/$bad.log"; then die "transformer accepted $bad"; fi
  grep -q 'expected exactly one bulkTransfer call' "$TEST_DIR/$bad.log"
  [[ ! -e "$TEST_DIR/$bad.out.kt" ]] || die "output written for $bad"
done
if python3 -I "$transform" "$source_file" "$project/dryrun/forbidden-output.kt" 2> "$TEST_DIR/tree.log"; then die 'transformer wrote into the source tree'; fi
grep -q 'outside the source tree' "$TEST_DIR/tree.log"
[[ ! -e "$project/dryrun/forbidden-output.kt" ]] || die 'file left in the source tree'
echo 'transformer refuses zero, two or commented calls and source-tree output PASS'
python3 -I "$tools/audit-apk.py" --self-test
bash -n "$tools/build.sh"
bash -n "$project/app/tools/build-apk.sh"
echo 'E5-C2 dry-run host checks PASS'
