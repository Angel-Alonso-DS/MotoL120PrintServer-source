// SPDX-License-Identifier: GPL-3.0-or-later
/* Host tests of rgb_source and of the eight EXIF orientations of render_core. Built with ASan and UBSan. */
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "render_core.h"
#include "rgb_source.h"

#define CHECK(condition) do { if (!(condition)) { \
  fprintf(stderr, "FAILED line %d: %s\n%s\n", __LINE__, #condition, last.message); exit(1); } } while (0)

static render_result last;
static const char *directory;

/* A picture with no symmetry: a colour gradient and an off-centre block. */
static unsigned char *picture(int width, int height) {
  unsigned char *p = malloc((size_t)width * height * 3);
  if (!p) exit(1);
  for (int y = 0; y < height; y++)
    for (int x = 0; x < width; x++) {
      unsigned char *q = p + ((size_t)y * width + x) * 3;
      q[0] = (unsigned char)(x * 255 / width);
      q[1] = (unsigned char)(y * 255 / height);
      q[2] = x < width / 3 && y < height / 4 ? 255 : 0;
    }
  return p;
}

/* What a viewer shows for a stored picture with an EXIF orientation: each stored pixel is placed where the
 * definition of the tag puts it. Written independently of the core's mapping. */
static unsigned char *shown(const unsigned char *stored, int width, int height, int orientation, int *sw, int *sh) {
  *sw = orientation >= 5 ? height : width;
  *sh = orientation >= 5 ? width : height;
  unsigned char *p = malloc((size_t)width * height * 3);
  if (!p) exit(1);
  for (int y = 0; y < height; y++)
    for (int x = 0; x < width; x++) {
      int u = 0, v = 0;
      switch (orientation) {
        case 1: u = x; v = y; break;                          /* row 0 top, column 0 left */
        case 2: u = width - 1 - x; v = y; break;              /* top, right */
        case 3: u = width - 1 - x; v = height - 1 - y; break; /* bottom, right */
        case 4: u = x; v = height - 1 - y; break;             /* bottom, left */
        case 5: u = y; v = x; break;                          /* row 0 left, column 0 top */
        case 6: u = height - 1 - y; v = x; break;             /* right, top */
        case 7: u = height - 1 - y; v = width - 1 - x; break; /* right, bottom */
        case 8: u = y; v = width - 1 - x; break;              /* left, bottom */
      }
      memcpy(p + ((size_t)v * *sw + u) * 3, stored + ((size_t)y * width + x) * 3, 3);
    }
  return p;
}

static void save(const char *path, const unsigned char *data, size_t size) {
  FILE *f = fopen(path, "wb");
  if (!f || fwrite(data, 1, size, f) != size || fclose(f)) exit(1);
}

typedef struct { unsigned char *data; size_t size; } blob;

static blob print(const char *path, int width, int height, int orientation, size_t band) {
  static const render_setting draft[] = {{"Quality", "Draft"}, {"MediaType", "Plain"}, {"PrintingMode", "Color"}};
  render_options options = {draft, 3, band, 0, 0, 0};
  rgb_source source;
  CHECK(!rgb_source_open(&source, path, width, height));
  render_source rows = {&source, rgb_source_read_row};
  char out[4096];
  snprintf(out, sizeof out, "%s/out.prn", directory);
  int fd = open(out, O_RDWR | O_CREAT | O_TRUNC, 0600);
  CHECK(fd >= 0);
  CHECK(render_oriented(&rows, width, height, orientation, &options, fd, &last) == RENDER_OK);
  blob result = {malloc((size_t)last.bytes), (size_t)last.bytes};
  CHECK(result.data && pread(fd, result.data, result.size, 0) == (ssize_t)result.size);
  close(fd);
  rgb_source_close(&source);
  return result;
}

static void test_source(void) {
  char path[4096];
  snprintf(path, sizeof path, "%s/source.rgb", directory);
  unsigned char *p = picture(7, 5), row[21];
  save(path, p, 105);
  rgb_source s;
  CHECK(rgb_source_open(&s, path, 7, 6) && rgb_source_open(&s, path, 5, 7 - 1) && rgb_source_open(&s, path, 0, 5));
  CHECK(rgb_source_open(&s, path, RENDER_MAX_SIDE + 1, 1) && rgb_source_open(&s, "/nonexistent", 7, 5));
  CHECK(rgb_source_open(&s, directory, 7, 5) && s.fd == -1);
  CHECK(!rgb_source_open(&s, path, 7, 5));
  static const int order[] = {4, 0, 0, 3, 1, 4, 2};
  for (size_t i = 0; i < sizeof order / sizeof *order; i++)
    CHECK(!rgb_source_read_row(&s, order[i], row) && !memcmp(row, p + order[i] * 21, 21));
  CHECK(rgb_source_read_row(&s, -1, row) && rgb_source_read_row(&s, 5, row));
  CHECK(!truncate(path, 50));
  CHECK(!rgb_source_read_row(&s, 1, row) && rgb_source_read_row(&s, 4, row));
  rgb_source_close(&s);
  rgb_source_close(&s);
  CHECK(rgb_source_read_row(&s, 0, row));
  free(p);
  puts("N01 the RGB file source is re-readable in any order and refuses what does not match PASS");
}

static void test_orientations(void) {
  static const int sizes[][2] = {{96, 64}, {64, 96}, {80, 80}};
  char stored_path[4096], shown_path[4096];
  snprintf(stored_path, sizeof stored_path, "%s/stored.rgb", directory);
  snprintf(shown_path, sizeof shown_path, "%s/shown.rgb", directory);
  for (size_t s = 0; s < 3; s++) {
    int width = sizes[s][0], height = sizes[s][1];
    unsigned char *stored = picture(width, height);
    save(stored_path, stored, (size_t)width * height * 3);
    blob outputs[8];
    for (int o = 1; o <= 8; o++) {
      int sw, sh;
      unsigned char *reference = shown(stored, width, height, o, &sw, &sh);
      save(shown_path, reference, (size_t)sw * sh * 3);
      blob expected = print(shown_path, sw, sh, 1, 0);
      CHECK(last.rotated == (sw > sh));
      static const size_t bands[] = {0, 1, 1000};
      for (size_t b = 0; b < 3; b++) {
        blob actual = print(stored_path, width, height, o, bands[b]);
        CHECK(actual.size == expected.size && !memcmp(actual.data, expected.data, actual.size));
        CHECK(last.rotated == (sw > sh));
        free(actual.data);
      }
      outputs[o - 1] = expected;
      free(reference);
    }
    /* The comparison means something: orientations that leave the picture with the same shape (all eight of a
     * square one, 1-4 or 5-8 otherwise) print differently. Across the two shapes outputs may rightly coincide:
     * a landscape picture turned to fit is the same page as that picture stored with orientation 6. */
    for (int a = 0; a < 8; a++)
      for (int b = a + 1; b < 8; b++)
        if (width == height || (a < 4) == (b < 4))
          CHECK(outputs[a].size != outputs[b].size || memcmp(outputs[a].data, outputs[b].data, outputs[a].size));
    if (width > height) /* orientations 1 and 6 */
      CHECK(outputs[0].size == outputs[5].size && !memcmp(outputs[0].data, outputs[5].data, outputs[0].size));
    for (int a = 0; a < 8; a++) free(outputs[a].data);
    free(stored);
  }
  puts("N02 the eight EXIF orientations print as their reference rotations, whatever the band size PASS");
}

static void test_limits(void) {
  char path[4096], out[4096];
  snprintf(path, sizeof path, "%s/limit.rgb", directory);
  snprintf(out, sizeof out, "%s/limit.prn", directory);
  unsigned char *p = picture(64, 96);
  save(path, p, 64 * 96 * 3);
  rgb_source s;
  CHECK(!rgb_source_open(&s, path, 64, 96));
  render_source rows = {&s, rgb_source_read_row};
  render_options capped = {0, 0, 0, 1000, 0, 0};
  for (int o = 1; o <= 8; o++) {
    int fd = open(out, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    CHECK(render_oriented(&rows, 64, 96, o, &capped, fd, &last) == RENDER_E_LIMIT);
    CHECK(lseek(fd, 0, SEEK_END) <= 1000);
    close(fd);
  }
  static const int bad[] = {0, 9, -1, 2147483647};
  for (size_t i = 0; i < 4; i++) {
    int fd = open(out, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    CHECK(render_oriented(&rows, 64, 96, bad[i], 0, fd, &last) == RENDER_E_ARGUMENT && lseek(fd, 0, SEEK_END) == 0);
    close(fd);
  }
  rgb_source_close(&s);
  free(p);
  puts("N03 the output limit holds in every orientation; unknown orientations are refused PASS");
}

/* Rows from memory; raises the flag after `after` rows and counts every read asked for. */
typedef struct {
  const unsigned char *pixels;
  int width, after, reads;
  volatile unsigned char cancel;
} counted;

static int counted_row(void *context, int y, unsigned char *row) {
  counted *c = context;
  memcpy(row, c->pixels + (size_t)y * c->width * 3, (size_t)c->width * 3);
  if (++c->reads == c->after) c->cancel = 1;
  return 0;
}

static void test_cancel(void) {
  char path[4096], out[4096];
  snprintf(path, sizeof path, "%s/cancel.rgb", directory);
  snprintf(out, sizeof out, "%s/cancel.prn", directory);
  unsigned char *p = picture(64, 96), row[192];
  save(path, p, 64 * 96 * 3);
  rgb_source s;
  CHECK(!rgb_source_open(&s, path, 64, 96) && !s.cancel);
  volatile unsigned char flag = 0;
  s.cancel = &flag;
  CHECK(!rgb_source_read_row(&s, 0, row));
  flag = 1;
  CHECK(rgb_source_read_row(&s, 0, row));
  render_source rows = {&s, rgb_source_read_row};
  for (int o = 1; o <= 8; o++) {
    int fd = open(out, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    CHECK(render_oriented(&rows, 64, 96, o, 0, fd, &last) == RENDER_E_SOURCE);
    close(fd);
  }
  rgb_source_close(&s);
  /* The core's own check, with a source that knows nothing of the flag. A portrait picture stored upright is
   * printed row by row: nothing is read after the flag. The same pixels as a landscape picture go through a
   * rotation band in all eight orientations: the flag raised on the band's last read still aborts, although the
   * rows left to print are already in memory. */
  static const int shapes[][3] = {{64, 96, 40}, {96, 64, 64}}; /* width, height, reads before the flag */
  counted c = {p, 0, 0, 0, 0};
  render_source memory = {&c, counted_row};
  render_set_cancel(&c.cancel);
  for (int shape = 0; shape < 2; shape++) {
    c.width = shapes[shape][0];
    c.after = shapes[shape][2];
    for (int o = 1; o <= (shape ? 8 : 4); o++) {
      c.reads = 0;
      c.cancel = 0;
      int fd = open(out, O_WRONLY | O_CREAT | O_TRUNC, 0600);
      CHECK(render_oriented(&memory, c.width, shapes[shape][1], o, 0, fd, &last) == RENDER_E_SOURCE);
      CHECK(c.reads == c.after && strstr(last.message, "cancelled"));
      close(fd);
    }
  }
  render_set_cancel(NULL);
  c.width = 64;
  c.after = 0;
  c.cancel = 1;
  int fd = open(out, O_WRONLY | O_CREAT | O_TRUNC, 0600);
  CHECK(render_oriented(&memory, 64, 96, 6, 0, fd, &last) == RENDER_OK); /* without the flag, as before */
  close(fd);
  free(p);
  puts("N05 a raised cancel flag aborts the render at the next row, in the source and in the core PASS");
}

int main(int argc, char **argv) {
  if (argc != 2) return 2;
  directory = argv[1];
  CHECK(render_init(NULL) == RENDER_OK);
  test_source();
  test_orientations();
  test_limits();
  test_cancel();
  return 0;
}
