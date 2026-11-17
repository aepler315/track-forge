#!/usr/bin/env bash
# Build FFmpeg 7 LGPL-only shared amalgamation for Android ABIs (Appendix B).
#
# Output (per ABI):
#   prebuilts/<abi>/libffmpeg.so
#   prebuilts/<abi>/include/libav*/...
# Shared multi-ABI headers also copied to third_party/ffmpeg/include/
#
# Usage (from WSL or Linux with NDK + nasm):
#   export ANDROID_NDK=/path/to/ndk   # linux-x86_64 host prebuilt required
#   ./build_android_lgpl.sh           # all ABIs
#   ./build_android_lgpl.sh arm64-v8a x86_64
#
# License: --disable-gpl --disable-nonfree; ships as separate libffmpeg.so (§2).

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
FFMPEG_VERSION="${FFMPEG_VERSION:-7.1.1}"
API_LEVEL="${API_LEVEL:-26}"
JOBS="${JOBS:-$(nproc 2>/dev/null || echo 4)}"

NDK="${ANDROID_NDK:-${ANDROID_NDK_HOME:-}}"
if [[ -z "${NDK}" ]]; then
  echo "ERROR: set ANDROID_NDK to a Linux-host NDK root (toolchains/llvm/prebuilt/linux-x86_64)." >&2
  exit 1
fi
HOST_TAG="linux-x86_64"
TOOLCHAIN="${NDK}/toolchains/llvm/prebuilt/${HOST_TAG}"
if [[ ! -d "${TOOLCHAIN}" ]]; then
  echo "ERROR: missing ${TOOLCHAIN}" >&2
  echo "This script must run on Linux/WSL against a Linux NDK, not the Windows host prebuilt." >&2
  exit 1
fi

SRC_ROOT="${SCRIPT_DIR}/.src"
BUILD_ROOT="${SCRIPT_DIR}/.build"
OUT_ROOT="${SCRIPT_DIR}/prebuilts"
SRC_DIR="${SRC_ROOT}/ffmpeg-${FFMPEG_VERSION}"
TARBALL="ffmpeg-${FFMPEG_VERSION}.tar.xz"
URL="https://ffmpeg.org/releases/${TARBALL}"

mkdir -p "${SRC_ROOT}" "${BUILD_ROOT}" "${OUT_ROOT}"

if [[ ! -d "${SRC_DIR}" ]]; then
  echo "==> Fetching FFmpeg ${FFMPEG_VERSION}"
  if [[ ! -f "${SRC_ROOT}/${TARBALL}" ]]; then
    curl -L --fail -o "${SRC_ROOT}/${TARBALL}" "${URL}"
  fi
  tar -C "${SRC_ROOT}" -xf "${SRC_ROOT}/${TARBALL}"
fi

# Appendix B demuxers/decoders + parsers needed for real bitstreams.
COMMON_CFG=(
  --disable-gpl
  --disable-nonfree
  --disable-debug
  --disable-doc
  --disable-programs
  --disable-avdevice
  --disable-avfilter
  --disable-swscale
  --disable-postproc
  --disable-network
  --disable-iconv
  --disable-zlib
  --disable-bzlib
  --disable-lzma
  --disable-sdl2
  --disable-xlib
  --disable-everything
  --enable-avcodec
  --enable-avformat
  --enable-avutil
  --enable-swresample
  --enable-protocol=file,fd,pipe
  # Demuxers (§8.2 / Appendix B)
  --enable-demuxer=flac,mp3,ogg,mov,wav,aiff,ape,wv,dsf,iff,mpegts,aac
  # Parsers (bitstream framing)
  --enable-parser=aac,flac,mpegaudio,vorbis,opus,ac3
  # Decoders
  --enable-decoder=flac,alac,mp3,mp3float,aac,aac_fixed,vorbis,opus,ape,wavpack
  --enable-decoder=pcm_s16le,pcm_s16be,pcm_s24le,pcm_s24be,pcm_s32le,pcm_s32be
  --enable-decoder=pcm_f32le,pcm_f32be,pcm_f64le,pcm_f64be,pcm_u8,pcm_s8
  --enable-decoder=pcm_s24le_planar,pcm_s32le_planar,pcm_s16le_planar,pcm_f32le_planar
  --enable-decoder=dsd_lsbf,dsd_msbf,dsd_lsbf_planar,dsd_msbf_planar
  # Bitstream filters used by some AAC/MP3 paths
  --enable-bsf=aac_adtstoasc,mp3_header_decompress
  --enable-static
  --disable-shared
  --enable-pic
)

