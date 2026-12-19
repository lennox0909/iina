#!/usr/bin/env bash
set -euo pipefail

# Build libmpv + FFmpeg + libass + libplacebo + dav1d for Android arm64-v8a
# Target device: Samsung Galaxy Tab S9 FE (SM-X510, Exynos 1380, arm64-v8a, Android 13+)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ANDROID_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
WORK_DIR="$SCRIPT_DIR/.work"
SRC_DIR="$WORK_DIR/src"
BUILD_DIR="$WORK_DIR/build"
PREFIX="$WORK_DIR/prefix/arm64-v8a"
VENV_DIR="$SCRIPT_DIR/.venv"

ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}"
NDK_VERSION="${NDK_VERSION:-27.3.13750724}"
NDK="${ANDROID_NDK_HOME:-$ANDROID_SDK_ROOT/ndk/$NDK_VERSION}"
API_LEVEL="${API_LEVEL:-24}"
ARCH="arm64-v8a"
TRIPLE="aarch64-linux-android"
JOBS="$(sysctl -n hw.ncpu 2>/dev/null || nproc || echo 4)"

# Pinned stable versions
DAV1D_VER="1.5.1"
FFMPEG_VER="7.1.1"
FREETYPE_VER="2.13.3"
FRIBIDI_VER="1.0.16"
HARFBUZZ_VER="10.2.0"
LIBASS_VER="0.17.3"
LIBPLACEBO_VER="v7.349.0"
MPV_VER="v0.39.0"

if [ ! -d "$NDK" ]; then
  echo "ERROR: Android NDK not found at $NDK" >&2
  exit 1
fi

HOST_TAG="darwin-x86_64"
if [ -d "$NDK/toolchains/llvm/prebuilt/darwin-arm64" ]; then
  HOST_TAG="darwin-arm64"
elif [ -d "$NDK/toolchains/llvm/prebuilt/linux-x86_64" ]; then
  HOST_TAG="linux-x86_64"
fi

TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/$HOST_TAG"
CC="$TOOLCHAIN/bin/${TRIPLE}${API_LEVEL}-clang"
CXX="$TOOLCHAIN/bin/${TRIPLE}${API_LEVEL}-clang++"
AR="$TOOLCHAIN/bin/llvm-ar"
NM="$TOOLCHAIN/bin/llvm-nm"
RANLIB="$TOOLCHAIN/bin/llvm-ranlib"
STRIP="$TOOLCHAIN/bin/llvm-strip"
READELF="$TOOLCHAIN/bin/llvm-readelf"

mkdir -p "$SRC_DIR" "$BUILD_DIR" "$PREFIX/lib/pkgconfig"

# Local python venv with jinja2 for libplacebo codegen
if [ ! -x "$VENV_DIR/bin/python3" ]; then
  echo "==> Setting up Python venv with jinja2 for libplacebo..."
  python3 -m venv "$VENV_DIR"
  "$VENV_DIR/bin/pip" install --quiet --upgrade pip jinja2
fi
export PATH="$VENV_DIR/bin:$TOOLCHAIN/bin:/opt/homebrew/bin:$PATH"

export PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig"
export PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig"
export COMMON_CFLAGS="-O2 -fPIC -I$PREFIX/include"
export COMMON_LDFLAGS="-L$PREFIX/lib -Wl,-z,max-page-size=16384"

# Generate Meson cross file for arm64-v8a
CROSS_FILE="$WORK_DIR/android-arm64.ini"
cat > "$CROSS_FILE" << EOF
[binaries]
c = '$CC'
cpp = '$CXX'
ar = '$AR'
strip = '$STRIP'
pkg-config = 'pkg-config'

[built-in options]
c_args = ['-O2', '-fPIC', '-I$PREFIX/include']
cpp_args = ['-O2', '-fPIC', '-I$PREFIX/include']
c_link_args = ['-L$PREFIX/lib', '-Wl,-z,max-page-size=16384']
cpp_link_args = ['-L$PREFIX/lib', '-Wl,-z,max-page-size=16384']

[properties]
pkg_config_libdir = '$PREFIX/lib/pkgconfig'

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF

