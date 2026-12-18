// SPDX-License-Identifier: GPL-3.0-or-later
/* Host utility: PPM (P6, 8 bit) to L120 PRN through render_core. It never talks to a printer. */
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#include "render_core.h"

typedef struct {
  int fd;
  off_t data;
  size_t stride;
} ppm;

/* Next header number, skipping blanks and comments; -1 when there is none. */
static long header_number(FILE *f) {
  int c = fgetc(f);
  while (c == '#' || c == ' ' || c == '\t' || c == '\r' || c == '\n') {
    if (c == '#')
      while (c != '\n' && c != EOF) c = fgetc(f);
    c = fgetc(f);
  }
  long value = -1;
  while (c >= '0' && c <= '9') {
    value = (value < 0 ? 0 : value) * 10 + (c - '0');
    if (value > 1000000) return -1;
    c = fgetc(f);
  }
  /* Exactly one blank ends a number; after maxval the pixel data starts. */
  return c == ' ' || c == '\t' || c == '\r' || c == '\n' ? value : -1;
}

static int read_row(void *context, int y, unsigned char *rgb) {
  ppm *p = context;
  size_t done = 0;
  while (done < p->stride) {
    ssize_t n = pread(p->fd, rgb + done, p->stride - done, p->data + (off_t)y * (off_t)p->stride + (off_t)done);
    if (n > 0) done += (size_t)n;
    else if (!(n < 0 && errno == EINTR)) return 1;
  }
  return 0;
}

static int usage(void) {
  fputs("usage: img2prn --list-options\n"
        "       img2prn [--set Name=Value]... [--top-margin POINTS] INPUT.ppm OUTPUT.prn   (OUTPUT must not exist)\n"
        "--top-margin: minimum distance to the top edge, default 8.5; 0 is how it printed before E5-E.\n"
        "STP_DATA_PATH selects the Gutenprint XML directory.\n", stderr);
  return 2;
}

int main(int argc, char **argv) {
  render_setting settings[16];
  size_t count = 0;
  int i = 1, list = 0, margin_set = 0;
  double margin = 0;
  for (; i < argc && !strncmp(argv[i], "--", 2); i++) {
    if (!strcmp(argv[i], "--list-options")) list = 1;
    else if (!strcmp(argv[i], "--set") && i + 1 < argc && count < 16) {
      char *value = strchr(argv[++i], '=');
      if (!value) return usage();
      *value++ = 0;
      settings[count].name = argv[i];
      settings[count++].value = value;
    } else if (!strcmp(argv[i], "--top-margin") && i + 1 < argc) {
      char *end;
      margin = strtod(argv[++i], &end);
      if (end == argv[i] || *end) return usage();
      margin_set = 1;
    } else return usage();
  }
  if (list ? i != argc : i + 2 != argc) return usage();
  if (render_init(NULL)) {
    fputs("ERROR: Gutenprint initialisation failed\n", stderr);
    return 1;
  }
  if (list) return render_list_options(stdout) ? 1 : 0;

  FILE *f = fopen(argv[i], "rb");
  if (!f) {
    perror(argv[i]);
    return 1;
  }
  long width = -1, height = -1, maxval = -1;
  if (fgetc(f) == 'P' && fgetc(f) == '6') {
    width = header_number(f);
    height = header_number(f);
    maxval = header_number(f);
  }
  long data = ftell(f);
  struct stat st;
  if (width < 1 || height < 1 || maxval != 255 || data < 0 || fstat(fileno(f), &st) ||
      st.st_size - data < (off_t)width * height * 3) {
    fprintf(stderr, "ERROR: %s is not a complete 8-bit P6 image\n", argv[i]);
    fclose(f);
    return 1;
  }
  ppm input = {fileno(f), (off_t)data, (size_t)width * 3};
  int out = open(argv[i + 1], O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0600);
  if (out < 0) {
    perror(argv[i + 1]);
    fclose(f);
    return 1;
  }
  render_source source = {&input, read_row};
  render_options options = {settings, count, 0, 0, margin, margin_set};
  render_result r;
  int code = render(&source, (int)width, (int)height, &options, out, &r);
  if (close(out) && !code) code = RENDER_E_OUTPUT;
  fclose(f);
  if (code) {
    unlink(argv[i + 1]);
    fprintf(stderr, "ERROR %s: %s", render_error_name(code), r.message);
    return 1;
  }
  fprintf(stderr, "ok bytes=%llu source=%ldx%ld dpi=%gx%g rotated=%d passes=%d image_pt=%gx%g at %g,%g area_pt=%gx%g\n",
          r.bytes, width, height, r.xdpi, r.ydpi, r.rotated, r.passes, r.width, r.height, r.left, r.top, r.area_width, r.area_height);
  return 0;
}
