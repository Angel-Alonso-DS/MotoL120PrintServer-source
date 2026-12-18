#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# libmotoprint.so for armeabi-v7a / API 24: Gutenprint 5.3.5 built statically as in docs/research/e1a/cross-build.sh
# (library only), linked with the render core, the RGB source and the JNI. No device.
set -euo pipefail
: "${E5C_WORK:?Choose a new temporary build directory}"
: "${ANDROID_NDK:?Set to the verified Android NDK r30}"
: "${GUTENPRINT_TARBALL:?Set to gutenprint-5.3.5.tar.xz}"
: "${GUTENPRINT_XML:?Set to share/gutenprint/5.3/xml of a host install (e5a build-gutenprint.sh)}"
: "${NIX_LD:?Set NixOS dynamic linker}" "${NIX_LD_LIBRARY_PATH:?Set host zlib and libstdc++ library paths}"
export NIX_LD NIX_LD_LIBRARY_PATH
die() { echo "ERROR: $*" >&2; exit 1; }
for tool in make perl pkg-config xz tar sha256sum python3; do command -v "$tool" >/dev/null || die "missing tool: $tool"; done
native=$(cd "$(dirname "$0")/.." && pwd)
core="$native/../../e5a/native"
toolchain="$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64"
grep -Fx 'Pkg.Revision = 30.0.16248370' "$ANDROID_NDK/source.properties" >/dev/null || die 'NDK r30 (30.0.16248370) required'
echo 'f5a9f47de28530b1ae2069cfbc647a9a641baeeabe809bb0ef2b3ec5b9668d70  '"$GUTENPRINT_TARBALL" | sha256sum -c --status - || die 'tarball SHA-256 mismatch'
echo 'inputs: NDK 30.0.16248370, gutenprint-5.3.5.tar.xz SHA-256 verified'
mkdir "$E5C_WORK"
work=$(cd "$E5C_WORK" && pwd)
mkdir "$work/build" "$work/empty-pkgconfig" "$work/lib" "$work/lib/armeabi-v7a"
tar -xf "$GUTENPRINT_TARBALL" -C "$work"
source="$work/gutenprint-5.3.5"
export CC="$toolchain/bin/clang --target=armv7a-linux-androideabi24"
export CXX="$toolchain/bin/clang++ --target=armv7a-linux-androideabi24"
export AR="$toolchain/bin/llvm-ar" RANLIB="$toolchain/bin/llvm-ranlib" STRIP="$toolchain/bin/llvm-strip" NM="$toolchain/bin/llvm-nm"
export PKG_CONFIG_LIBDIR="$work/empty-pkgconfig"
# E1-A's options, plus a position independent static library so that everything ends up in one .so.
(cd "$work/build" && "$source/configure" --build=x86_64-pc-linux-gnu --host=arm-linux-androideabi --prefix="$work/stage" \
  --without-cups --without-gimp2 --disable-libgutenprintui2 --disable-escputil --disable-test --disable-testpattern \
  --disable-samples --disable-nls --without-doc --without-readline --with-modules=static \
  --disable-shared --with-pic > "$work/configure.log" 2>&1) || die "configure failed: see $work/configure.log"
make -C "$work/build/src/main" -j"$(nproc)" V=1 > "$work/make.log" 2>&1 || die "make failed: see $work/make.log"
gutenprint="$work/build/src/main/.libs/libgutenprint.a"
[[ -f $gutenprint ]] || die 'static libgutenprint not built'
echo "libgutenprint.a: $(stat -c %s "$gutenprint") bytes"

library="$work/lib/armeabi-v7a/libmotoprint.so"
$CC -shared -fPIC -fvisibility=hidden -O2 -std=c99 -D_DEFAULT_SOURCE -Wall -Wextra -Werror -Wno-unused-parameter \
  -I"$work/build/include" -I"$source/include" -I"$core" -I"$native" \
  "$native/e5c_jni.c" "$native/rgb_source.c" "$core/render_core.c" "$gutenprint" -lm \
  -Wl,--no-undefined -Wl,--exclude-libs,ALL -Wl,-soname,libmotoprint.so -o "$library"
"$STRIP" --strip-unneeded "$library"
python3 -I "$native/tools/prepare-assets.py" "$GUTENPRINT_XML" "$GUTENPRINT_TARBALL" "$work/assets/gutenprint"
python3 -I "$native/tools/audit-native.py" "$ANDROID_NDK" "$library"
echo "libmotoprint.so: $(stat -c %s "$library") bytes, SHA-256 $(sha256sum "$library" | cut -d' ' -f1)"
echo "xml.zip: $(stat -c %s "$work/assets/gutenprint/xml.zip") bytes"
echo 'E5-C1 cross-build armeabi-v7a/API24 PASS'
