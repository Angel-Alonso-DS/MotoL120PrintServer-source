#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Host only: the generator in print mode, the host identity, the composition and the print audit's self-test.
set -euo pipefail
: "${TEST_DIR:?}"
die() { echo "ERROR: $*" >&2; exit 1; }
tools=$(cd "$(dirname "$0")" && pwd)
project=$(cd "$tools/../.." && pwd)
experiments=$(cd "$project/.." && pwd)
shared="$project/dryrun/tools"
mkdir "$TEST_DIR"
transform="$shared/make-dryrun-queue.py"
source_file="$experiments/e5b/android/src/org/motoprint/e5bandroid/AndroidLanQueue.kt"
python3 -I "$transform" --mode print "$source_file" "$TEST_DIR/print.kt"
[[ $(grep -cE 'c\.bulkTransfer\(' "$TEST_DIR/print.kt") == 1 ]] || die 'G01: expected exactly one bulkTransfer call'
grep -qF 'writeTimeoutMs = 60_000' "$TEST_DIR/print.kt" || die 'G01: the write timeout is not set'
echo 'G01 print mode keeps the only bulkTransfer call and sets the 60 s write timeout PASS'
bash "$shared/check-host-identity.sh" --print "$TEST_DIR/print.kt" "$TEST_DIR/identity"
python3 -I "$transform" "$source_file" "$TEST_DIR/dryrun.kt"
python3 -I "$tools/check-composition.py" "$TEST_DIR/dryrun.kt" "$TEST_DIR/print.kt"
printf 'val q = FacadeUsbPort(host))\nfun a() = c.send(x)\n' > "$TEST_DIR/zero.kt"
printf 'val q = FacadeUsbPort(host))\nfun a() = c.bulkTransfer(x)\nfun b() = c.bulkTransfer(y)\n' > "$TEST_DIR/two.kt"
printf 'val q = FacadeUsbPort(host))\n// bulkTransfer\nfun a() = c.bulkTransfer(x)\n' > "$TEST_DIR/comment.kt"
printf 'fun a() = c.bulkTransfer(x)\n' > "$TEST_DIR/uncomposed.kt"
for bad in zero two comment uncomposed; do
  if python3 -I "$transform" --mode print "$TEST_DIR/$bad.kt" "$TEST_DIR/$bad.out.kt" 2> "$TEST_DIR/$bad.log"; then die "G02: transformer accepted $bad"; fi
  grep -q 'expected exactly one' "$TEST_DIR/$bad.log"
  [[ ! -e "$TEST_DIR/$bad.out.kt" ]] || die "G02: output written for $bad"
done
if python3 -I "$transform" --mode other "$source_file" "$TEST_DIR/other.kt" 2> "$TEST_DIR/mode.log"; then die 'G02: unknown mode accepted'; fi
echo 'G02 print mode refuses zero, two or commented calls, a missing composition and unknown modes PASS'
variant() { grep -qE "^ +const val JOBS_PER_SESSION = $2$" "$project/$1/app/variant/Variant.kt" || die "G03: unexpected jobs per session in $1"; }
variant print 1
variant dryrun 'Int\.MAX_VALUE'
grep -qF 'AndroidLanServerFactory.create(app, intent, Variant.JOBS_PER_SESSION,' "$project/app/src/org/motoprint/e5c/app/SessionHolder.kt" \
  || die 'G03: the app does not pass the limit of its variant'
echo 'G03 one job per session in the print app, no limit in the rehearsal PASS'
# What identifies the build on the phone and in the audit of build-apk.sh: the same values in manifest, screen and script.
manifest="$project/print/app/AndroidManifest.xml"
grep -qF 'package="org.motoprint.e5c.print" android:versionCode="2" android:versionName="0.2-e5e"' "$manifest" || die 'G04: package, versionCode or versionName'
grep -qF 'android:label="E5-E Impresión LAN"' "$manifest" || die 'G04: label'
grep -qF 'const val HEADER = "E5-E IMPRESIÓN REAL POR LAN — MARGEN SUPERIOR 3 MM — 1 HOJA CARTA — PARADA: APAGAR LA L120"' "$project/print/app/variant/Variant.kt" || die 'G04: header'
grep -qF "label='E5-E Impresión LAN'; version_code=2; version_name=0.2-e5e;" "$project/app/tools/build-apk.sh" || die 'G04: the build script does not audit these values'
grep -qF 'versionCode='"'"'$version_code'"'"' versionName' "$project/app/tools/build-apk.sh" || die 'G04: the build script does not check the versionCode'
echo 'G04 print manifest, header and audit agree: versionCode 2, 0.2-e5e, E5-E Impresión LAN PASS'
python3 -I "$shared/audit-apk.py" --print --self-test
bash -n "$tools/build.sh"
bash -n "$project/app/tools/build-apk.sh"
echo 'E5-E print host checks PASS'
