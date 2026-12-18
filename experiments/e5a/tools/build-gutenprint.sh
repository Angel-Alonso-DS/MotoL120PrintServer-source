#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Host build of Gutenprint 5.3.5 into a temporary prefix, following E0 (no CUPS, nothing installed in the system).
# Usage: GUTENPRINT_TARBALL=<gutenprint-5.3.5.tar.xz> GP_WORK=<new directory outside the repository> build-gutenprint.sh
set -euo pipefail
: "${GUTENPRINT_TARBALL:?}" "${GP_WORK:?}"
for tool in gcc make perl xz tar sha256sum pkg-config; do command -v "$tool" >/dev/null || { echo "ERROR: missing tool: $tool" >&2; exit 1; }; done
tarball=$(realpath "$GUTENPRINT_TARBALL")
printf '%s  %s\n' f5a9f47de28530b1ae2069cfbc647a9a641baeeabe809bb0ef2b3ec5b9668d70 "$tarball" | sha256sum -c --quiet
mkdir "$GP_WORK"
work=$(realpath "$GP_WORK")
tar -xf "$tarball" -C "$work"
cd "$work/gutenprint-5.3.5"
./configure --prefix="$work/stage" --without-cups --without-gimp2 --disable-libgutenprintui2 --disable-escputil \
  --disable-test --enable-testpattern --disable-samples --disable-nls --without-doc --with-modules=static > "$work/configure.log" 2>&1
make -j"$(nproc)" > "$work/build.log" 2>&1
make install > "$work/install.log" 2>&1
echo "Gutenprint 5.3.5 installed in $work/stage"
