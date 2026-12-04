#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    names = z.namelist(); dexes = [n for n in names if n.endswith('.dex')]
    if not dexes: raise SystemExit('FAIL: no DEX')
    dex = b''.join(z.read(n) for n in dexes)
    forbidden = [b'bulkTransfer', b'controlTransfer', b'UsbRequest', b'requestWait', b'AndroidUsbOperations', b'PhysicalUsbTransport', b'Lorg/motoprint/e2c1/TransferController;', b'openAccessory', b'setConfiguration', b'setInterface']
    required = [b'openDevice', b'claimInterface', b'releaseInterface', b'requestPermission', b'hasPermission']
    hits = [x.decode() for x in forbidden if x in dex]; missing = [x.decode() for x in required if x not in dex]
    libs = [n for n in names if n.startswith('lib/') and n.endswith('.so')]
    print('dex=', dexes, 'forbidden=', hits, 'missing=', missing, 'native=', libs)
    if hits or missing or libs: raise SystemExit('FAIL')
    print('PASS: solo diagnóstico USB sin backend de transmisión')
