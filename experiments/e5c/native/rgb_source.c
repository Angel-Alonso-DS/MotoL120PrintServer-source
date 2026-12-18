// SPDX-License-Identifier: GPL-3.0-or-later
#include "rgb_source.h"

#include <errno.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

#include "render_core.h"

int rgb_source_open(rgb_source *source, const char *path, int width, int height) {
  struct stat info;
  source->fd = -1;
  source->cancel = NULL;
  if (!path || width < 1 || height < 1 || width > RENDER_MAX_SIDE || height > RENDER_MAX_SIDE ||
      (unsigned long long)width * (unsigned long long)height > RENDER_MAX_PIXELS)
    return -1;
  int fd = open(path, O_RDONLY | O_CLOEXEC);
  if (fd < 0) return -1;
  if (fstat(fd, &info) || !S_ISREG(info.st_mode) ||
      (unsigned long long)info.st_size != (unsigned long long)width * (unsigned long long)height * 3u) {
    close(fd);
    return -1;
  }
  source->fd = fd;
  source->width = width;
  source->height = height;
  return 0;
}

int rgb_source_read_row(void *context, int y, unsigned char *rgb) {
  const rgb_source *source = context;
  if (source->fd < 0 || y < 0 || y >= source->height) return -1;
  if (source->cancel && *source->cancel) return -1;
  size_t length = (size_t)source->width * 3, done = 0;
  /* At most 64e6 * 3 bytes: the offset fits in a 32-bit off_t. */
  off_t start = (off_t)y * (off_t)length;
  while (done < length) {
    ssize_t n = pread(source->fd, rgb + done, length - done, start + (off_t)done);
    if (n > 0) done += (size_t)n;
    else if (n < 0 && errno == EINTR) continue;
    else return -1;
  }
  return 0;
}

void rgb_source_close(rgb_source *source) {
  if (source->fd >= 0) close(source->fd);
  source->fd = -1;
}
