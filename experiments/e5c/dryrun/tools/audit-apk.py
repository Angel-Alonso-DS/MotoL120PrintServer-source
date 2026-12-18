#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Conservative DEX reference and archive audit of the E5-C2 and E5-D APKs (from E2-P4-C); not runtime proof.

Usage: audit-apk.py [--print] APK NATIVE_SHA256 ASSET_NAME=SHA256... | audit-apk.py [--print] --self-test
--print audits the build that transfers: bulkTransfer is then required instead of forbidden. Which class calls
it is checked on the jar (check-usb-calls.sh --require-bulk).
"""
import hashlib, struct, sys, zipfile

USB = 'Landroid/hardware/usb/'
LIBRARY = 'lib/armeabi-v7a/libmotoprint.so'
FORBIDDEN_METHODS = {'bulkTransfer', 'controlTransfer', 'requestWait', 'openAccessory'}
FORBIDDEN_REFERENCES = {('Ljava/net/URL;', 'openConnection')}
FORBIDDEN_TYPES = {USB + 'UsbRequest;', 'Ljava/net/HttpURLConnection;', 'Ljavax/net/ssl/HttpsURLConnection;',
                   'Landroid/provider/DocumentsContract;'}
FORBIDDEN_STRINGS = {'android.intent.action.OPEN_DOCUMENT', 'android.intent.action.OPEN_DOCUMENT_TREE',
                     'android.intent.action.GET_CONTENT', 'android.intent.action.CREATE_DOCUMENT'}
REQUIRED = [(USB + 'UsbManager;', n) for n in ('getDeviceList', 'requestPermission', 'hasPermission', 'openDevice')] + \
           [(USB + 'UsbDeviceConnection;', n) for n in ('claimInterface', 'releaseInterface', 'close')] + \
           [('Ljava/net/ServerSocket;', n) for n in ('<init>', 'accept')]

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
    forbidden = sorted({f'{c}->{n}' for c, n in methods if n in FORBIDDEN_METHODS or (c, n) in FORBIDDEN_REFERENCES}
                       | (types & FORBIDDEN_TYPES) | (strings & FORBIDDEN_STRINGS)
                       | (strings & FORBIDDEN_METHODS))
    missing = [f'{c}->{n}' for c, n in REQUIRED if (c, n) not in methods]
    return forbidden, missing

def judge_native(entries, expected):
    """[entries] maps the names of the archive's native files to their SHA-256."""
    if list(entries) != [LIBRARY]:
        return f'native files must be exactly {LIBRARY}: {sorted(entries)}'
    return None if entries[LIBRARY] == expected else f'unexpected SHA-256 of {LIBRARY}: {entries[LIBRARY]}'

def allow_bulk_transfer():
    FORBIDDEN_METHODS.discard('bulkTransfer')
    REQUIRED.append((USB + 'UsbDeviceConnection;', 'bulkTransfer'))

def self_test():
    assert judge(set(), set(), set(REQUIRED)) == ([], [])
    for name in FORBIDDEN_METHODS:
        assert judge(set(), set(), set(REQUIRED) | {('Lx;', name)})[0], name
        assert judge({name}, set(), set(REQUIRED))[0], name
    for reference in FORBIDDEN_REFERENCES:
        assert judge(set(), set(), set(REQUIRED) | {reference})[0], reference
    for descriptor in FORBIDDEN_TYPES:
        assert judge(set(), {descriptor}, set(REQUIRED))[0], descriptor
    for text in FORBIDDEN_STRINGS:
        assert judge({text}, set(), set(REQUIRED))[0], text
    for reference in REQUIRED:
        assert judge(set(), set(), set(REQUIRED) - {reference})[1], reference
    assert judge_native({LIBRARY: 'a'}, 'a') is None
    for entries in ({}, {LIBRARY: 'b'}, {LIBRARY: 'a', 'lib/armeabi-v7a/other.so': 'a'}, {'lib/arm64-v8a/libmotoprint.so': 'a'},
                    {LIBRARY: 'a', 'assets/hidden.so': 'a'}):
        assert judge_native(entries, 'a'), entries
    print('audit self-test: forbidden, missing and unexpected native entries are detected')

def audit(apk_path, expected, assets):
    with zipfile.ZipFile(apk_path) as apk:
        names = apk.namelist()
        if len(names) != len(set(names)):
            raise ValueError('duplicate entries')
        dexnames = [n for n in names if n.endswith('.dex')]
        if not dexnames:
            raise ValueError('no DEX')
        strings, types, methods = set(), set(), set()
        for name in dexnames:
            s, t, m = parse(apk.read(name))
            strings |= s; types |= t; methods |= m
        forbidden, missing = judge(strings, types, methods)
        # Anything under lib/, anything named as a library and anything that is an ELF file.
        native = {n: hashlib.sha256(apk.read(n)).hexdigest() for n in names
                  if n.startswith('lib/') or n.endswith('.so') or apk.open(n).read(4) == b'\x7fELF'}
        problem = judge_native(native, expected)
        print(f'dex={dexnames} methods={len(methods)} forbidden={forbidden} missing={missing} native={sorted(native)}')
        for asset in assets:
            name, _, digest = asset.partition('=')
            entry = f'assets/{name}'
            actual = hashlib.sha256(apk.read(entry)).hexdigest() if entry in names else 'ABSENT'
            print(f'{entry} sha256={actual}')
            if actual != digest:
                problem = problem or f'unexpected asset {entry}'
    if problem:
        raise ValueError(problem)
    print(f'{LIBRARY} sha256={native[LIBRARY]}')
    if forbidden or missing:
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
            audit(args[0], args[1], args[2:])
    except (ValueError, OSError, IndexError, zipfile.BadZipFile) as error:
        sys.exit(f'ERROR: {error}')
