// SPDX-License-Identifier: GPL-3.0-or-later
/* JNI of org.motoprint.e5c.NativeRender over render_core and rgb_source. Links libgutenprint (GPL-2.0-or-later). */
#include <jni.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdio.h>
#include <unistd.h>

#include "render_core.h"
#include "rgb_source.h"

/* The core is not thread safe. */
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;

/* Profile L120-LETTER-STANDARD-PHOTO; Letter is fixed by the core. */
static const render_setting profile[] = {
    {"Quality", "Standard"}, {"ImageType", "Photo"}, {"MediaType", "Plain"}, {"PrintingMode", "Color"}};

/* "code\nbytes\nmessage"; the message is reduced to ASCII, which NewStringUTF accepts. */
static jstring answer(JNIEnv *env, int code, unsigned long long bytes, const char *message) {
  char text[1200];
  int used = snprintf(text, sizeof text, "%d\n%llu\n%.1024s", code, bytes, message);
  for (int i = 0; i < used && i < (int)sizeof text - 1; i++) {
    unsigned char c = (unsigned char)text[i];
    if (c != '\n' && (c < 32 || c > 126)) text[i] = '?';
  }
  return (*env)->NewStringUTF(env, text);
}

JNIEXPORT jint JNICALL Java_org_motoprint_e5c_NativeRender_nativeInit(JNIEnv *env, jobject self, jstring data_path) {
  (void)self;
  if (!data_path) return RENDER_E_ARGUMENT;
  const char *path = (*env)->GetStringUTFChars(env, data_path, NULL);
  if (!path) return RENDER_E_MEMORY;
  pthread_mutex_lock(&lock);
  int code = render_init(path);
  pthread_mutex_unlock(&lock);
  (*env)->ReleaseStringUTFChars(env, data_path, path);
  return code;
}

static jstring run(JNIEnv *env, const char *rgb, int width, int height, int orientation, const char *out,
                   unsigned long long max_bytes, const volatile unsigned char *cancel) {
  rgb_source source;
  if (rgb_source_open(&source, rgb, width, height))
    return answer(env, RENDER_E_SOURCE, 0, "the RGB file does not match the dimensions");
  /* Never overwrites: the caller owns an absent path. */
  int fd = open(out, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0600);
  if (fd < 0) {
    rgb_source_close(&source);
    return answer(env, RENDER_E_OUTPUT, 0, "the output file could not be created");
  }
  source.cancel = cancel;
  render_source rows = {&source, rgb_source_read_row};
  render_options options = {profile, sizeof profile / sizeof *profile, 0, max_bytes, 0, 0};
  render_result result;
  pthread_mutex_lock(&lock);
  render_set_cancel(cancel);
  int code = render_oriented(&rows, width, height, orientation, &options, fd, &result);
  render_set_cancel(NULL);
  pthread_mutex_unlock(&lock);
  rgb_source_close(&source);
  if (close(fd) && code == RENDER_OK) code = RENDER_E_OUTPUT;
  if (code != RENDER_OK) unlink(out);
  return answer(env, code, result.bytes, result.message);
}

JNIEXPORT jstring JNICALL Java_org_motoprint_e5c_NativeRender_nativeRender(JNIEnv *env, jobject self, jstring jrgb,
    jint width, jint height, jint orientation, jstring jout, jlong max_bytes, jobject jcancel) {
  (void)self;
  if (!jrgb || !jout || max_bytes <= 0) return answer(env, RENDER_E_ARGUMENT, 0, "missing path or limit");
  /* The local reference keeps a direct buffer, and so its address, alive for the whole call. */
  const volatile unsigned char *cancel = NULL;
  if (jcancel) {
    cancel = (*env)->GetDirectBufferAddress(env, jcancel);
    if (!cancel || (*env)->GetDirectBufferCapacity(env, jcancel) < 1)
      return answer(env, RENDER_E_ARGUMENT, 0, "the cancel flag is not a direct buffer");
  }
  const char *rgb = (*env)->GetStringUTFChars(env, jrgb, NULL);
  if (!rgb) return NULL;
  const char *out = (*env)->GetStringUTFChars(env, jout, NULL);
  jstring result = out ? run(env, rgb, width, height, orientation, out, (unsigned long long)max_bytes, cancel) : NULL;
  if (out) (*env)->ReleaseStringUTFChars(env, jout, out);
  (*env)->ReleaseStringUTFChars(env, jrgb, rgb);
  return result;
}
