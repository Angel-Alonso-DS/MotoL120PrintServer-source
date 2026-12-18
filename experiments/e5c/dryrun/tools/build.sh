#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the E5-C2 dry-run APK (no bulk transfer). It never installs it or talks to a device.
# The other variables are those of app/tools/build-apk.sh.
set +x
set -euo pipefail
: "${E5C2_KEYSTORE:?}" "${E5C2_KEY_ALIAS:?}"
MODE=dryrun KEYSTORE=$E5C2_KEYSTORE KEY_ALIAS=$E5C2_KEY_ALIAS exec bash "$(cd "$(dirname "$0")/../../app/tools" && pwd)/build-apk.sh"
