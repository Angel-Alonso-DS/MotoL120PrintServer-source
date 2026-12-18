// SPDX-License-Identifier: GPL-3.0-or-later
#include "render_core.h"

#include <errno.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include <gutenprint/gutenprint.h>

#define DRIVER "escp2-l120"
#define OUTPUT_BUFFER 65536

/* The only state kept between calls. */
static int initialized;

typedef struct {
  const render_source *source;
  int source_width, source_height;
  int width, height; /* as Gutenprint sees the image, after orientation and rotation */
  int rotated;
  /* How an output pixel (column c, row r) maps to the source: with transpose, r walks source columns and c
   * source rows; flip_x and flip_y reverse the source axis they end up on. */
  int transpose, flip_x, flip_y;
  /* transpose: band_rows output rows (source columns) starting at band_start */
  unsigned char *band, *row;
  int band_capacity, band_start, band_rows;
  int passes;
  int out_fd;
  unsigned char *buffer;
  size_t buffered;
  unsigned long long bytes, max_bytes;
  int error; /* first RENDER_E_* */
  render_result *result;
} job;

const char *render_error_name(int code) {
  static const char *const names[] = {"OK", "INIT", "ARGUMENT", "OPTION", "SOURCE", "OUTPUT", "LIMIT", "MEMORY", "GUTENPRINT"};
  return code >= 0 && code <= RENDER_E_GUTENPRINT ? names[code] : "UNKNOWN";
}

static void append(render_result *result, const char *text, size_t length) {
  size_t used = strlen(result->message);
  size_t room = sizeof(result->message) - 1 - used;
  if (length > room) length = room;
  memcpy(result->message + used, text, length);
  result->message[used + length] = 0;
}

static int fail(job *j, int code, const char *text) {
  if (!j->error) {
    j->error = code;
    append(j->result, text, strlen(text));
    append(j->result, "\n", 1);
  }
  return code;
}

static void capture(void *data, const char *text, size_t length) {
  append(((job *)data)->result, text, length);
}

/* ---- output ---- */

static void flush_output(job *j) {
  size_t done = 0;
  while (done < j->buffered && !j->error) {
    ssize_t n = write(j->out_fd, j->buffer + done, j->buffered - done);
    if (n > 0) done += (size_t)n;
    else if (n < 0 && errno == EINTR) continue;
    else fail(j, RENDER_E_OUTPUT, n < 0 ? strerror(errno) : "write made no progress");
  }
  j->bytes += done;
  j->buffered = 0;
}

static void write_output(void *data, const char *bytes, size_t length) {
  job *j = data;
  if (j->error) return; /* Gutenprint cannot be told to stop here; get_row aborts */
  if (length > j->max_bytes - j->bytes - j->buffered) {
    fail(j, RENDER_E_LIMIT, "output limit exceeded");
    return;
  }
  while (length && !j->error) {
    size_t n = OUTPUT_BUFFER - j->buffered;
    if (n > length) n = length;
    memcpy(j->buffer + j->buffered, bytes, n);
    j->buffered += n;
    bytes += n;
    length -= n;
    if (j->buffered == OUTPUT_BUFFER) flush_output(j);
  }
}

/* ---- stp_image_t over the row source ---- */

static void image_init(stp_image_t *image) { (void)image; }
static void image_reset(stp_image_t *image) { (void)image; }
static void image_conclude(stp_image_t *image) { (void)image; }
static int image_width(stp_image_t *image) { return ((job *)image->rep)->width; }
static int image_height(stp_image_t *image) { return ((job *)image->rep)->height; }
static const char *image_appname(stp_image_t *image) { (void)image; return "MotoL120PrintServer e5a"; }

static const volatile unsigned char *cancel_flag; /* NULL: renders cannot be cancelled */

void render_set_cancel(const volatile unsigned char *flag) { cancel_flag = flag; }

static int read_source(job *j, int y, unsigned char *rgb) {
  if (j->source->read_row(j->source->context, y, rgb)) return fail(j, RENDER_E_SOURCE, "the row source failed");
  return 0;
}

/* Output row r is source column r (from the right when flip_x), gathered over all source rows. */
static int load_band(job *j, int start) {
  size_t stride = (size_t)j->width * 3;
  int rows = j->height - start < j->band_capacity ? j->height - start : j->band_capacity;
  j->band_rows = 0;
  j->passes++;
  for (int y = 0; y < j->source_height; y++) {
    if (read_source(j, y, j->row)) return j->error;
    size_t column = (size_t)(j->flip_y ? j->source_height - 1 - y : y) * 3;
    for (int b = 0; b < rows; b++) {
      int x = j->flip_x ? j->source_width - 1 - (start + b) : start + b;
      memcpy(j->band + (size_t)b * stride + column, j->row + (size_t)x * 3, 3);
    }
  }
  j->band_start = start;
  j->band_rows = rows;
  return 0;
}

