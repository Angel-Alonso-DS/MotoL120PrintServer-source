#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${E1A_WORK:?Set E1A_WORK to the configured cross-build directory}"
: "${E1A_HOST_EXTRACT:?Set E1A_HOST_EXTRACT to a host-built Gutenprint 5.3.5 extract-strings}"
cd "$E1A_WORK/build/src/xml"
files=()
while IFS= read -r path; do files+=("$E1A_WORK/gutenprint-5.3.5/src/xml/$path"); done < xml-stamp
"$E1A_HOST_EXTRACT" "${files[@]}" > xmli18n-tmp.h.tmp
mv xmli18n-tmp.h.tmp xmli18n-tmp.h
