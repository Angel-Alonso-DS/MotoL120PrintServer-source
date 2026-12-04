#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    names=z.namelist(); dexes=[n for n in names if n.endswith('.dex')]
    if not dexes: raise SystemExit('FAIL no DEX')
    dex=b''.join(z.read(n) for n in dexes)
    required=[b'bulkTransfer', b'AndroidUsbOperations', b'PhysicalUsbTransport', b'TransferController', b'OneShot', b'claimInterface', b'releaseInterface', b'requestPermission']
    banned=[b'controlTransfer', b'UsbRequest', b'requestWait', b'setConfiguration', b'setInterface', b'openAccessory']
    hits=[x.decode() for x in banned if x in dex]; missing=[x.decode() for x in required if x not in dex]
    libs=[n for n in names if n.startswith('lib/') and n.endswith('.so')]
    print('dex=',dexes,'missing_required=',missing,'forbidden=',hits,'native=',libs)
    if missing or hits or libs: raise SystemExit('FAIL')
    print('PASS: símbolos físicos esperados y sin métodos prohibidos; auditoría estática no prueba flujo de consentimiento')
