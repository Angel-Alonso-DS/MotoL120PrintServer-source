#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Conservative DEX symbol and archive audit; this is not runtime proof."""
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as apk:
    names=apk.namelist(); dexnames=[n for n in names if n.endswith('.dex')]
    if not dexnames: raise SystemExit('No DEX')
    dex=b''.join(apk.read(n) for n in dexnames)
    forbidden=[b'bulkTransfer\0',b'controlTransfer\0',b'Landroid/hardware/usb/UsbRequest;',b'requestWait\0',b'openAccessory\0',b'Ljava/net/ServerSocket;',b'android.intent.action.OPEN_DOCUMENT',b'android.intent.action.GET_CONTENT',b'Ljava/net/Socket;',b'Landroid/net/wifi/WifiManager;']
    required=[b'getDeviceList\0',b'requestPermission\0',b'hasPermission\0',b'openDevice\0',b'claimInterface\0',b'releaseInterface\0',b'close\0']
    found=[s.decode('ascii').rstrip('\0') for s in forbidden if s in dex]
    missing=[s.decode('ascii').rstrip('\0') for s in required if s not in dex]
    libs=[n for n in names if n.startswith('lib/') and n.endswith('.so')]
    print('dex=',dexnames,'forbidden=',found,'missing=',missing,'native=',libs)
    if found or missing or libs: raise SystemExit(1)
