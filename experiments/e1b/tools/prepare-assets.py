#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
import hashlib
import pathlib
import shutil
import sys
import zipfile

root, pattern, output = map(pathlib.Path, sys.argv[1:4])
output.mkdir(parents=True, exist_ok=True)
expected_pattern = '354c67972425dfc690da99d4f534b56f048c04fc73be3aeb506bc1d9fa4adb69'
if hashlib.sha256(pattern.read_bytes()).hexdigest() != expected_pattern:
    raise SystemExit('E0 pattern hash mismatch')
shutil.copyfile(pattern, output / 'l120.pattern')
files = sorted(p for p in root.rglob('*.xml') if p.is_file())
if len(files) < 100 or not (root / 'printers/escp2.xml').is_file() or not (root / 'escp2/model/model_80.xml').is_file():
    raise SystemExit('incomplete XML tree')
lines = []
with zipfile.ZipFile(output / 'xml.zip', 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
    for path in files:
        rel = path.relative_to(root).as_posix()
        if '\t' in rel or '\n' in rel or path.is_symlink():
            raise SystemExit('invalid XML path')
        data = path.read_bytes()
        lines.append(rel + '\t' + hashlib.sha256(data).hexdigest() + '\n')
        info = zipfile.ZipInfo(rel, (1980, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        archive.writestr(info, data)
manifest = ''.join(lines).encode('utf-8')
(output / 'xml-manifest.tsv').write_bytes(manifest)
print('xml_files=' + str(len(files)))
print('manifest_sha256=' + hashlib.sha256(manifest).hexdigest())
