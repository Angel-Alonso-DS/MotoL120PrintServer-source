#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${E1A_WORK:?Set E1A_WORK to the temporary experiment directory}"
: "${ANDROID_NDK:?Set ANDROID_NDK to the verified Android NDK r30}"
: "${NIX_CC:?Run within the documented nix-shell}"
: "${E1A_HOST_ZLIB:?Set E1A_HOST_ZLIB to the Nix host zlib output}"
export NIX_LD="$(cat "$NIX_CC/nix-support/dynamic-linker")"
export NIX_LD_LIBRARY_PATH="$(dirname "$(gcc -print-file-name=libstdc++.so.6)"):$E1A_HOST_ZLIB/lib"
toolchain="$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64"
export CC="$toolchain/bin/clang --target=armv7a-linux-androideabi24"
export CXX="$toolchain/bin/clang++ --target=armv7a-linux-androideabi24"
export AR="$toolchain/bin/llvm-ar" RANLIB="$toolchain/bin/llvm-ranlib" STRIP="$toolchain/bin/llvm-strip" NM="$toolchain/bin/llvm-nm"
export PKG_CONFIG_LIBDIR="$E1A_WORK/empty-pkgconfig"
mkdir -p "$PKG_CONFIG_LIBDIR" "$E1A_WORK/build"
cd "$E1A_WORK/build"
if [[ ${E1A_TARGET_ONLY:-0} == 1 ]]; then
  make -C src/main -j2 V=1
  exit
fi
if [[ ${E1A_RESUME:-0} == 1 ]]; then
  make -j2 V=1
  exit
fi
"$E1A_WORK/gutenprint-5.3.5/configure" --build=x86_64-pc-linux-gnu --host=arm-linux-androideabi --prefix="$E1A_WORK/stage" --without-cups --without-gimp2 --disable-libgutenprintui2 --disable-escputil --disable-test --disable-testpattern --disable-samples --disable-nls --without-doc --without-readline --with-modules=static
if [[ ${E1A_LIBRARY_ONLY:-0} == 1 ]]; then
  make -C src/main -j2 V=1
  exit
fi
make -j2 V=1
