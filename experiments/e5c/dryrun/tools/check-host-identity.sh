#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Usage: check-host-identity.sh [--print] GENERATED_QUEUE NEW_WORK_DIR
# The AndroidUsbHost class block of the generated file must be the one that printed in E2-P4-D, whitespace
# included, except for one line: the bulk transfer, replaced by the DRY_RUN exception. With --print it must be
# identical, with no exception. Extraction as in E5-B.
set -euo pipefail
mode=dryrun
if [[ ${1:-} == --print ]]; then mode=print; shift; fi
generated=${1:?} work=${2:?}
die() { echo "ERROR: $*" >&2; exit 1; }
for tool in awk sed diff cmp grep; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
root=$(cd "$(dirname "$0")/../../.." && pwd)
original="$root/e2p4/android/src/org/motoprint/e2p4android/AndroidPhysicalFactory.kt"
mkdir "$work"
host_block() {
  awk -v declaration='^([a-z]+ )*class AndroidUsbHost([^A-Za-z0-9_]|$)' '
    !found && $0 ~ declaration { found = 1 }
    found && !closed {
      print
      line = $0
      opens = gsub(/[{]/, "", line); closes = gsub(/[}]/, "", line)
      depth += opens - closes
      if (opens > 0) started = 1
      if (started && depth <= 0) { closed = 1; last = $0 }
    }
    END { if (!closed || depth != 0 || last != "}") exit 1 }
  ' "$1"
}
extract() {
  host_block "$original" > "$work/original.kt" || die 'could not extract the original host'
  host_block "$1" > "$work/candidate.kt"
}
# 0: identical; 1: anything else.
identical() {
  extract "$1" || return 1
  diff "$work/original.kt" "$work/candidate.kt" > "$work/host.diff"
}
# 0: exactly the expected line differs; 1: anything else.
one_line() {
  extract "$1" || return 1
  local status=0
  diff "$work/original.kt" "$work/candidate.kt" > "$work/host.diff" || status=$?
  [[ $status == 1 ]] || return 1
  [[ $(wc -l < "$work/host.diff") == 4 ]] || return 1
  sed -n 1p "$work/host.diff" | grep -qE '^[0-9]+c[0-9]+$' || return 1
  sed -n 2p "$work/host.diff" | grep -qE '^< +c\.bulkTransfer\(' || return 1
  sed -n 4p "$work/host.diff" | grep -qE '^> +throw TransportException\(ErrorCode\.WRITE, "DRY_RUN: ' || return 1
}
check=one_line
[[ $mode == print ]] && check=identical
$check "$generated" || { cat "$work/host.diff" >&2 || true; die "the generated host is not the expected one for $mode"; }
# Self-test: one more changed character, and the other mode's host, must both be rejected.
sed 's/return manager\.hasPermission(d)/return  manager.hasPermission(d)/' "$generated" > "$work/mutant.kt"
! cmp -s "$generated" "$work/mutant.kt" || die 'self-test: the probe change was not applied'
! $check "$work/mutant.kt" || die 'self-test: a one-character change was not detected'
if [[ $mode == print ]]; then
  sed 's/c\.bulkTransfer(.*$/throw TransportException(ErrorCode.WRITE, "DRY_RUN: x")/' "$generated" > "$work/other.kt"
  ! cmp -s "$generated" "$work/other.kt" || die 'self-test: the dry-run probe was not applied'
  ! identical "$work/other.kt" || die 'self-test: a host without its transfer was accepted'
  echo 'USB host identical to the E2-P4 original, no line excepted; self-test rejects any difference'
else
  ! one_line "$original" || die 'self-test: an unchanged host was accepted'
  echo 'USB host identical to the E2-P4 original except the transfer line; self-test rejects other differences'
fi
