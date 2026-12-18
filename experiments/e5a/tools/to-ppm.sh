#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# JPEG/PNG to the 8-bit P6 that img2prn reads, with ImageMagick: EXIF orientation applied, transparency on white.
# Usage: to-ppm.sh INPUT OUTPUT.ppm
set -euo pipefail
command -v magick >/dev/null || { echo 'ERROR: missing tool: magick' >&2; exit 1; }
[[ ! -e "${2:?usage: to-ppm.sh INPUT OUTPUT.ppm}" ]] || { echo "ERROR: $2 exists" >&2; exit 1; }
magick "${1:?}[0]" -auto-orient -background white -alpha remove -alpha off -colorspace sRGB -depth 8 "ppm:$2"