# Disable hand-written asm for all ABIs so static libs are PIC-clean when
# amalgamated into one libffmpeg.so (NEON/x86asm objects break -shared otherwise).
# Decode performance remains fine for M1; re-enable per-ABI asm later if needed.
COMMON_CFG+=(--disable-asm --disable-x86asm)
echo "NOTE: building with --disable-asm for PIC-safe libffmpeg.so amalgamation"

# ABI -> (FFMPEG_ARCH, FFMPEG_CPU, ANDROID_TARGET_TRIPLE, CPU_FLAGS)
configure_abi() {
  local abi="$1"
  case "${abi}" in
    arm64-v8a)
      ARCH=aarch64
      CPU=armv8-a
      TRIPLE=aarch64-linux-android
      EXTRA_CFLAGS="-O3 -fPIC"
      EXTRA_LDFLAGS=""
      ;;
    armeabi-v7a)
      ARCH=arm
      CPU=armv7-a
      TRIPLE=armv7a-linux-androideabi
      EXTRA_CFLAGS="-O3 -fPIC -mfpu=neon -mfloat-abi=softfp"
      EXTRA_LDFLAGS=""
      ;;
    x86_64)
      ARCH=x86_64
      CPU=x86-64
      TRIPLE=x86_64-linux-android
      EXTRA_CFLAGS="-O3 -fPIC"
      EXTRA_LDFLAGS=""
      ;;
    x86)
      ARCH=x86
      CPU=i686
      TRIPLE=i686-linux-android
      EXTRA_CFLAGS="-O3 -fPIC -mstackrealign"
      EXTRA_LDFLAGS=""
      ;;
    *)
      echo "Unknown ABI: ${abi}" >&2
      return 1
      ;;
  esac

  local CC="${TOOLCHAIN}/bin/${TRIPLE}${API_LEVEL}-clang"
  local CXX="${TOOLCHAIN}/bin/${TRIPLE}${API_LEVEL}-clang++"
  local AR="${TOOLCHAIN}/bin/llvm-ar"
  local NM="${TOOLCHAIN}/bin/llvm-nm"
  local RANLIB="${TOOLCHAIN}/bin/llvm-ranlib"
  local STRIP="${TOOLCHAIN}/bin/llvm-strip"
  if [[ ! -x "${CC}" ]]; then
    echo "ERROR: compiler not found: ${CC}" >&2
    return 1
  fi

  local build_dir="${BUILD_ROOT}/${abi}"
  local prefix="${build_dir}/install"
  rm -rf "${build_dir}"
  mkdir -p "${build_dir}"
  pushd "${build_dir}" >/dev/null

  echo "==> Configuring FFmpeg for ${abi} (${TRIPLE})"
  # shellcheck disable=SC2086
  "${SRC_DIR}/configure" \
    --prefix="${prefix}" \
    --target-os=android \
    --arch="${ARCH}" \
    --cpu="${CPU}" \
    --enable-cross-compile \
    --cc="${CC}" \
    --cxx="${CXX}" \
    --ar="${AR}" \
    --nm="${NM}" \
    --ranlib="${RANLIB}" \
    --strip="${STRIP}" \
    --sysroot="${TOOLCHAIN}/sysroot" \
    --extra-cflags="${EXTRA_CFLAGS}" \
    --extra-ldflags="${EXTRA_LDFLAGS}" \
    --extra-libs="-lm" \
    "${COMMON_CFG[@]}"

  echo "==> Building ${abi}"
  make -j"${JOBS}"
  make install

  # Amalgamate static libs into one LGPL shared object (libffmpeg.so).
  local out_dir="${OUT_ROOT}/${abi}"
  mkdir -p "${out_dir}"
  local libdir="${prefix}/lib"
  echo "==> Linking amalgamated libffmpeg.so for ${abi}"
  "${CC}" -shared -Wl,-soname,libffmpeg.so \
    -o "${out_dir}/libffmpeg.so" \
    -Wl,--whole-archive \
    "${libdir}/libavformat.a" \
    "${libdir}/libavcodec.a" \
    "${libdir}/libswresample.a" \
    "${libdir}/libavutil.a" \
    -Wl,--no-whole-archive \
    -lm -llog \
    ${EXTRA_LDFLAGS}

  "${STRIP}" --strip-unneeded "${out_dir}/libffmpeg.so" || true

  # Headers (ABI-identical; keep a copy per ABI and a shared tree).
  rm -rf "${out_dir}/include"
  cp -a "${prefix}/include" "${out_dir}/include"

  # Licence gate (§2 [R2-11], [RB-03], BN-191; replaces the old `|| true` report of BN-014):
  # config.h must say CONFIG_GPL = CONFIG_NONFREE = CONFIG_VERSION3 = 0, or the build fails.
  local config_h="${build_dir}/config.h"
  if [[ ! -f "${config_h}" ]]; then
    echo "ERROR: ${config_h} missing; cannot verify the FFmpeg licence" >&2
    exit 1
  fi
  local flag value
  for flag in CONFIG_GPL CONFIG_NONFREE CONFIG_VERSION3; do
    value="$(sed -n "s/^#define ${flag} \([0-9]\)$/\1/p" "${config_h}")"
    if [[ "${value}" != "0" ]]; then
      echo "ERROR: ${abi} FFmpeg ${flag}=${value:-missing}; the build must be LGPL-2.1-or-later only" >&2
      exit 1
    fi
  done
  grep -E '^#define (CONFIG_GPL|CONFIG_NONFREE|CONFIG_VERSION3|FFMPEG_LICENSE|FFMPEG_CONFIGURATION) ' \
    "${config_h}" > "${out_dir}/LICENSE_REPORT.txt"
  if [[ -f "${SRC_DIR}/COPYING.LGPLv2.1" ]]; then
    cp "${SRC_DIR}/COPYING.LGPLv2.1" "${out_dir}/COPYING.LGPLv2.1"
  fi

  popd >/dev/null
  echo "==> Done ${abi}: ${out_dir}/libffmpeg.so ($(du -h "${out_dir}/libffmpeg.so" | cut -f1))"
}

ABIS=("$@")
if [[ ${#ABIS[@]} -eq 0 ]]; then
  ABIS=(arm64-v8a armeabi-v7a x86_64)  # R1-05: x86 is not shipped
fi

for abi in "${ABIS[@]}"; do
  configure_abi "${abi}"
done

# Shared include tree (from last built ABI — headers are arch-independent).
SHARED_INCLUDE="${SCRIPT_DIR}/include"
rm -rf "${SHARED_INCLUDE}"
# Prefer arm64 headers if present.
if [[ -d "${OUT_ROOT}/arm64-v8a/include" ]]; then
  cp -a "${OUT_ROOT}/arm64-v8a/include" "${SHARED_INCLUDE}"
elif [[ -d "${OUT_ROOT}/${ABIS[0]}/include" ]]; then
  cp -a "${OUT_ROOT}/${ABIS[0]}/include" "${SHARED_INCLUDE}"
fi

echo ""
echo "All done. Prebuilts under ${OUT_ROOT}"
echo "Rebuild :engine:audio to pick up TF_HAVE_FFMPEG."
