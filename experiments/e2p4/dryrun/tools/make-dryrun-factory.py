#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes a copy of AndroidPhysicalFactory.kt whose only bulk transfer call throws instead,
followed by DryRunComposition.kt.inc, which shares the authority's port with the rehearsal."""
import pathlib, re, sys

NAME = 'bulkTransfer'
REPLACEMENT = 'throw TransportException(ErrorCode.WRITE, "DRY_RUN: this build contains no bulk transfer")'

def transform(text):
    calls = list(re.finditer(r'\b\w+\.bulkTransfer\(', text))
    if text.count(NAME) != 1 or len(calls) != 1:
        raise ValueError(f'expected exactly one {NAME} call; mentions={text.count(NAME)} calls={len(calls)}')
    start, end, depth = calls[0].start(), calls[0].end(), 1
    while depth:
        if end >= len(text):
            raise ValueError('unbalanced call')
        depth += {'(': 1, ')': -1}.get(text[end], 0)
        end += 1
    if '\n' in text[start:end]:
        raise ValueError('the call must be on a single line')
    return text[:start] + REPLACEMENT + text[end:]

def main(source, output):
    source, output = pathlib.Path(source).resolve(), pathlib.Path(output).resolve()
    tree = pathlib.Path(__file__).resolve().parents[4]  # repository root
    if output.is_relative_to(tree) or output == source:
        raise ValueError('the output must be outside the source tree')
    original = source.read_text(encoding='utf-8')
    suffix = pathlib.Path(__file__).with_name('DryRunComposition.kt.inc').read_text(encoding='utf-8')
    output.write_text(transform(original) + suffix, encoding='utf-8')
    written = output.read_text(encoding='utf-8')
    head, tail = written[:len(written) - len(suffix)], written[len(written) - len(suffix):]
    before, after = original.split('\n'), head.split('\n')
    changed = [i for i, (a, b) in enumerate(zip(before, after)) if a != b]
    if NAME in written or tail != suffix or len(before) != len(after) or len(changed) != 1:
        raise ValueError('the result is not a one-line removal of the transfer plus the composition')
    print(f'dry-run factory: line {changed[0] + 1} replaced, {len(before) - 2} other lines unchanged, '
          f'{suffix.count(chr(10))} composition lines appended')

if __name__ == '__main__':
    try:
        main(*sys.argv[1:3])
    except (ValueError, OSError, TypeError) as error:
        sys.exit(f'ERROR: {error}')
