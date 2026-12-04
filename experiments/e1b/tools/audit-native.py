#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Check JNI imports against Gutenprint and NDK API 24 public stub exports."""
import pathlib
import subprocess
import sys
ndk, shared = map(pathlib.Path, sys.argv[1:3])
bin_dir = ndk / 'toolchains/llvm/prebuilt/linux-x86_64/bin'
stubs = ndk / 'toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/arm-linux-androideabi/24'
def symbols(path, flag):
    out = subprocess.check_output([str(bin_dir/'llvm-nm'), '-D', flag, str(path)], text=True)
    for line in out.splitlines():
        fields = line.split()
        if len(fields) >= 2:
            name, sep, version = fields[-1].replace('@@', '@').partition('@')
            yield fields[-2], (name, version if sep else '')
provided = set()
for path in [shared/'libgutenprint.so', *[stubs/x for x in ('libc.so', 'libm.so', 'libdl.so')]]:
    provided.update(symbol for _, symbol in symbols(path, '--defined-only'))
required = [symbol for kind, symbol in symbols(shared/'libe1b.so', '--undefined-only') if kind == 'U']
missing = sorted(set(required) - provided)
print('strong_imports=', len(required), 'missing=', len(missing), sep='')
for name, version in missing: print(name + ('@'+version if version else ''))
sys.exit(bool(missing))