static stp_image_status_t image_get_row(stp_image_t *image, unsigned char *data, size_t byte_limit, int row) {
  job *j = image->rep;
  size_t stride = (size_t)j->width * 3;
  if (j->error) return STP_IMAGE_STATUS_ABORT;
  if (cancel_flag && *cancel_flag) {
    fail(j, RENDER_E_SOURCE, "cancelled");
    return STP_IMAGE_STATUS_ABORT;
  }
  if (row < 0 || row >= j->height || byte_limit < stride) {
    fail(j, RENDER_E_GUTENPRINT, "row request out of range");
    return STP_IMAGE_STATUS_ABORT;
  }
  if (!j->transpose) {
    if (read_source(j, j->flip_y ? j->source_height - 1 - row : row, data)) return STP_IMAGE_STATUS_ABORT;
    if (j->flip_x)
      for (size_t a = 0, b = stride - 3; a < b; a += 3, b -= 3) {
        unsigned char pixel[3];
        memcpy(pixel, data + a, 3);
        memcpy(data + a, data + b, 3);
        memcpy(data + b, pixel, 3);
      }
    return STP_IMAGE_STATUS_OK;
  }
  if (row < j->band_start || row >= j->band_start + j->band_rows) {
    if (load_band(j, row)) return STP_IMAGE_STATUS_ABORT;
  }
  memcpy(data, j->band + (size_t)(row - j->band_start) * stride, stride);
  return STP_IMAGE_STATUS_OK;
}

/* ---- driver ---- */

int render_init(const char *data_path) {
  if (initialized) return RENDER_OK;
  if (data_path && setenv("STP_DATA_PATH", data_path, 1)) return RENDER_E_INIT;
  if (stp_init() || !stp_get_printer_by_driver(DRIVER)) return RENDER_E_INIT;
  initialized = 1;
  return RENDER_OK;
}

/* Printer defaults, Letter and 8-bit RGB. */
static stp_vars_t *base_vars(const stp_printer_t *printer) {
  stp_vars_t *v = stp_vars_create();
  stp_set_printer_defaults(v, printer);
  stp_set_string_parameter(v, "PageSize", "Letter");
  stp_set_string_parameter(v, "InputImageType", "RGB");
  stp_set_string_parameter(v, "ChannelBitDepth", "8");
  return v;
}

/* 0 when name is a string-list parameter of the driver that offers value. */
static int offered(const stp_vars_t *v, const char *name, const char *value) {
  stp_parameter_t d;
  int found = 0;
  stp_describe_parameter(v, name, &d);
  if (d.p_type == STP_PARAMETER_TYPE_STRING_LIST && d.is_active && d.bounds.str) {
    size_t n = stp_string_list_count(d.bounds.str);
    for (size_t i = 0; i < n && !found; i++)
      found = !strcmp(stp_string_list_param(d.bounds.str, i)->name, value);
  }
  stp_parameter_description_destroy(&d);
  return !found;
}

static int apply_settings(job *j, stp_vars_t *v, const render_options *options) {
  for (size_t i = 0; i < options->setting_count; i++) {
    const render_setting *s = &options->settings[i];
    if (!s->name || !s->value) return fail(j, RENDER_E_OPTION, "incomplete setting");
    if (!strcmp(s->name, "PageSize") || !strcmp(s->name, "InputImageType") || !strcmp(s->name, "ChannelBitDepth"))
      return fail(j, RENDER_E_OPTION, "PageSize, InputImageType and ChannelBitDepth are fixed");
    stp_set_string_parameter(v, s->name, s->value);
  }
  /* Checked once all are set: the values a parameter offers can depend on other parameters. */
  for (size_t i = 0; i < options->setting_count; i++) {
    const render_setting *s = &options->settings[i];
    if (offered(v, s->name, s->value)) {
      char text[256];
      snprintf(text, sizeof text, "setting not offered by the driver: %.80s=%.80s", s->name, s->value);
      return fail(j, RENDER_E_OPTION, text);
    }
  }
  return 0;
}

