// SPDX-License-Identifier: GPL-3.0-or-later
// Integra testpattern.c de Gutenprint 5.3.5; Copyright 2001 Robert Krawitz, GPL-2.0-or-later.
/* Diagnostic adapter; testpattern.c is a locally guarded copy of GPL-2.0-or-later Gutenprint 5.3.5. */
#include <jni.h>
#include <pthread.h>
#include <errno.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <time.h>
#include <limits.h>
#include <stdint.h>
#include <unistd.h>
#define E1B_MAX_OUTPUT (64u * 1024u * 1024u)
static int e1b_io_error;
static void capture_error(void *unused, const char *data, size_t count);
#define main e1b_unused_testpattern_main
#include "testpattern.c"
#undef main

extern void yyrestart(FILE *input_file);
extern int yylex_destroy(void);
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static int initialized;
static int init_attempted;
static int init_result;
static char diagnostic[2048];
static size_t diagnostic_length;
static void capture_error(void *unused, const char *data, size_t count) {
  (void)unused;
  size_t remain = sizeof(diagnostic) - 1 - diagnostic_length;
  if (count > remain) count = remain;
  memcpy(diagnostic + diagnostic_length, data, count);
  diagnostic_length += count;
  diagnostic[diagnostic_length] = 0;
}
static jstring answer(JNIEnv *env, const char *s) { return (*env)->NewStringUTF(env, s); }

JNIEXPORT jstring JNICALL Java_org_motoprint_e1b_MainActivity_nativeInitialize(JNIEnv *env, jobject self, jstring jpath) {
  (void)self;
  if (!jpath) return answer(env, "error: ruta XML ausente");
  const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
  if (!path) return NULL;
  pthread_mutex_lock(&lock);
  if (!init_attempted) {
    init_attempted = 1;
    diagnostic_length = 0; diagnostic[0] = 0;
    stp_set_global_errfunc(capture_error);
    init_result = setenv("STP_DATA_PATH", path, 1);
    if (!init_result) init_result = stp_init();
    if (!init_result) initialized = 1;
  }
  const stp_printer_t *p = initialized ? stp_get_printer_by_driver("escp2-l120") : NULL;
  char result[2300];
  snprintf(result, sizeof(result), "init=%d driver=%s error=%.1800s", init_result, p ? "escp2-l120" : "ausente", diagnostic);
  pthread_mutex_unlock(&lock);
  (*env)->ReleaseStringUTFChars(env, jpath, path);
  return answer(env, result);
}

JNIEXPORT jstring JNICALL Java_org_motoprint_e1b_MainActivity_nativeGenerate(JNIEnv *env, jobject self, jstring jpattern, jstring jout) {
  (void)self;
  if (!jpattern || !jout) return answer(env, "error: ruta ausente");
  const char *pattern = (*env)->GetStringUTFChars(env, jpattern, NULL);
  const char *dest = (*env)->GetStringUTFChars(env, jout, NULL);
  if (!pattern || !dest) {
    if (pattern) (*env)->ReleaseStringUTFChars(env, jpattern, pattern);
    if (dest) (*env)->ReleaseStringUTFChars(env, jout, dest);
    return NULL;
  }
  pthread_mutex_lock(&lock);
  FILE *in = NULL, *out = NULL;
  int fd = -1, rc = -1, ioerr = 0, saved_errno = 0, created = 0;
  size_t count = 0;
  int width = 0, height = 0;
  struct timespec begin, end;
  clock_gettime(CLOCK_MONOTONIC, &begin);
  diagnostic_length = 0; diagnostic[0] = 0;
  if (!initialized || !stp_get_printer_by_driver("escp2-l120")) goto done;
  in = fopen(pattern, "rb");
  if (!in) { saved_errno = errno; goto done; }
  fd = open(dest, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0600);
  if (fd < 0) { saved_errno = errno; goto done; }
  created = 1;
  out = fdopen(fd, "wb");
  if (!out) { saved_errno = errno; close(fd); fd = -1; goto done; }
  fd = -1;
  output = out;
  e1b_io_error = 0;
  global_halt_on_error = 0; global_suppress_output = 0; global_quiet = 0;
  yyrestart(in);
  int passes_before = passes;
  rc = do_print();
  if (rc == 0 && passes == passes_before) rc = 2;
  width = global_printer_width; height = global_printer_height; count = bytes_written;
  yylex_destroy();
  if (global_vars) { stp_vars_destroy(global_vars); global_vars = NULL; }
  if (global_printer) { free(global_printer); global_printer = NULL; }
  if (static_testpatterns) { stp_free(static_testpatterns); static_testpatterns = NULL; }
  if (e1b_io_error) { ioerr = 1; saved_errno = e1b_io_error; }
  if (ferror(out) || fflush(out) != 0) { ioerr = 1; saved_errno = errno; }
  if (!ioerr && fsync(fileno(out)) != 0) { ioerr = 1; saved_errno = errno; }
  if (fclose(out) != 0) { ioerr = 1; saved_errno = errno; }
  out = NULL; output = NULL;
 done:
  if (in) fclose(in);
  if (out) { fclose(out); output = NULL; }
  if (fd >= 0) close(fd);
  clock_gettime(CLOCK_MONOTONIC, &end);
  long long ms = (end.tv_sec - begin.tv_sec) * 1000LL + (end.tv_nsec - begin.tv_nsec) / 1000000LL;
  if (created && (rc != 0 || ioerr || count == 0 || width <= 0 || height <= 0)) unlink(dest);
  char result[2300];
  snprintf(result, sizeof(result), "rc=%d io=%d errno=%d bytes=%zu width=%d height=%d elapsed_ms=%lld error=%.1500s", rc, ioerr, saved_errno, count, width, height, ms, diagnostic);
  pthread_mutex_unlock(&lock);
  (*env)->ReleaseStringUTFChars(env, jpattern, pattern);
  (*env)->ReleaseStringUTFChars(env, jout, dest);
  return answer(env, result);
}
