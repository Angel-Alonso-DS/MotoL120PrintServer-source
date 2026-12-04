#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Extract a verified NDK ZIP into a new directory; preserve Unix links/modes."""
import os
import pathlib
import stat
import sys
import zipfile

archive = pathlib.Path(sys.argv[1]).resolve()
root = pathlib.Path(sys.argv[2]).resolve()
root.mkdir(parents=True, exist_ok=False)
with zipfile.ZipFile(archive) as z:
    for entry in z.infolist():
        path = (root / entry.filename).resolve()
        if path != root and root not in path.parents:
            raise RuntimeError('unsafe path: ' + entry.filename)
        mode = (entry.external_attr >> 16) & 0xffff
        if entry.is_dir():
            path.mkdir(parents=True, exist_ok=True)
            os.chmod(path, mode & 0o777 or 0o755)
            continue
        path.parent.mkdir(parents=True, exist_ok=True)
        data = z.read(entry)
        if stat.S_ISLNK(mode):
            target = data.decode()
            resolved = (path.parent / target).resolve()
            if resolved != root and root not in resolved.parents:
                raise RuntimeError('unsafe symlink: ' + entry.filename)
            os.symlink(target, path)
        else:
            with path.open('xb') as f:
                f.write(data)
            os.chmod(path, mode & 0o777 or 0o644)
