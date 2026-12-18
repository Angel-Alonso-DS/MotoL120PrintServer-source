#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes a copy of E5-B's AndroidLanQueue.kt (pattern of E2-P4-C and D). Both modes require exactly one bulk
transfer call.

Usage: make-dryrun-queue.py [--mode dryrun|print] SOURCE OUTPUT. OUTPUT must be outside the source tree.
dryrun (default): that call throws instead. print: the call and the USB host are untouched, and the queue is
composed with an explicit 60 s write timeout (also its default)."""
import pathlib, re, sys

NAME = 'bulkTransfer'
REPLACEMENT = 'throw TransportException(ErrorCode.WRITE, "DRY_RUN: this build contains no bulk transfer")'

# The composition line of the factory, outside the USB host class.
COMPOSITION = 'FacadeUsbPort(host))'
COMPOSITION_PRINT = 'FacadeUsbPort(host), writeTimeoutMs = 60_000)'

def transform(text, mode='dryrun'):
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
    if mode == 'dryrun':
        return text[:start] + REPLACEMENT + text[end:]
    if text.count(COMPOSITION) != 1:
        raise ValueError(f'expected exactly one {COMPOSITION} in the factory')
    return text.replace(COMPOSITION, COMPOSITION_PRINT)

def main(args):
    mode = 'dryrun'
    if args[:1] == ['--mode']:
        mode, args = (args[1] if len(args) > 1 else ''), args[2:]
    if mode not in ('dryrun', 'print') or len(args) != 2:
        raise ValueError('usage: [--mode dryrun|print] SOURCE OUTPUT')
    source, output = (pathlib.Path(a).resolve() for a in args)
    tree = pathlib.Path(__file__).resolve().parents[4]  # repository root
    if output.is_relative_to(tree) or output == source:
        raise ValueError('the output must be outside the source tree')
    original = source.read_text(encoding='utf-8')
    result = transform(original, mode)
    before, after = original.split('\n'), result.split('\n')
    changed = [i for i, (a, b) in enumerate(zip(before, after)) if a != b]
    if len(before) != len(after) or len(changed) != 1 or result.count(NAME) != (1 if mode == 'print' else 0):
        raise ValueError('the result is not the one-line change of this mode')
    output.write_text(result, encoding='utf-8')
    what = 'dry-run queue' if mode == 'dryrun' else 'print queue'
    print(f'{what}: line {changed[0] + 1} replaced, {len(before) - 2} other lines unchanged')

if __name__ == '__main__':
    try:
        main(sys.argv[1:])
    except (ValueError, OSError) as error:
        sys.exit(f'ERROR: {error}')
