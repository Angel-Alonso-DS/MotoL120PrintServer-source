#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Static defense-in-depth audit of E2-C1 simulation APK; not runtime proof."""
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    names = z.namelist()
    dexes = [n for n in names if n.endswith('.dex')]
    if not dexes: raise SystemExit('FAIL: no DEX')
    data = b''.join(z.read(n) for n in dexes)
    banned = [b'Landroid/hardware/usb/', b'AndroidUsbTransport', b'AndroidUsbOperations', b'PhysicalUsbTransport', b'bulkTransfer', b'controlTransfer', b'UsbRequest', b'openDevice', b'claimInterface', b'requestWait', b'setConfiguration', b'setInterface']
    hits = [x.decode() for x in banned if x in data]
    native = [n for n in names if n.startswith('lib/') and n.endswith('.so')]
    print('dex:', dexes, '\nforbidden:', hits, '\nnative libraries:', native)
    if hits or native: raise SystemExit(1)
    print('PASS: physical USB backend and Android USB symbols absent')
