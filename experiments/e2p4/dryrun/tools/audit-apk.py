#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Conservative DEX reference and archive audit, extended from E2-P2; this is not runtime proof.

Usage: audit-apk.py [--print] APK ASSET_NAME ASSET_SHA256 | audit-apk.py [--print] --self-test
--print audits the build that transfers: bulkTransfer is then required instead of forbidden.
"""
import hashlib, struct, sys, zipfile

USB = 'Landroid/hardware/usb/'
FORBIDDEN_METHODS = {'bulkTransfer', 'controlTransfer', 'requestWait', 'openAccessory'}
FORBIDDEN_TYPES = {USB + 'UsbRequest;', 'Ljava/net/Socket;', 'Ljava/net/ServerSocket;', 'Ljava/net/DatagramSocket;',
                   'Ljava/net/MulticastSocket;', 'Ljavax/net/SocketFactory;', 'Ljava/nio/channels/SocketChannel;',
                   'Ljava/nio/channels/ServerSocketChannel;', 'Ljava/nio/channels/DatagramChannel;',
                   'Landroid/net/LocalSocket;', 'Landroid/net/LocalServerSocket;', 'Landroid/net/wifi/WifiManager;',
                   'Landroid/provider/DocumentsContract;'}
FORBIDDEN_STRINGS = {'android.intent.action.OPEN_DOCUMENT', 'android.intent.action.OPEN_DOCUMENT_TREE',
                     'android.intent.action.GET_CONTENT', 'android.intent.action.CREATE_DOCUMENT'}
REQUIRED = [(USB + 'UsbManager;', n) for n in ('getDeviceList', 'requestPermission', 'hasPermission', 'openDevice')] + \
           [(USB + 'UsbDeviceConnection;', n) for n in ('claimInterface', 'releaseInterface', 'close')]

def parse(dex):
    """Returns (strings, type descriptors, method references as (class, name))."""
    if dex[:4] != b'dex\n':
        raise ValueError('not a DEX file')
    string_n, string_off, type_n, type_off = struct.unpack_from('<4I', dex, 0x38)
    method_n, method_off = struct.unpack_from('<2I', dex, 0x58)
    strings = []
    for i in range(string_n):
        p = struct.unpack_from('<I', dex, string_off + 4 * i)[0]
        while dex[p] & 0x80:  # uleb128 length
            p += 1
        p += 1
        strings.append(dex[p:dex.index(b'\0', p)].decode('utf-8', 'replace'))
    types = [strings[struct.unpack_from('<I', dex, type_off + 4 * i)[0]] for i in range(type_n)]
    methods = []
    for i in range(method_n):
        class_idx, _, name_idx = struct.unpack_from('<HHI', dex, method_off + 8 * i)
        methods.append((types[class_idx], strings[name_idx]))
    return set(strings), set(types), set(methods)

def judge(strings, types, methods):
    forbidden = sorted({f'{c}->{n}' for c, n in methods if n in FORBIDDEN_METHODS}
                       | (types & FORBIDDEN_TYPES) | (strings & FORBIDDEN_STRINGS)
                       | (strings & FORBIDDEN_METHODS))
    missing = [f'{c}->{n}' for c, n in REQUIRED if (c, n) not in methods]
    return forbidden, missing

def allow_bulk_transfer():
    FORBIDDEN_METHODS.discard('bulkTransfer')
    REQUIRED.append((USB + 'UsbDeviceConnection;', 'bulkTransfer'))

def self_test():
    clean = (set(), set(), set(REQUIRED))
    assert judge(*clean) == ([], [])
    for name in FORBIDDEN_METHODS:
        assert judge(set(), set(), set(REQUIRED) | {('Lx;', name)})[0], name
        assert judge({name}, set(), set(REQUIRED))[0], name
    for descriptor in FORBIDDEN_TYPES:
        assert judge(set(), {descriptor}, set(REQUIRED))[0], descriptor
    for text in FORBIDDEN_STRINGS:
        assert judge({text}, set(), set(REQUIRED))[0], text
    for reference in REQUIRED:
        assert judge(set(), set(), set(REQUIRED) - {reference})[1], reference
    print('audit self-test: forbidden and missing references are detected')

def audit(apk_path, asset, expected):
    with zipfile.ZipFile(apk_path) as apk:
        names = apk.namelist()
        dexnames = [n for n in names if n.endswith('.dex')]
        if not dexnames:
            raise ValueError('no DEX')
        strings, types, methods = set(), set(), set()
        for name in dexnames:
            s, t, m = parse(apk.read(name))
            strings |= s; types |= t; methods |= m
        forbidden, missing = judge(strings, types, methods)
        native = [n for n in names if n.startswith('lib/') or n.endswith('.so')]
        entry = f'assets/{asset}'
        digest = hashlib.sha256(apk.read(entry)).hexdigest() if entry in names else 'ABSENT'
    print(f'dex={dexnames} methods={len(methods)} forbidden={forbidden} missing={missing} native={native}')
    print(f'{entry} sha256={digest}')
    if forbidden or missing or native or digest != expected:
        raise ValueError('APK audit failed')
    print('APK audit PASS')

if __name__ == '__main__':
    try:
        args = sys.argv[1:]
        if args[:1] == ['--print']:
            allow_bulk_transfer()
            args = args[1:]
        if args == ['--self-test']:
            self_test()
        else:
            audit(*args[:3])
    except (ValueError, OSError, TypeError, zipfile.BadZipFile) as error:
        sys.exit(f'ERROR: {error}')