download_tar() {
  local name="$1"
  local url="$2"
  local archive="$SRC_DIR/$3"
  local dir="$SRC_DIR/$4"
  if [ -d "$dir" ]; then
    echo "==> [$name] source already present"
    return
  fi
  if [ ! -f "$archive" ]; then
    echo "==> [$name] downloading $url"
    curl -fL --retry 3 -o "$archive" "$url"
  fi
  echo "==> [$name] extracting..."
  tar -xf "$archive" -C "$SRC_DIR"
}

clone_repo() {
  local name="$1"
  local url="$2"
  local tag="$3"
  local dir="$SRC_DIR/$4"
  local submodules="${5:-no}"
  if [ -d "$dir" ]; then
    echo "==> [$name] git source already present"
    return
  fi
  echo "==> [$name] cloning $tag..."
  if [ "$submodules" = "yes" ]; then
    git clone --depth 1 --branch "$tag" --recurse-submodules --shallow-submodules "$url" "$dir"
  else
    git clone --depth 1 --branch "$tag" "$url" "$dir"
  fi
}

# 1. dav1d (fast ARM64 NEON AV1 decoder)
build_dav1d() {
  if [ -f "$PREFIX/lib/libdav1d.a" ]; then
    echo "==> [dav1d] already built"
    return
  fi
  download_tar "dav1d" \
    "https://code.videolan.org/videolan/dav1d/-/archive/${DAV1D_VER}/dav1d-${DAV1D_VER}.tar.bz2" \
    "dav1d-${DAV1D_VER}.tar.bz2" "dav1d-${DAV1D_VER}"
  rm -rf "$BUILD_DIR/dav1d"
  meson setup "$BUILD_DIR/dav1d" "$SRC_DIR/dav1d-${DAV1D_VER}" \
    --cross-file "$CROSS_FILE" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Denable_tools=false \
    -Denable_tests=false \
    -Denable_examples=false \
    -Denable_docs=false
  ninja -C "$BUILD_DIR/dav1d" -j"$JOBS"
  ninja -C "$BUILD_DIR/dav1d" install
}

# 2. FFmpeg (shared libs with clean Android SONAMEs + MediaCodec JNI + dav1d + all audio decoders)
build_ffmpeg() {
  if [ -f "$PREFIX/lib/libavcodec.so" ]; then
    echo "==> [ffmpeg] already built"
    return
  fi
  download_tar "ffmpeg" \
    "https://ffmpeg.org/releases/ffmpeg-${FFMPEG_VER}.tar.xz" \
    "ffmpeg-${FFMPEG_VER}.tar.xz" "ffmpeg-${FFMPEG_VER}"
  rm -rf "$BUILD_DIR/ffmpeg"
  mkdir -p "$BUILD_DIR/ffmpeg"
  pushd "$BUILD_DIR/ffmpeg" >/dev/null
  "$SRC_DIR/ffmpeg-${FFMPEG_VER}/configure" \
    --prefix="$PREFIX" \
    --target-os=android \
    --arch=aarch64 \
    --cpu=armv8-a \
    --enable-cross-compile \
    --cc="$CC" \
    --cxx="$CXX" \
    --ar="$AR" \
    --nm="$NM" \
    --ranlib="$RANLIB" \
    --strip="$STRIP" \
    --pkg-config=pkg-config \
    --extra-cflags="$COMMON_CFLAGS" \
    --extra-ldflags="$COMMON_LDFLAGS" \
    --enable-shared \
    --disable-static \
    --disable-programs \
    --disable-doc \
    --disable-avdevice \
    --disable-postproc \
    --disable-encoders \
    --disable-muxers \
    --disable-devices \
    --disable-debug \
    --enable-small \
    --enable-pic \
    --enable-jni \
    --enable-mediacodec \
    --enable-libdav1d \
    --enable-zlib

  # Fix SONAMEs for Android (must end in .so, not .so.XX)
  LC_ALL=C sed -i.bak \
    -e 's/^SLIBNAME_WITH_MAJOR=.*/SLIBNAME_WITH_MAJOR=$(SLIBNAME)/' \
    -e 's/^SLIB_INSTALL_NAME=.*/SLIB_INSTALL_NAME=$(SLIBNAME)/' \
    -e 's/^SLIB_INSTALL_LINKS=.*/SLIB_INSTALL_LINKS=/' \
    -e 's/-Wl,-soname,\$(SLIBNAME_WITH_MAJOR)/-Wl,-soname,$(SLIBNAME)/g' \
    ffbuild/config.mak

  make -j"$JOBS"
  make install
  popd >/dev/null
}

