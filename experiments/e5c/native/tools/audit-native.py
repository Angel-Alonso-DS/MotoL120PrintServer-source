#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""libmotoprint.so: ELF ARM 32, only API 24 public libraries, no network or process symbols, only JNI exports."""
import pathlib
import re
import subprocess
import sys

ndk, library = map(pathlib.Path, sys.argv[1:3])
tools = ndk / 'toolchains/llvm/prebuilt/linux-x86_64'
stubs = tools / 'sysroot/usr/lib/arm-linux-androideabi/24'
ALLOWED = ('libc.so', 'libm.so', 'libdl.so')
FORBIDDEN = re.compile(r'^(socket|socketpair|connect|bind|listen|accept4?|send|sendto|sendmsg|recv|recvfrom|recvmsg|'
                       r'getaddrinfo|gethostby.*|inet_.*|res_.*|system|popen|fork|vfork|exec[lv].*|posix_spawn.*|'
                       r'ptrace|syscall|dlopen|android_dlopen_ext)$')


def run(tool, *args):
    return subprocess.check_output([str(tools / 'bin' / tool), *args], text=True)


def symbols(path, flag):
    for line in run('llvm-nm', '-D', flag, str(path)).splitlines():
        fields = line.split()
        if len(fields) >= 2:
            name, _, version = fields[-1].replace('@@', '@').partition('@')
            yield fields[-2], name, version


header = run('llvm-readelf', '-h', str(library))
dynamic = run('llvm-readelf', '-d', str(library))
needed = re.findall(r'\(NEEDED\).*\[(.*?)\]', dynamic)
problems = []
if not re.search(r'Class:\s+ELF32', header) or not re.search(r'Machine:\s+ARM\b', header) or 'DYN' not in header:
    problems.append('not an ELF32 ARM shared object')
if not needed or set(needed) - set(ALLOWED):
    problems.append('libraries not allowed: ' + str(sorted(set(needed) - set(ALLOWED))))
if re.search(r'TEXTREL|RPATH|RUNPATH', dynamic):
    problems.append('TEXTREL or RPATH present')
provided = {(name, version) for lib in ALLOWED for _, name, version in symbols(stubs / lib, '--defined-only')}
imports = [(kind, name, version) for kind, name, version in symbols(library, '--undefined-only')]
missing = sorted(name for kind, name, version in imports if kind == 'U' and (name, version) not in provided)
bad = sorted(name for _, name, _ in imports if FORBIDDEN.match(name))
exports = sorted(name for _, name, _ in symbols(library, '--defined-only'))
if missing:
    problems.append('imports absent from the API 24 stubs: ' + str(missing))
if bad:
    problems.append('network or process symbols imported: ' + str(bad))
foreign = [name for name in exports if not name.startswith('Java_org_motoprint_e5c_NativeRender_')]
if foreign or len(exports) != 2:
    problems.append('unexpected exports: ' + str(exports[:10]))
print('audit: ELF32 ARM; NEEDED=%s; strong_imports=%d missing=%d forbidden=%d; exports=%s' % (
    ','.join(needed), sum(k == 'U' for k, _, _ in imports), len(missing), len(bad), ','.join(exports)))
for problem in problems:
    print('AUDIT FAILED: ' + problem)
sys.exit(bool(problems))
