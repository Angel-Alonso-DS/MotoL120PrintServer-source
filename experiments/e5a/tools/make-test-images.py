#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Deterministic synthetic PPM (P6) images; standard library only.

Usage: make-test-images.py OUTPUT_DIR
Each image mixes gradients (top), colour patches (middle) and noise (bottom). noise-letter is extra: pure noise
with the proportions of the Letter imageable area, the worst case for the driver's compression.
"""
import pathlib, random, sys

PATCHES = [(255, 0, 0), (0, 255, 0), (0, 0, 255), (0, 255, 255), (255, 0, 255), (255, 255, 0),
           (0, 0, 0), (255, 255, 255), (128, 128, 128), (224, 172, 135), (80, 120, 40), (135, 190, 235)]
IMAGES = {'camera': (4000, 3000), 'portrait': (3000, 4000), 'small': (1024, 768)}
NOISE = ('noise-letter', (2376, 3132))  # 594x783 pt imageable area, times 4

def rows(width, height, rng):
    gradient_end, patch_end = height * 2 // 5, height * 7 / 10
    ramp = bytes(x * 255 // (width - 1) for x in range(width))
    inverse = bytes(255 - v for v in ramp)
    patches = b''.join(bytes(PATCHES[x * 12 // width]) for x in range(width))
    for y in range(height):
        row = bytearray(width * 3)
        if y < gradient_end:
            level = bytes([y * 255 // gradient_end]) * width
            row[0::3], row[1::3], row[2::3] = ramp, level, inverse
        elif y < patch_end:
            row[:] = patches
        else:
            row[:] = rng.randbytes(width * 3)
        yield row

def write(path, width, height, data):
    with open(path, 'xb') as out:
        out.write(b'P6\n%d %d\n255\n' % (width, height))
        for row in data:
            out.write(row)
    print(f'{path.name} {width}x{height} {path.stat().st_size} bytes')

def main(target):
    target = pathlib.Path(target)
    target.mkdir(parents=True, exist_ok=True)
    for name, (width, height) in IMAGES.items():
        write(target / f'{name}.ppm', width, height, rows(width, height, random.Random(name)))
    name, (width, height) = NOISE
    rng = random.Random(name)
    write(target / f'{name}.ppm', width, height, (rng.randbytes(width * 3) for _ in range(height)))

if __name__ == '__main__':
    main(sys.argv[1])
