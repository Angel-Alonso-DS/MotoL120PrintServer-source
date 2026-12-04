// SPDX-License-Identifier: GPL-3.0-or-later
/* Host-only regression for temporary-file ownership; never runs Android code. */
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "../app/src/main/cpp/e1b_jni.c"
static const char *JNICALL fake_get(JNIEnv *e, jstring s, jboolean *c) { (void)e; (void)c; return (const char *)s; }
static void JNICALL fake_release(JNIEnv *e, jstring s, const char *p) { (void)e; (void)s; (void)p; }
static jstring JNICALL fake_new(JNIEnv *e, const char *s) { (void)e; return (jstring)strdup(s); }
static int unchanged(const char *path) {
  char b[7] = {0}; FILE *f = fopen(path, "rb");
  if (!f) return 0;
  size_t n = fread(b, 1, 6, f); fclose(f);
  return n == 6 && memcmp(b, "marker", 6) == 0;
}
int main(int argc, char **argv) {
  if (argc != 5) return 1;
  FILE *f = fopen(argv[2], "wb"); if (!f) return 2;
  if (fwrite("marker", 1, 6, f) != 6 || fclose(f)) return 3;
  static const struct JNINativeInterface_ table = {
    .GetStringUTFChars = fake_get, .ReleaseStringUTFChars = fake_release, .NewStringUTF = fake_new
  };
  JNIEnv env = &table;
  jstring result = Java_org_motoprint_e1b_MainActivity_nativeGenerate(&env, NULL, (jstring)argv[1], (jstring)argv[2]);
  free((void *)result);
  if (!unchanged(argv[2])) return 4;
  if (stp_init()) return 5;
  initialized = 1;
  result = Java_org_motoprint_e1b_MainActivity_nativeGenerate(&env, NULL, (jstring)argv[1], (jstring)argv[2]);
  free((void *)result);
  if (!unchanged(argv[2])) return 6;
  puts("preexisting output preserved on pre-init and O_EXCL failure");
  for (int i = 3; i < 5; ++i) {
    result = Java_org_motoprint_e1b_MainActivity_nativeGenerate(&env, NULL, (jstring)argv[1], (jstring)argv[i]);
    if (!result || strncmp((const char *)result, "rc=0 io=0 ", 10)) return 7;
    puts((const char *)result);
    free((void *)result);
  }
  return 0;
}
