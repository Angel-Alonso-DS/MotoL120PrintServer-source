// SPDX-License-Identifier: GPL-3.0-or-later
/* Host tests of render_core. Built twice by tools/test.sh: with AddressSanitizer/LeakSanitizer, and plain
 * to watch the heap across repeated renders. */
#include <fcntl.h>
#include <malloc.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "render_core.h"

#define CHECK(condition) do { if (!(condition)) { \
  fprintf(stderr, "FAILED line %d: %s\n%s\n", __LINE__, #condition, last.message); exit(1); } } while (0)

static render_result last;
static int cases;
static void passed(const char *name) { cases++; printf("%s PASS\n", name); }

/* A generated picture. When rotated_of is set it yields that picture already rotated 90 degrees clockwise. */
typedef struct picture {
  int width, height;
  const struct picture *rotated_of;
  int fail_at; /* fail on this call (1-based); 0 never */
  int calls, previous, restarts;
} picture;

static void pixel(const picture *p, int x, int y, unsigned char *out) {
  if (p->rotated_of) {
    pixel(p->rotated_of, y, p->rotated_of->height - 1 - x, out);
    return;
  }
  out[0] = (unsigned char)(x * 255 / p->width);
  out[1] = (unsigned char)(y * 255 / p->height);
  out[2] = (unsigned char)((x / 7 + y / 5) % 2 * 200);
}

static int read_row(void *context, int y, unsigned char *rgb) {
  picture *p = context;
  if (++p->calls == p->fail_at) return 1;
  if (y < 0 || y >= p->height) return 1;
  if (y <= p->previous) p->restarts++;
  p->previous = y;
  for (int x = 0; x < p->width; x++) pixel(p, x, y, rgb + x * 3);
  return 0;
}

static int temporary(void) {
  char path[] = "/tmp/e5a-test-XXXXXX";
  int fd = mkstemp(path);
  if (fd < 0 || unlink(path)) exit(1);
  return fd;
}

typedef struct { unsigned char *data; size_t size; } blob;

static int run(picture *p, const render_options *options, blob *output) {
  render_source source = {p, read_row};
  int fd = temporary();
  p->calls = 0;
  p->previous = -1;
  p->restarts = 0;
  int code = render(&source, p->width, p->height, options, fd, &last);
  if (output) {
    off_t size = lseek(fd, 0, SEEK_END);
    output->size = (size_t)size;
    output->data = malloc(output->size + 1);
    if (!output->data || pread(fd, output->data, output->size, 0) != size) exit(1);
    CHECK(code != RENDER_OK || output->size == last.bytes);
  }
  close(fd);
  return code;
}

static int same(const blob *a, const blob *b) { return a->size == b->size && !memcmp(a->data, b->data, a->size); }

static const render_setting draft[] = {{"Quality", "Draft"}, {"MediaType", "Plain"}, {"PrintingMode", "Color"}};
static const render_options fast = {draft, 3, 0, 0, 0, 0};

static void test_dimensions(void) {
  static const int bad[][2] = {{0, 10}, {10, 0}, {0, 0}, {-1, 10}, {RENDER_MAX_SIDE + 1, 1}, {1, RENDER_MAX_SIDE + 1},
                               {RENDER_MAX_SIDE, RENDER_MAX_SIDE}, {2147483647, 2147483647}};
  picture p = {8, 8, 0, 0, 0, 0, 0};
  render_source source = {&p, read_row};
  for (size_t i = 0; i < sizeof bad / sizeof *bad; i++) {
    int fd = temporary();
    CHECK(render(&source, bad[i][0], bad[i][1], &fast, fd, &last) == RENDER_E_ARGUMENT);
    CHECK(last.bytes == 0 && lseek(fd, 0, SEEK_END) == 0 && p.calls == 0);
    close(fd);
  }
  render_source empty = {&p, 0};
  int fd = temporary();
  CHECK(render(0, 8, 8, &fast, fd, &last) == RENDER_E_ARGUMENT);
  CHECK(render(&empty, 8, 8, &fast, fd, &last) == RENDER_E_ARGUMENT);
  CHECK(render(&source, 8, 8, &fast, -1, &last) == RENDER_E_ARGUMENT);
  CHECK(render(&source, 8, 8, &fast, fd, 0) == RENDER_E_ARGUMENT);
  close(fd);
  passed("T01 zero, negative and huge dimensions and missing arguments are refused without output");
}

static void test_options(void) {
  static const render_setting bad[] = {{"Quality", "Sublime"}, {"MediaType", "Gold"}, {"NoSuchParameter", "1"},
                                       {"Brightness", "2"}, {"PageSize", "A4"}, {"InputImageType", "Grayscale"},
                                       {"ChannelBitDepth", "16"}, {"Resolution", "9999dpi"}, {"Quality", 0}};
  picture p = {60, 80, 0, 0, 0, 0, 0};
  for (size_t i = 0; i < sizeof bad / sizeof *bad; i++) {
    render_options options = {&bad[i], 1, 0, 0, 0, 0};
    blob out;
    CHECK(run(&p, &options, &out) == RENDER_E_OPTION && out.size == 0 && p.calls == 0 && last.message[0]);
    free(out.data);
  }
  render_options missing = {0, 2, 0, 0, 0, 0};
  CHECK(run(&p, &missing, 0) == RENDER_E_ARGUMENT);
  passed("T02 unknown, fixed or unoffered settings are refused without output");
}

static void test_source_failure(void) {
  picture portrait = {90, 120, 0, 0, 0, 0, 0}, landscape = {120, 90, 0, 0, 0, 0, 0};
  picture *both[] = {&portrait, &landscape};
  for (int i = 0; i < 2; i++) {
    CHECK(run(both[i], &fast, 0) == RENDER_OK);
    int calls = both[i]->calls;
    int at[] = {1, calls / 2, calls};
    for (int k = 0; k < 3; k++) {
      both[i]->fail_at = at[k];
      CHECK(run(both[i], &fast, 0) == RENDER_E_SOURCE);
      CHECK(both[i]->calls == at[k]); /* nothing is read after the failure */
    }
    both[i]->fail_at = 0;
    CHECK(run(both[i], &fast, 0) == RENDER_OK);
  }
  passed("T03 a source failing at the start, halfway or at the end aborts, and the core stays usable");
}

static void test_output_failure(void) {
  picture p = {90, 120, 0, 0, 0, 0, 0};
  render_source source = {&p, read_row};
  int full = open("/dev/full", O_WRONLY), read_only = open("/dev/null", O_RDONLY);
  CHECK(full >= 0 && read_only >= 0);
  p.previous = -1;
  CHECK(render(&source, p.width, p.height, &fast, full, &last) == RENDER_E_OUTPUT);
  p.previous = -1;
  CHECK(render(&source, p.width, p.height, &fast, read_only, &last) == RENDER_E_OUTPUT);
  close(full);
  close(read_only);
  render_options capped = {draft, 3, 0, 1000, 0, 0};
  blob out;
  CHECK(run(&p, &capped, &out) == RENDER_E_LIMIT && out.size <= 1000);
  free(out.data);
  passed("T04 write errors and the output limit are reported");
}

static void test_determinism(void) {
  picture p = {90, 120, 0, 0, 0, 0, 0};
  blob a, b;
  CHECK(run(&p, &fast, &a) == RENDER_OK && run(&p, &fast, &b) == RENDER_OK);
  CHECK(a.size > 0 && same(&a, &b));
  free(a.data);
  free(b.data);
  passed("T05 two renders of the same input are identical");
}

static void test_rotation(void) {
  picture landscape = {400, 300, 0, 0, 0, 0, 0}, turned = {300, 400, &landscape, 0, 0, 0, 0};
  blob direct, rotated, banded;
  CHECK(run(&turned, &fast, &direct) == RENDER_OK && !last.rotated && last.passes == 1 && turned.restarts == 0);
  CHECK(run(&landscape, &fast, &rotated) == RENDER_OK && last.rotated && last.passes == 1);
  CHECK(same(&direct, &rotated));
  render_options narrow = fast;
  narrow.rotate_buffer_bytes = 1; /* one output row per pass */
  CHECK(run(&landscape, &narrow, &banded) == RENDER_OK && last.passes > 10);
  CHECK(landscape.restarts == last.passes - 1 && same(&banded, &rotated));
  free(direct.data);
  free(rotated.data);
  free(banded.data);
  passed("T06 a landscape image equals its clockwise rotation, whatever the band size");
}

static void test_fit(void) {
  static const int sizes[][2] = {{4000, 3000}, {3000, 4000}, {1024, 768}, {500, 500}, {1600, 100}, {100, 1600}, {1, 1}};
  for (size_t i = 0; i < sizeof sizes / sizeof *sizes; i++) {
    picture p = {sizes[i][0], sizes[i][1], 0, 0, 0, 0, 0};
    CHECK(run(&p, &fast, 0) == RENDER_OK);
    double w = last.rotated ? p.height : p.width, h = last.rotated ? p.width : p.height;
    CHECK(last.rotated == (p.width > p.height));
    CHECK(last.left >= last.area_left && last.top >= last.area_top);
    CHECK(last.left + last.width <= last.area_left + last.area_width);
    CHECK(last.top + last.height <= last.area_top + last.area_height);
    /* touches one pair of edges, keeps the proportions within a point, and is centred */
    CHECK(last.area_width - last.width < 1.5 || last.area_height - last.height < 1.5);
    CHECK(fabs(last.width - last.height * w / h) <= fmax(1.0, w / h) + 1e-9);
    CHECK(fabs((last.left - last.area_left) - (last.area_left + last.area_width - last.left - last.width)) <= 1.0);
    CHECK(fabs((last.top - last.area_top) - (last.area_top + last.area_height - last.top - last.height)) <= 1.0);
  }
  passed("T07 fit: inside the imageable area, proportions kept, centred, rotated when landscape");
}

/* The L120 declares no top margin: the core imposes one, and only at the top. */
static void test_top_margin(void) {
  static const int sizes[][2] = {{4000, 3000}, {3000, 4000}, {500, 500}, {100, 1600}};
  for (size_t i = 0; i < sizeof sizes / sizeof *sizes; i++) {
    picture p = {sizes[i][0], sizes[i][1], 0, 0, 0, 0, 0};
    render_options none = fast, nine = fast, big = fast;
    none.top_margin_set = 1; /* 0 pt: as before the margin existed */
    nine.top_margin_set = 1;
    nine.top_margin_pt = 8.5; /* the default, said aloud */
    big.top_margin_set = 1;
    big.top_margin_pt = 100;
    blob by_default, said, zero;
    CHECK(run(&p, &none, &zero) == RENDER_OK);
    render_result before = last;
    CHECK(before.area_top == 0);
    CHECK(run(&p, &fast, &by_default) == RENDER_OK);
    render_result now = last;
    CHECK(run(&p, &nine, &said) == RENDER_OK && same(&by_default, &said));
    CHECK(now.top >= 8.5 && now.area_top >= 8.5 && now.area_top < 9.5);
    CHECK(now.area_left == before.area_left && now.area_width == before.area_width);
    CHECK(now.area_top + now.area_height == before.area_top + before.area_height); /* same bottom edge */
    CHECK(now.rotated == before.rotated && now.width <= before.width + 1e-9 && now.height <= before.height + 1e-9);
    CHECK(now.top + now.height <= now.area_top + now.area_height);
    CHECK(fabs((now.top - now.area_top) - (now.area_top + now.area_height - now.top - now.height)) <= 1.0); /* centred */
    double w = now.rotated ? p.height : p.width, h = now.rotated ? p.width : p.height;
    CHECK(fabs(now.width - now.height * w / h) <= fmax(1.0, w / h) + 1e-9); /* not deformed */
    CHECK(!same(&by_default, &zero)); /* the PRN changes */
    blob wide;
    CHECK(run(&p, &big, &wide) == RENDER_OK && last.area_top == 100 && last.top >= 100 && last.height < now.height + 1e-9);
    free(by_default.data); free(said.data); free(zero.data); free(wide.data);
  }
  /* A tall picture is the one the margin shrinks; a wide one, limited by the width, only moves down. */
  picture tall = {3000, 4000, 0, 0, 0, 0, 0}, wide = {4000, 3000, 0, 0, 0, 0, 0};
  render_options zero = fast;
  zero.top_margin_set = 1;
  CHECK(run(&tall, &zero, 0) == RENDER_OK);
  double tall_before = last.height;
  CHECK(run(&tall, &fast, 0) == RENDER_OK && last.height < tall_before && last.top >= 8.5);
  CHECK(run(&wide, &zero, 0) == RENDER_OK);
  double wide_before = last.height;
  CHECK(run(&wide, &fast, 0) == RENDER_OK && last.height <= wide_before && last.top >= 8.5);
  /* Bounds: zero and half the page are fine; below zero, over half the page and not a number are refused. */
  picture p = {120, 90, 0, 0, 0, 0, 0};
  static const double refused[] = {-0.001, -1, 396.001, 792, 1e9, NAN, -INFINITY, INFINITY};
  for (size_t i = 0; i < sizeof refused / sizeof *refused; i++) {
    render_options options = fast;
    options.top_margin_set = 1;
    options.top_margin_pt = refused[i];
    blob out;
    CHECK(run(&p, &options, &out) == RENDER_E_ARGUMENT && out.size == 0 && strstr(last.message, "top margin"));
    free(out.data);
  }
  static const double accepted[] = {0, 396};
  for (size_t i = 0; i < 2; i++) {
    render_options options = fast;
    options.top_margin_set = 1;
    options.top_margin_pt = accepted[i];
    CHECK(run(&p, &options, 0) == RENDER_OK);
  }
  render_options ignored = fast; /* not set: the value is not read */
  ignored.top_margin_pt = -5;
  CHECK(run(&p, &ignored, 0) == RENDER_OK);
  passed("T09 top margin: 8.5 pt by default, 0 as before, only the top moves, out-of-range values refused");
}

/* Sanitizer build: repetition feeds LeakSanitizer. Plain build: the heap in use must stop growing. */
static void test_repetition(void) {
  picture p = {120, 90, 0, 0, 0, 0, 0};
  picture broken = {90, 120, 0, 0, 0, 0, 0};
  static const render_setting bad = {"Quality", "Sublime"};
  render_options rejected = {&bad, 1, 0, 0, 0, 0};
#ifdef __SANITIZE_ADDRESS__
  for (int i = 0; i < 10; i++) {
    CHECK(run(&p, &fast, 0) == RENDER_OK);
    broken.fail_at = 40;
    CHECK(run(&broken, &fast, 0) == RENDER_E_SOURCE);
    CHECK(run(&p, &rejected, 0) == RENDER_E_OPTION);
  }
  passed("T08 30 renders, ending well or badly, under LeakSanitizer");
#else
  size_t warm = 0;
  for (int i = 0; i < 45; i++) {
    CHECK(run(&p, &fast, 0) == RENDER_OK);
    broken.fail_at = 40;
    CHECK(run(&broken, &fast, 0) == RENDER_E_SOURCE);
    CHECK(run(&p, &rejected, 0) == RENDER_E_OPTION);
    if (i == 4) warm = mallinfo2().uordblks;
  }
  long long growth = (long long)mallinfo2().uordblks - (long long)warm;
  printf("heap in use after 5 rounds: %zu bytes; growth over 40 more rounds (120 renders): %lld bytes\n", warm, growth);
  CHECK(growth < 64 * 1024);
  passed("T08 heap does not grow across repeated renders");
#endif
}

int main(void) {
  picture p = {8, 8, 0, 0, 0, 0, 0};
  render_source source = {&p, read_row};
  CHECK(render(&source, 8, 8, &fast, 1, &last) == RENDER_E_INIT && render_list_options(stdout) == RENDER_E_INIT);
  CHECK(render_init(0) == RENDER_OK && render_init(0) == RENDER_OK);
  passed("T00 nothing renders before render_init");
  test_dimensions();
  test_options();
  test_source_failure();
  test_output_failure();
  test_determinism();
  test_rotation();
  test_fit();
  test_top_margin();
  test_repetition();
  printf("render_core: %d cases PASS\n", cases);
  return 0;
}
