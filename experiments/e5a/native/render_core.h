// SPDX-License-Identifier: GPL-3.0-or-later
/*
 * RGB image to Epson L120 (escp2-l120) Letter PRN, over libgutenprint (GPL-2.0-or-later).
 * No platform code: the same file is meant to be built for Android in E5-C. Not thread safe; one call at a time.
 */
#ifndef E5A_RENDER_CORE_H
#define E5A_RENDER_CORE_H

#include <stddef.h>
#include <stdio.h>

#define RENDER_MAX_SIDE 16384
#define RENDER_MAX_PIXELS (64u * 1000u * 1000u)
#define RENDER_DEFAULT_ROTATE_BUFFER (8u * 1024u * 1024u)
#define RENDER_DEFAULT_MAX_OUTPUT (256ull * 1024ull * 1024ull)
#define RENDER_DEFAULT_TOP_MARGIN_PT 8.5 /* about 3 mm */

enum {
  RENDER_OK = 0,
  RENDER_E_INIT,       /* stp not initialised or driver missing */
  RENDER_E_ARGUMENT,   /* dimensions, pointers or file descriptor */
  RENDER_E_OPTION,     /* unknown, fixed or rejected setting */
  RENDER_E_SOURCE,     /* the row source failed */
  RENDER_E_OUTPUT,     /* writing to the descriptor failed */
  RENDER_E_LIMIT,      /* max_output_bytes exceeded */
  RENDER_E_MEMORY,
  RENDER_E_GUTENPRINT  /* the library rejected or aborted the job */
};

/* 8-bit RGB rows of an image of the width and height given to render(). */
typedef struct {
  void *context;
  /* Writes width*3 bytes of row y (0 is the top) and returns 0; anything else aborts the job.
   * Rows arrive in ascending order within a pass, some may be skipped. A landscape image is rotated
   * in bands and therefore read in several passes: the source must be able to go back. Some orientations
   * of render_oriented() ask for rows in descending order. */
  int (*read_row)(void *context, int y, unsigned char *rgb);
} render_source;

/* A string-list parameter of the driver, as printed by render_list_options(). */
typedef struct {
  const char *name;
  const char *value;
} render_setting;

typedef struct {
  const render_setting *settings;
  size_t setting_count;
  size_t rotate_buffer_bytes;          /* 0: RENDER_DEFAULT_ROTATE_BUFFER */
  unsigned long long max_output_bytes; /* 0: RENDER_DEFAULT_MAX_OUTPUT */
  /* The image never starts nearer than this to the top edge, in points, even if the driver declares an imageable
   * area that does (the L120 declares 0: ink on the roller). Ignored unless top_margin_set; then 0 means no
   * margin beyond the driver's, and a value below 0 or over half the page is refused with RENDER_E_ARGUMENT.
   * The other edges are the driver's. */
  double top_margin_pt;
  int top_margin_set;                  /* 0: RENDER_DEFAULT_TOP_MARGIN_PT */
} render_options;

typedef struct {
  unsigned long long bytes; /* written to the descriptor */
  int rotated;              /* 90 degrees clockwise after orientation, to fit the page */
  int passes;               /* passes over the source */
  double xdpi, ydpi;        /* effective resolution of the driver */
  double area_left, area_top, area_width, area_height; /* imageable area, points from the top left */
  double left, top, width, height;                     /* where the image went */
  char message[1024];       /* reason of a failure, with Gutenprint's messages */
} render_result;

/* For the renders that follow, until called again: once *flag is not zero the render aborts with
 * RENDER_E_SOURCE before serving another row, also a row already held in a rotation band, which the source
 * cannot see. Another thread may write the flag. NULL, the default, never aborts. */
void render_set_cancel(const volatile unsigned char *flag);

/* Once per process, before anything else. data_path: Gutenprint's XML directory, NULL keeps the built-in one. */
int render_init(const char *data_path);

/* Renders one page to out_fd. On failure the descriptor may hold a partial job, which must be discarded.
 * The caller keeps ownership of the descriptor. */
int render(const render_source *source, int width, int height, const render_options *options, int out_fd,
           render_result *result);

/* As render(), for a stored image that must be shown according to its EXIF orientation (1 to 8; 1 is what
 * render() does). width and height are those of the stored rows. */
int render_oriented(const render_source *source, int width, int height, int orientation,
                    const render_options *options, int out_fd, render_result *result);

/* Prints every parameter of the driver, with its values, for Letter and the printer defaults. */
int render_list_options(FILE *out);

const char *render_error_name(int code);

#endif
