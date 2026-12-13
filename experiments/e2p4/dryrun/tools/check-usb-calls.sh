#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Usage: check-usb-calls.sh CLASSES_JAR HOST_CLASS ACTIVITY_CLASS NEW_WORK_DIR
# openDevice, claimInterface, releaseInterface and requestPermission of android/hardware/usb may only be
# referenced by HOST_CLASS; getDeviceList only by HOST_CLASS and ACTIVITY_CLASS.
set -euo pipefail
jar_file=$(realpath "${1:?}") host=${2:?} activity=${3:?} work=${4:?}
die() { echo "ERROR: $*" >&2; exit 1; }
# Negative check: passes only when grep ran and found nothing.
forbid() {
  local message=$1 status=0; shift
  grep -qE "$@" || status=$?
  case $status in 1) ;; 0) die "$message" ;; *) die "search failed while checking: $message" ;; esac
}
for tool in grep jar javap sed tr realpath; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
mkdir "$work" "$work/classes"
printf 'forbidden-marker\n' > "$work/selftest.txt"
if (forbid 'expected' 'forbidden-marker' "$work/selftest.txt") 2>/dev/null; then die 'self-test: a present pattern was not detected'; fi

platform='android/hardware/usb/Usb[A-Za-z]*'
operations="$platform\.(openDevice|claimInterface|releaseInterface|requestPermission):"
enumeration="$platform\.getDeviceList:"
(cd "$work/classes" && jar xf "$jar_file")
# Every class of the jar whose constant pool names the USB package.
(cd "$work/classes" && grep -rlE 'android/hardware/usb' .) > "$work/usb-files.list"
sed -n 's/^\.\/\(.*\)\.class$/\1/p' "$work/usb-files.list" | tr / . > "$work/usb-classes.list"
mapfile -t usb_classes < "$work/usb-classes.list"
[[ ${#usb_classes[@]} -gt 0 ]] || die 'no class references the USB package'
for class in "${usb_classes[@]}"; do
  javap -classpath "$jar_file" -c -p -verbose "$class" > "$work/class.txt"
  [[ $class == "$host" ]] || forbid "USB device operation outside $host: $class" "$operations" "$work/class.txt"
  [[ $class == "$host" || $class == "$activity" ]] || forbid "getDeviceList outside $host and $activity: $class" "$enumeration" "$work/class.txt"
done
# Positive control: the host class really references all five.
javap -classpath "$jar_file" -c -p -verbose "$host" > "$work/host.txt"
for operation in openDevice claimInterface releaseInterface requestPermission getDeviceList; do
  grep -qE "$platform\.$operation:" "$work/host.txt" || die "$operation not found in $host"
done
echo "USB platform calls confined to $host (getDeviceList also allowed in $activity)"
