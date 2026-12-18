#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the E5-D print APK, which DOES transfer to the printer. It never installs it or talks to a device.
# The other variables are those of app/tools/build-apk.sh.
set +x
set -euo pipefail
: "${E5D_KEYSTORE:?}" "${E5D_KEY_ALIAS:?}"
MODE=print KEYSTORE=$E5D_KEYSTORE KEY_ALIAS=$E5D_KEY_ALIAS exec bash "$(cd "$(dirname "$0")/../../app/tools" && pwd)/build-apk.sh"
