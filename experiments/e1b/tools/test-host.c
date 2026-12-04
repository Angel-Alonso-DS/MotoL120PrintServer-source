// SPDX-License-Identifier: GPL-2.0-or-later
/* GPL-2.0-or-later test of the E0 generator copy, never sent to a printer. */
#include <stddef.h>
#include <stdio.h>
#include <limits.h>
#define E1B_MAX_OUTPUT (64u * 1024u * 1024u)
static int e1b_io_error;
static void capture_error(void *ignored, const char *data, size_t size) {
  (void)ignored;
  fwrite(data, 1, size, stderr);
}
#define main upstream_testpattern_cli_main
#include "testpattern.c"
#undef main
extern void yyrestart(FILE *);
extern int yylex_destroy(void);
int main(int argc, char **argv) {
  if (argc != 4 || stp_init() || !stp_get_printer_by_driver("escp2-l120")) return 1;
  unsigned char short_row[8] = {0};
  global_printer_width = 3; global_printer_height = 2;
  global_channel_depth = 3; global_bit_depth = 8; Image_is_valid = 1;
  if (Image_get_row(&theImage, short_row, sizeof short_row, 0) != STP_IMAGE_STATUS_ABORT ||
      Image_get_row(&theImage, short_row, sizeof short_row, -1) != STP_IMAGE_STATUS_ABORT) return 4;
  global_printer_width = INT_MAX;
  if (Image_get_row(&theImage, short_row, sizeof short_row, 0) != STP_IMAGE_STATUS_ABORT) return 4;
  Image_is_valid = 0;
  FILE *read_only = fopen(argv[1], "rb");
  if (!read_only || setvbuf(read_only, NULL, _IONBF, 0)) return 5;
  global_suppress_output = 0; e1b_io_error = 0; bytes_written = 0;
  writefunc(read_only, "x", 1);
  if (!e1b_io_error) return 6;
  e1b_io_error = 0; bytes_written = E1B_MAX_OUTPUT;
  writefunc(read_only, "x", 1);
  if (e1b_io_error != EFBIG) return 7;
  fclose(read_only);
  for (int i = 2; i < 4; i++) {
    FILE *pattern = fopen(argv[1], "rb");
    FILE *result = fopen(argv[i], "wb");
    if (!pattern || !result) return 2;
    output = result;
    e1b_io_error = 0;
    yyrestart(pattern);
    int status = do_print();
    fprintf(stderr, "input_width=%d input_height=%d channels=%d bit_depth=%d\n",
            global_printer_width, global_printer_height, global_channel_depth, global_bit_depth);
    yylex_destroy();
    if (global_vars) { stp_vars_destroy(global_vars); global_vars = NULL; }
    if (global_printer) { free(global_printer); global_printer = NULL; }
    if (static_testpatterns) { stp_free(static_testpatterns); static_testpatterns = NULL; }
    int err = e1b_io_error || ferror(result) || fflush(result);
    if (fclose(result)) err = 1;
    fclose(pattern);
    output = NULL;
    if (status || err || !bytes_written) return 3;
  }
  return 0;
}
