#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Contiene fragmentos de testpattern.c de Gutenprint 5.3.5,
# Copyright 2001 Robert Krawitz; GPL-2.0-or-later (véase THIRD_PARTY_NOTICES.md).
"""Create a controlled local copy of Gutenprint's E0 test generator.

The only code change guards the library-provided row buffer, an explicit
upstream omission. Input syntax is pinned and validated by the Android app.
"""
import pathlib
import shutil
import sys

src = pathlib.Path(sys.argv[1])
dst = pathlib.Path(sys.argv[2])
dst.mkdir(parents=True, exist_ok=True)
for name in ('testpattern.c', 'testpattern.h', 'testpatternl.c', 'testpatterny.c', 'testpatterny.h'):
    shutil.copyfile(src / name, dst / name)
p = dst / 'testpattern.c'
s = p.read_text()
old = '''  (void)image;
  (void)byte_limit;
  int depth = global_channel_depth;
  if (! Image_is_valid)'''
new = '''  (void)image;
  int depth = global_channel_depth;
  /* E1-B: this adapter only accepts the fixed E0 RGB8 pattern. */
  if (global_printer_width <= 0 || global_printer_height <= 0 ||
      row < 0 || row >= global_printer_height || depth != 3 ||
      global_bit_depth != 8 ||
      (size_t)global_printer_width > SIZE_MAX / (size_t)depth ||
      (size_t)global_printer_width * (size_t)depth > byte_limit)
    return STP_IMAGE_STATUS_ABORT;
  if (! Image_is_valid)'''
if s.count(old) != 1:
    raise SystemExit('unexpected upstream source; no changes made')
s = '#include <stdint.h>\n' + s.replace(old, new)
old_writer = '''  bytes_written += bytes;
  if (! file)
    return;
  if (file == stderr)
    {
      if (!global_quiet)
\tfwrite(buf, 1, bytes, prn);
    }
  else if (!global_suppress_output)
    {
      fwrite(buf, 1, bytes, prn);
    }'''
new_writer = '''  if (file == stderr) { capture_error(NULL, buf, bytes); return; }
  if (!file || global_suppress_output || e1b_io_error) return;
  if (bytes > E1B_MAX_OUTPUT - bytes_written) { e1b_io_error = EFBIG; return; }
  while (bytes) {
    size_t written = fwrite(buf, 1, bytes, prn);
    bytes_written += written;
    buf += written;
    bytes -= written;
    if (!written || ferror(prn)) { e1b_io_error = errno ? errno : EIO; return; }
  }'''
if s.count(old_writer) != 1:
    raise SystemExit('unexpected upstream output callback')
s = s.replace(old_writer, new_writer)
for obj in ('global_vars', 'v'):
    old = f'stp_set_errfunc({obj}, writefunc);'
    if s.count(old) != 1:
        raise SystemExit('unexpected upstream error callback')
    s = s.replace(old, f'stp_set_errfunc({obj}, capture_error);')
    s = s.replace(f'stp_set_errdata({obj}, stderr);', f'stp_set_errdata({obj}, NULL);')
p.write_text(s)
