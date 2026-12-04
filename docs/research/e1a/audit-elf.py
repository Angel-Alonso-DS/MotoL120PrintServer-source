#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Static audit only: compare DSO imports with NDK API-24 public stub exports."""
import os
import pathlib
import subprocess
import sys

ndk, so = map(pathlib.Path, sys.argv[1:3])
toolchain = ndk / 'toolchains/llvm/prebuilt/linux-x86_64'
nm = str(toolchain / 'bin/llvm-nm')
readelf = str(toolchain / 'bin/llvm-readelf')
stubs = toolchain / 'sysroot/usr/lib/arm-linux-androideabi/24'
def run(*args):
    return subprocess.check_output(args, text=True)
print(run(readelf, '-h', '-d', '-A', '-n', str(so)))
print('=== Imported symbols ===')
imports_raw = run(nm, '-D', '--undefined-only', str(so))
print(imports_raw)
print('=== Exported API symbols ===')
print(run(nm, '-D', '--defined-only', str(so)))
provided = set()
for lib in ('libc.so', 'libm.so', 'libdl.so'):
    for line in run(nm, '-D', '--defined-only', str(stubs / lib)).splitlines():
        fields = line.split()
        if fields:
            name, sep, version = fields[-1].replace('@@', '@').partition('@')
            provided.add((name, version if sep else ''))
required = []
weak = []
for line in imports_raw.splitlines():
    fields = line.split()
    if len(fields) >= 2:
        typ = fields[-2]
        name, sep, version = fields[-1].partition('@')
        symbol = (name, version if sep else '')
        if typ == 'U':
            required.append(symbol)
        elif typ in ('w', 'v', 'W', 'V'):
            weak.append(symbol)
missing = sorted(set(required) - provided)
print(f'=== API24 stub comparison (name and version): strong={len(required)} weak={len(weak)} missing={len(missing)} ===')
print('\n'.join(name + ('@' + version if version else '') for name, version in missing))
if missing:
    sys.exit(1)