/* Largest size that keeps the proportions inside the imageable area, centred. Whole points. The area starts no
 * nearer the top than margin (rounded up): a driver that declares less is overruled, one that declares more is not. */
static void fit(job *j, const stp_vars_t *v, double margin) {
  stp_dimension_t left, right, bottom, top;
  render_result *r = j->result;
  stp_get_imageable_area(v, &left, &right, &bottom, &top);
  r->area_left = ceil(left);
  r->area_top = fmax(ceil(top), ceil(margin));
  r->area_width = floor(right) - r->area_left;
  r->area_height = floor(bottom) - r->area_top;
  double scale = fmin(r->area_width / j->width, r->area_height / j->height);
  r->width = fmax(1, floor(j->width * scale + 1e-6));
  r->height = fmax(1, floor(j->height * scale + 1e-6));
  r->left = r->area_left + floor((r->area_width - r->width) / 2);
  r->top = r->area_top + floor((r->area_height - r->height) / 2);
}

int render(const render_source *source, int width, int height, const render_options *options, int out_fd,
           render_result *result) {
  return render_oriented(source, width, height, 1, options, out_fd, result);
}

int render_oriented(const render_source *source, int width, int height, int orientation,
                    const render_options *options, int out_fd, render_result *result) {
  /* transpose, flip_x, flip_y that show a stored image with each EXIF orientation. */
  static const unsigned char exif[8][3] = {{0, 0, 0}, {0, 1, 0}, {0, 1, 1}, {0, 0, 1},
                                           {1, 0, 0}, {1, 0, 1}, {1, 1, 1}, {1, 1, 0}};
  static const render_options defaults;
  if (!result) return RENDER_E_ARGUMENT;
  memset(result, 0, sizeof *result);
  if (!options) options = &defaults;
  double margin = options->top_margin_set ? options->top_margin_pt : RENDER_DEFAULT_TOP_MARGIN_PT;

  job j = {0};
  j.result = result;
  j.out_fd = out_fd;
  j.max_bytes = options->max_output_bytes ? options->max_output_bytes : RENDER_DEFAULT_MAX_OUTPUT;
  if (!initialized) return fail(&j, RENDER_E_INIT, "render_init has not succeeded");
  if (!source || !source->read_row || out_fd < 0 || (options->setting_count && !options->settings))
    return fail(&j, RENDER_E_ARGUMENT, "missing source, output or settings");
  if (width < 1 || height < 1 || width > RENDER_MAX_SIDE || height > RENDER_MAX_SIDE ||
      (unsigned long long)width * (unsigned long long)height > RENDER_MAX_PIXELS)
    return fail(&j, RENDER_E_ARGUMENT, "image dimensions out of range");
  if (orientation < 1 || orientation > 8) return fail(&j, RENDER_E_ARGUMENT, "EXIF orientation out of range");
  if (!(margin >= 0)) return fail(&j, RENDER_E_ARGUMENT, "top margin must be zero or more");

  j.source = source;
  j.source_width = width;
  j.source_height = height;
  const unsigned char *t = exif[orientation - 1];
  int shown_width = t[0] ? height : width, shown_height = t[0] ? width : height;
  j.rotated = shown_width > shown_height;
  /* A landscape picture is further turned 90 degrees clockwise: compose both into one mapping. */
  j.transpose = j.rotated ? !t[0] : t[0];
  j.flip_x = j.rotated && t[0] ? !t[1] : t[1];
  j.flip_y = j.rotated ? (t[0] ? t[2] : !t[2]) : t[2];
  j.width = j.transpose ? height : width;
  j.height = j.transpose ? width : height;
  j.passes = j.transpose ? 0 : 1;
  result->rotated = j.rotated;

  const stp_printer_t *printer = stp_get_printer_by_driver(DRIVER);
  stp_vars_t *v = base_vars(printer);
  stp_set_outfunc(v, write_output);
  stp_set_outdata(v, &j);
  stp_set_errfunc(v, capture);
  stp_set_errdata(v, &j);

  j.buffer = malloc(OUTPUT_BUFFER);
  if (!j.buffer) fail(&j, RENDER_E_MEMORY, "out of memory");
  if (!j.error && j.transpose) {
    size_t stride = (size_t)j.width * 3;
    size_t limit = options->rotate_buffer_bytes ? options->rotate_buffer_bytes : RENDER_DEFAULT_ROTATE_BUFFER;
    size_t rows = limit / stride;
    if (rows < 1) rows = 1;
    if (rows > (size_t)j.height) rows = (size_t)j.height;
    j.band_capacity = (int)rows;
    j.band = malloc(rows * stride);
    j.row = malloc((size_t)width * 3);
    if (!j.band || !j.row) fail(&j, RENDER_E_MEMORY, "out of memory");
  }
  if (!j.error) apply_settings(&j, v, options);
  if (!j.error) {
    stp_set_printer_defaults_soft(v, printer);
    stp_dimension_t page_width, page_height;
    stp_get_media_size(v, &page_width, &page_height);
    if (margin > page_height / 2) fail(&j, RENDER_E_ARGUMENT, "top margin over half the page");
  }
  if (!j.error) {
    fit(&j, v, margin);
    stp_set_left(v, result->left);
    stp_set_top(v, result->top);
    stp_set_width(v, result->width);
    stp_set_height(v, result->height);
    stp_merge_printvars(v, stp_printer_get_defaults(printer));
    if (!stp_verify(v)) fail(&j, RENDER_E_OPTION, "Gutenprint rejected the settings");
    stp_resolution_t x, y;
    stp_describe_resolution(v, &x, &y);
    result->xdpi = x;
    result->ydpi = y;
  }
  if (!j.error) {
    stp_image_t image = {image_init, image_reset, image_width, image_height, image_get_row, image_appname,
                         image_conclude, &j};
    if (stp_start_job(v, &image) != 1) fail(&j, RENDER_E_GUTENPRINT, "stp_start_job failed");
    else {
      if (stp_print(v, &image) != 1) fail(&j, RENDER_E_GUTENPRINT, "stp_print failed");
      if (stp_end_job(v, &image) != 1) fail(&j, RENDER_E_GUTENPRINT, "stp_end_job failed");
    }
    flush_output(&j);
    if (!j.error && !j.bytes) fail(&j, RENDER_E_GUTENPRINT, "no output");
  }

  result->bytes = j.bytes;
  result->passes = j.passes;
  stp_vars_destroy(v);
  free(j.buffer);
  free(j.band);
  free(j.row);
  return j.error;
}

