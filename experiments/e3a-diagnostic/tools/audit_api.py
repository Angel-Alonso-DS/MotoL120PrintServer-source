#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Inventory DEX platform references against SDK api-versions.xml; not a reachability or lint analysis."""
import collections
import struct
import sys
import xml.etree.ElementTree as ET
import zipfile

def u32(b, o): return struct.unpack_from('<I', b, o)[0]
def u16(b, o): return struct.unpack_from('<H', b, o)[0]
def ver(v):
    try: return float(v)
    except (ValueError, TypeError): return 1.0

apk, xml = sys.argv[1:]
root = ET.parse(xml).getroot()
classes = {x.get('name'): x for x in root.findall('class')}

def find(name, member, kind, visited=None):
    visited = set() if visited is None else visited
    if name in visited or name not in classes: return None
    visited.add(name); node = classes[name]
    for child in node.findall(kind):
        if child.get('name') == member:
            return max(ver(node.get('since')), ver(child.get('since'))), child.get('removed'), name
    if member.startswith('<init>'): return None
    found = [find(x.get('name'), member, kind, visited) for x in node if x.tag in ('extends', 'implements')]
    found = [x for x in found if x is not None]
    return min(found, default=None)

def decode(d):
    strings_size, strings_off, types_size, types_off, protos_size, protos_off, fields_size, fields_off, methods_size, methods_off = [u32(d, i) for i in range(56, 96, 4)]
    def string(i):
        off = u32(d, strings_off + i * 4)
        while d[off] & 0x80: off += 1
        off += 1; end = d.index(b'\0', off)
        return d[off:end].decode('utf-8', 'replace')
    strings = [string(i) for i in range(strings_size)]
    types = [strings[u32(d, types_off + i * 4)] for i in range(types_size)]
    def proto(i):
        off = protos_off + 12 * i; ret = types[u32(d, off + 4)]; params = u32(d, off + 8)
        return '(' + (''.join(types[u16(d, params + 4 + 2*j)] for j in range(u32(d, params))) if params else '') + ')' + ret
    methods = []
    for i in range(methods_size):
        off = methods_off + i * 8
        methods.append((types[u16(d, off)], strings[u32(d, off + 4)] + proto(u16(d, off + 2))))
    fields = []
    for i in range(fields_size):
        off = fields_off + i * 8
        fields.append((types[u16(d, off)], strings[u32(d, off + 4)]))
    return types, methods, fields

out = collections.Counter(); late = set(); unknown = set(); removed = set()
def clsdesc(s):
    s = s.lstrip('[')
    return s[1:-1] if s.startswith('L') and s.endswith(';') else ''
def platform(s): return s.startswith(('android/', 'java/', 'javax/', 'org/w3c/', 'org/xml/'))
with zipfile.ZipFile(apk) as z:
    for entry in z.namelist():
        if not entry.endswith('.dex'): continue
        types, methods, fields = decode(z.read(entry))
        for t in types:
            name = clsdesc(t)
            if not platform(name): continue
            out['class_refs'] += 1; n = classes.get(name)
            if n is None: unknown.add('class ' + name)
            elif ver(n.get('since')) > 24: late.add(f"class {name} since {n.get('since')}")
        for kind, refs in [('method', methods), ('field', fields)]:
            for owner, member in refs:
                name = clsdesc(owner)
                if not platform(name): continue
                out[kind + '_refs'] += 1; found = find(name, member, kind)
                if found is None: unknown.add(f'{kind} {name} {member}')
                elif found[0] > 24: late.add(f'{kind} {name} {member} since {found[0]:g} (in {found[2]})')
                elif found[1] and ver(found[1]) <= 24: removed.add(f'{kind} {name} {member} removed {found[1]}')
print('Totals:', dict(out))
for label, rows in [('LATER_THAN_24', late), ('UNRESOLVED', unknown), ('REMOVED_BY_24', removed)]:
    print(f'\n{label}: {len(rows)}')
    for row in sorted(rows): print(row)