# 3. freetype2 (static)
build_freetype() {
  if [ -f "$PREFIX/lib/libfreetype.a" ]; then
    echo "==> [freetype] already built"
    return
  fi
  download_tar "freetype" \
    "https://download.savannah.gnu.org/releases/freetype/freetype-${FREETYPE_VER}.tar.xz" \
    "freetype-${FREETYPE_VER}.tar.xz" "freetype-${FREETYPE_VER}"
  rm -rf "$BUILD_DIR/freetype"
  meson setup "$BUILD_DIR/freetype" "$SRC_DIR/freetype-${FREETYPE_VER}" \
    --cross-file "$CROSS_FILE" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Dharfbuzz=disabled \
    -Dpng=disabled \
    -Dbzip2=disabled \
    -Dbrotli=disabled \
    -Dzlib=system \
    -Dtests=disabled
  ninja -C "$BUILD_DIR/freetype" -j"$JOBS"
  ninja -C "$BUILD_DIR/freetype" install
}

# 4. fribidi (static)
build_fribidi() {
  if [ -f "$PREFIX/lib/libfribidi.a" ]; then
    echo "==> [fribidi] already built"
    return
  fi
  download_tar "fribidi" \
    "https://github.com/fribidi/fribidi/releases/download/v${FRIBIDI_VER}/fribidi-${FRIBIDI_VER}.tar.xz" \
    "fribidi-${FRIBIDI_VER}.tar.xz" "fribidi-${FRIBIDI_VER}"
  rm -rf "$BUILD_DIR/fribidi"
  meson setup "$BUILD_DIR/fribidi" "$SRC_DIR/fribidi-${FRIBIDI_VER}" \
    --cross-file "$CROSS_FILE" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Ddocs=false \
    -Dtests=false \
    -Dbin=false
  ninja -C "$BUILD_DIR/fribidi" -j"$JOBS"
  ninja -C "$BUILD_DIR/fribidi" install
}

# 5. harfbuzz (static)
build_harfbuzz() {
  if [ -f "$PREFIX/lib/libharfbuzz.a" ]; then
    echo "==> [harfbuzz] already built"
    return
  fi
  download_tar "harfbuzz" \
    "https://github.com/harfbuzz/harfbuzz/releases/download/${HARFBUZZ_VER}/harfbuzz-${HARFBUZZ_VER}.tar.xz" \
    "harfbuzz-${HARFBUZZ_VER}.tar.xz" "harfbuzz-${HARFBUZZ_VER}"
  rm -rf "$BUILD_DIR/harfbuzz"
  meson setup "$BUILD_DIR/harfbuzz" "$SRC_DIR/harfbuzz-${HARFBUZZ_VER}" \
    --cross-file "$CROSS_FILE" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Dfreetype=enabled \
    -Dglib=disabled \
    -Dgobject=disabled \
    -Dcairo=disabled \
    -Dicu=disabled \
    -Dtests=disabled \
    -Ddocs=disabled \
    -Dbenchmark=disabled \
    -Dutilities=disabled
  ninja -C "$BUILD_DIR/harfbuzz" -j"$JOBS"
  ninja -C "$BUILD_DIR/harfbuzz" install
}

# 6. libass (static)
build_libass() {
  if [ -f "$PREFIX/lib/libass.a" ]; then
    echo "==> [libass] already built"
    return
  fi
  download_tar "libass" \
    "https://github.com/libass/libass/releases/download/${LIBASS_VER}/libass-${LIBASS_VER}.tar.xz" \
    "libass-${LIBASS_VER}.tar.xz" "libass-${LIBASS_VER}"
  rm -rf "$BUILD_DIR/libass"
  meson setup "$BUILD_DIR/libass" "$SRC_DIR/libass-${LIBASS_VER}" \
    --cross-file "$CROSS_FILE" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Dfontconfig=disabled \
    -Dlibunibreak=disabled \
    -Drequire-system-font-provider=false \
    -Dtest=false \
    -Dprofile=false
  ninja -C "$BUILD_DIR/libass" -j"$JOBS"
  ninja -C "$BUILD_DIR/libass" install
}