/* ---- option discovery ---- */

static void print_parameter(FILE *out, const stp_vars_t *v, const char *name) {
  static const char *const types[] = {"string_list", "int", "boolean", "double", "curve", "file", "raw", "array", "dimension", "invalid"};
  stp_parameter_t d;
  stp_describe_parameter(v, name, &d);
  if (d.p_type >= STP_PARAMETER_TYPE_STRING_LIST && d.p_type <= STP_PARAMETER_TYPE_INVALID) {
    fprintf(out, "%s type=%s level=%d active=%d", name, types[d.p_type], (int)d.p_level, d.is_active ? 1 : 0);
    if (d.p_type == STP_PARAMETER_TYPE_STRING_LIST && d.bounds.str) {
      size_t n = stp_string_list_count(d.bounds.str);
      fprintf(out, " default=%s values=%zu\n", d.deflt.str ? d.deflt.str : "-", n);
      for (size_t i = 0; i < n; i++) {
        const stp_param_string_t *p = stp_string_list_param(d.bounds.str, i);
        fprintf(out, "    %s | %s\n", p->name, p->text ? p->text : "");
      }
    } else if (d.p_type == STP_PARAMETER_TYPE_INT)
      fprintf(out, " default=%d range=%d..%d\n", d.deflt.integer, d.bounds.integer.lower, d.bounds.integer.upper);
    else if (d.p_type == STP_PARAMETER_TYPE_BOOLEAN)
      fprintf(out, " default=%d\n", d.deflt.boolean);
    else if (d.p_type == STP_PARAMETER_TYPE_DOUBLE)
      fprintf(out, " default=%g range=%g..%g\n", d.deflt.dbl, d.bounds.dbl.lower, d.bounds.dbl.upper);
    else
      fputc('\n', out);
  }
  stp_parameter_description_destroy(&d);
}

int render_list_options(FILE *out) {
  if (!initialized) return RENDER_E_INIT;
  stp_vars_t *v = base_vars(stp_get_printer_by_driver(DRIVER));
  stp_parameter_list_t list = stp_get_parameter_list(v);
  size_t count = stp_parameter_list_count(list);
  fprintf(out, "driver=%s PageSize=Letter parameters=%zu\n", DRIVER, count);
  for (size_t i = 0; i < count; i++) print_parameter(out, v, stp_parameter_list_param(list, i)->name);
  stp_parameter_list_destroy(list);
  stp_vars_destroy(v);
  return ferror(out) ? RENDER_E_OUTPUT : RENDER_OK;
}
