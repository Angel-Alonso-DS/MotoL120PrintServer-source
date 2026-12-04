#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Read-only directory inventory collector for Android 7 / POSIX sh.
# Usage (via host): adb shell run-as PACKAGE sh -s -- DIR TOKEN SECTION < this-file
# This script never creates, truncates, or changes files in DIR.

LC_ALL=C
export LC_ALL

dir=${1-}
token=${2-}
section=${3-}

case "$token" in
  ''|*[!A-Za-z0-9_-]*) exit 64 ;;
esac
case "$section" in
  ''|*[!A-Za-z0-9_.-]*) exit 64 ;;
esac

printf 'E2D1INV/1 BEGIN %s %s\n' "$token" "$section"
count=0

finish() {
  code=$1
  printf 'E2D1INV/1 END %s %s exit=%s count=%s\n' "$token" "$section" "$code" "$count"
}

fail() {
  code=$1
  finish "$code"
  exit "$code"
}

if [ -z "$dir" ] || [ ! -d "$dir" ] || [ ! -r "$dir" ] || [ ! -x "$dir" ]; then
  fail 2
fi

# Explicit patterns include ordinary and hidden entries while excluding . and ..
# The -e || -L test treats dangling symlinks as entries without following them.
for path in "$dir"/* "$dir"/.[!.]* "$dir"/..?*; do
  if [ ! -e "$path" ] && [ ! -L "$path" ]; then
    continue
  fi

  name=${path##*/}
  case "$name" in
    ''|.|..|*[!A-Za-z0-9._-]*) fail 3 ;;
  esac

  if [ -L "$path" ]; then
    kind=symlink
    size=
  elif [ -f "$path" ]; then
    kind=file
    # Android 7's Toybox and the host tools provide stat -c. Failure is fatal;
    # do not follow with an empty or guessed size.
    size=$(stat -c '%s' "$path" 2>/dev/null) || fail 4
    case "$size" in ''|*[!0-9]*) fail 4 ;; esac
  elif [ -d "$path" ]; then
    kind=directory
    size=
  else
    kind=other
    size=
  fi

  if [ -n "$size" ]; then
    printf 'E2D1INV/1 ENTRY {"name":"%s","kind":"%s","size":%s}\n' "$name" "$kind" "$size"
  else
    printf 'E2D1INV/1 ENTRY {"name":"%s","kind":"%s"}\n' "$name" "$kind"
  fi
  count=$((count + 1))
done

finish 0
exit 0
