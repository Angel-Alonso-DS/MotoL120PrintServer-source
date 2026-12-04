#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Static byte-level check, not a proof of runtime behavior."""
import sys
import zipfile
with zipfile.ZipFile(sys.argv[1]) as apk:
    names = apk.namelist()
    dex_names = [n for n in names if n.endswith('.dex')]
    if not dex_names:
        raise SystemExit('No DEX found')
    dex = b''.join(apk.read(n) for n in dex_names)
    banned = [b'bulkTransfer\0', b'controlTransfer\0', b'Landroid/hardware/usb/UsbRequest;', b'requestWait\0', b'openAccessory\0']
    required = [b'getDeviceList\0', b'requestPermission\0', b'hasPermission\0', b'openDevice\0', b'claimInterface\0', b'releaseInterface\0', b'close\0']
    hits = [x.decode('ascii').rstrip('\0') for x in banned if x in dex]
    missing = [x.decode('ascii').rstrip('\0') for x in required if x not in dex]
    libs = [n for n in names if n.startswith('lib/') and n.endswith('.so')]
    print('dex=' + ','.join(dex_names))
    print('native_libraries=' + str(libs))
    print('forbidden_usb_symbols=' + str(hits))
    print('missing_required_symbols=' + str(missing))
    if hits or missing or libs:
        raise SystemExit(1)
