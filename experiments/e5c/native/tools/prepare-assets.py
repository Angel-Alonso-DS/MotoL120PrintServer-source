#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Deterministic XML assets as in E1-B, after checking every file against the verified tarball."""
import hashlib
import pathlib
import sys
import tarfile
import zipfile

root, archive, output = map(pathlib.Path, sys.argv[1:4])
files = sorted(p for p in root.rglob('*.xml') if p.is_file())
if len(files) < 100 or not (root / 'printers/escp2.xml').is_file() or not (root / 'escp2/model/model_80.xml').is_file():
    raise SystemExit('incomplete XML tree')
expected = {'gutenprint-5.3.5/src/xml/' + p.relative_to(root).as_posix(): p for p in files}
with tarfile.open(archive) as tar:
    for member in tar:
        if member.name in expected:
            if not member.isfile() or expected[member.name].read_bytes() != tar.extractfile(member).read():
                raise SystemExit('source mismatch: ' + member.name)
            del expected[member.name]
    copying = tar.extractfile('gutenprint-5.3.5/COPYING').read()
if expected:
    raise SystemExit('files missing from the verified tarball: ' + str(sorted(expected)))
output.mkdir(parents=True)
lines = []
with zipfile.ZipFile(output / 'xml.zip', 'w') as z:
    for path in files:
        rel = path.relative_to(root).as_posix()
        if '\t' in rel or '\n' in rel or path.is_symlink():
            raise SystemExit('invalid XML path')
        data = path.read_bytes()
        lines.append(rel + '\t' + hashlib.sha256(data).hexdigest() + '\n')
        info = zipfile.ZipInfo(rel, (1980, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        z.writestr(info, data, compresslevel=9)
manifest = ''.join(lines).encode()
(output / 'xml-manifest.tsv').write_bytes(manifest)
(output / 'COPYING').write_bytes(copying)
print('assets: xml_files=%d manifest_sha256=%s' % (len(files), hashlib.sha256(manifest).hexdigest()))
