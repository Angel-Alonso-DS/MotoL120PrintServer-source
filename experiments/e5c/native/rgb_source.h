// SPDX-License-Identifier: GPL-3.0-or-later
/* A re-readable row source over a file of packed 8-bit RGB, stored rows top to bottom. */
#ifndef E5C_RGB_SOURCE_H
#define E5C_RGB_SOURCE_H

typedef struct {
  int fd;
  int width, height;
  /* NULL, or a byte another thread sets to stop: reading then fails, which aborts the render. */
  const volatile unsigned char *cancel;
} rgb_source;

/* 0 on success. The file must hold exactly width*height*3 bytes. */
int rgb_source_open(rgb_source *source, const char *path, int width, int height);
/* render_source.read_row: any row, any number of times. context is the rgb_source. */
int rgb_source_read_row(void *context, int y, unsigned char *rgb);
void rgb_source_close(rgb_source *source);

#endif