# 7. libplacebo (static, OpenGL ES backend for Mali-G68)
build_libplacebo() {
  if [ -f "$PREFIX/lib/libplacebo.a" ]; then
    echo "==> [libplacebo] already built"
    return
  fi
  clone_repo "libplacebo" \
    "https://code.videolan.org/videolan/libplacebo.git" \
    "$LIBPLACEBO_VER" "libplacebo" "yes"
  rm -rf "$BUILD_DIR/libplacebo"
  meson setup "$BUILD_DIR/libplacebo" "$SRC_DIR/libplacebo" \
    --cross-file "$CROSS_FILE" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Dvulkan=disabled \
    -Dopengl=enabled \
    -Dd3d11=disabled \
    -Dglslang=disabled \
    -Dshaderc=disabled \
    -Dlcms=disabled \
    -Dxxhash=disabled \
    -Dunwind=disabled \
    -Ddemos=false \
    -Dtests=false \
    -Dbench=false \
    -Dfuzz=false
  ninja -C "$BUILD_DIR/libplacebo" -j"$JOBS"
  ninja -C "$BUILD_DIR/libplacebo" install
}

# 8. libmpv (shared libmpv.so with Android MediaCodec, EGL, OpenSLES, AudioTrack)
build_mpv() {
  if [ -f "$PREFIX/lib/libmpv.so" ]; then
    echo "==> [mpv] already built"
    return
  fi
  clone_repo "mpv" \
    "https://github.com/mpv-player/mpv.git" \
    "$MPV_VER" "mpv" "no"
  rm -rf "$BUILD_DIR/mpv"
  meson setup "$BUILD_DIR/mpv" "$SRC_DIR/mpv" \
    --cross-file "$CROSS_FILE" \
    --prefix="$PREFIX" \
    --default-library=shared \
    --buildtype=release \
    -Dc_link_args="-L$PREFIX/lib -Wl,-z,max-page-size=16384 -lc++_shared" \
    -Dlibmpv=true \
    -Dcplayer=false \
    -Dandroid-media-ndk=enabled \
    -Degl-android=enabled \
    -Dopensles=enabled \
    -Dgl=enabled \
    -Dplain-gl=enabled \
    -Dlua=disabled \
    -Diconv=disabled \
    -Dmanpage-build=disabled \
    -Dhtml-build=disabled \
    -Dpdf-build=disabled
  ninja -C "$BUILD_DIR/mpv" -j"$JOBS"
  ninja -C "$BUILD_DIR/mpv" install
}

# 9. Export .so files & headers into Android app module
export_artifacts() {
  local jni_dir="$ANDROID_DIR/app/src/main/jniLibs/$ARCH"
  local inc_dir="$ANDROID_DIR/app/src/main/cpp/include"
  mkdir -p "$jni_dir" "$inc_dir/mpv" "$inc_dir/libavcodec"

  echo "==> Exporting shared libraries to $jni_dir"
  for lib in libmpv.so libavcodec.so libavformat.so libavutil.so libswresample.so libswscale.so libavfilter.so; do
    cp -f "$PREFIX/lib/$lib" "$jni_dir/$lib"
    "$STRIP" --strip-unneeded "$jni_dir/$lib"
  done

  # Copy libc++_shared.so from NDK
  cp -f "$TOOLCHAIN/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$jni_dir/libc++_shared.so"

  echo "==> Exporting headers to $inc_dir"
  cp -f "$PREFIX/include/mpv/"*.h "$inc_dir/mpv/"
  cp -f "$PREFIX/include/libavcodec/jni.h" "$inc_dir/libavcodec/jni.h"

  echo "==> Verifying SONAMEs:"
  for f in "$jni_dir"/*.so; do
    printf "  %-22s -> " "$(basename "$f")"
    "$READELF" -d "$f" | grep SONAME || true
  done
  ls -lh "$jni_dir"
}

echo "=========================================="
echo "Building libmpv stack for Android $ARCH (API $API_LEVEL)"
echo "NDK: $NDK"
echo "Jobs: $JOBS"
echo "=========================================="

build_dav1d
build_ffmpeg
build_freetype
build_fribidi
build_harfbuzz
build_libass
build_libplacebo
build_mpv
export_artifacts

echo "✅ Done! libmpv + FFmpeg + libass built for $ARCH."
