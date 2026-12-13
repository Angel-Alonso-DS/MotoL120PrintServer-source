#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes a copy of AndroidPhysicalFactory.kt followed by DryRunComposition.kt.inc, which shares the
authority's port with the caller. Both modes require exactly one bulk transfer call.

Usage: make-dryrun-factory.py [--mode dryrun|print] SOURCE OUTPUT
dryrun (default): that call throws instead. print: the factory is unchanged and writes wait 60 s."""
import pathlib, re, sys

NAME = 'bulkTransfer'
REPLACEMENT = 'throw TransportException(ErrorCode.WRITE, "DRY_RUN: this build contains no bulk transfer")'

# The composition's only parameter. dryrun keeps the authority's default timeout.
MARKER = '@WRITE_TIMEOUT@'
TIMEOUTS = {'dryrun': '', 'print': ', writeTimeoutMs = 60_000'}

def composition(mode):
    template = pathlib.Path(__file__).with_name('DryRunComposition.kt.inc').read_text(encoding='utf-8')
    if template.count(MARKER) != 1:
        raise ValueError(f'expected exactly one {MARKER} in the composition')
    return template.replace(MARKER, TIMEOUTS[mode])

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
    return text if mode == 'print' else text[:start] + REPLACEMENT + text[end:]

def main(args):
    mode = 'dryrun'
    if args[:1] == ['--mode']:
        mode, args = (args[1] if len(args) > 1 else ''), args[2:]
    if mode not in TIMEOUTS or len(args) != 2:
        raise ValueError('usage: [--mode dryrun|print] SOURCE OUTPUT')
    source, output = (pathlib.Path(a).resolve() for a in args)
    tree = pathlib.Path(__file__).resolve().parents[4]  # repository root
    if output.is_relative_to(tree) or output == source:
        raise ValueError('the output must be outside the source tree')
    original = source.read_text(encoding='utf-8')
    suffix = composition(mode)
    output.write_text(transform(original, mode) + suffix, encoding='utf-8')
    written = output.read_text(encoding='utf-8')
    head, tail = written[:len(written) - len(suffix)], written[len(written) - len(suffix):]
    before, after = original.split('\n'), head.split('\n')
    changed = [i for i, (a, b) in enumerate(zip(before, after)) if a != b]
    if tail != suffix or len(before) != len(after):
        raise ValueError('unexpected output layout')
    appended = f'{suffix.count(chr(10))} composition lines appended'
    if mode == 'print':
        if head != original or written.count(NAME) != 1:
            raise ValueError('the print factory must keep the original and its only transfer')
        print(f'print factory: {len(before) - 1} original lines unchanged, one {NAME} call, {appended}')
    else:
        if NAME in written or len(changed) != 1:
            raise ValueError('the result is not a one-line removal of the transfer plus the composition')
        print(f'dry-run factory: line {changed[0] + 1} replaced, {len(before) - 2} other lines unchanged, {appended}')

if __name__ == '__main__':
    try:
        main(sys.argv[1:])
    except (ValueError, OSError, TypeError) as error:
        sys.exit(f'ERROR: {error}')
