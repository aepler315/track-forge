#!/usr/bin/env bash
# Cross-compile libsoxr 0.1.3 as a shared library for Android ABIs (LGPL).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SOXR_VERSION="${SOXR_VERSION:-0.1.3}"
API_LEVEL="${API_LEVEL:-26}"
JOBS="${JOBS:-$(nproc 2>/dev/null || echo 4)}"

NDK="${ANDROID_NDK:-${ANDROID_NDK_HOME:-}}"
if [[ -z "${NDK}" ]]; then
  echo "ERROR: set ANDROID_NDK" >&2
  exit 1
fi
HOST_TAG="linux-x86_64"
TOOLCHAIN="${NDK}/toolchains/llvm/prebuilt/${HOST_TAG}"
if [[ ! -d "${TOOLCHAIN}" ]]; then
  echo "ERROR: missing ${TOOLCHAIN}" >&2
  exit 1
fi

SRC_ROOT="${SCRIPT_DIR}/.src"
BUILD_ROOT="${SCRIPT_DIR}/.build"
OUT_ROOT="${SCRIPT_DIR}/prebuilts"
# Official SourceForge layout or GitHub tag archive (chirlu/soxr mirrors 0.1.3).
SRC_DIR=""
for candidate in \
  "${SRC_ROOT}/soxr-${SOXR_VERSION}-Source" \
  "${SRC_ROOT}/soxr-${SOXR_VERSION}" \
  "${SRC_ROOT}/soxr-${SOXR_VERSION}-Source" ; do
  if [[ -f "${candidate}/CMakeLists.txt" ]]; then SRC_DIR="${candidate}"; break; fi
done

mkdir -p "${SRC_ROOT}" "${BUILD_ROOT}" "${OUT_ROOT}"

if [[ -z "${SRC_DIR}" ]]; then
  CACHE="/mnt/c/Users/aeple/Development/midi-music/track-forge/.cache/ffmpeg-build"
  if [[ -f "${CACHE}/soxr-${SOXR_VERSION}.tar.gz" ]]; then
    echo "==> Extracting staged soxr-${SOXR_VERSION}.tar.gz"
    tar -C "${SRC_ROOT}" -xzf "${CACHE}/soxr-${SOXR_VERSION}.tar.gz"
  elif [[ -f "${CACHE}/soxr-${SOXR_VERSION}-Source.tar.xz" ]]; then
    # Only if real xz (not SourceForge HTML mirror).
    if file "${CACHE}/soxr-${SOXR_VERSION}-Source.tar.xz" | grep -qi 'xz\|XZ'; then
      tar -C "${SRC_ROOT}" -xf "${CACHE}/soxr-${SOXR_VERSION}-Source.tar.xz"
    fi
  else
    echo "==> Fetching soxr ${SOXR_VERSION} from GitHub mirror"
    curl -L --fail -o "${SRC_ROOT}/soxr.tgz" \
      "https://codeload.github.com/chirlu/soxr/tar.gz/refs/tags/${SOXR_VERSION}"
    tar -C "${SRC_ROOT}" -xzf "${SRC_ROOT}/soxr.tgz"
  fi
  for candidate in \
    "${SRC_ROOT}/soxr-${SOXR_VERSION}-Source" \
    "${SRC_ROOT}/soxr-${SOXR_VERSION}" ; do
    if [[ -f "${candidate}/CMakeLists.txt" ]]; then SRC_DIR="${candidate}"; break; fi
  done
fi

if [[ -z "${SRC_DIR}" || ! -f "${SRC_DIR}/CMakeLists.txt" ]]; then
  echo "ERROR: soxr sources not found under ${SRC_ROOT}" >&2
  ls -la "${SRC_ROOT}" || true
  exit 1
fi
echo "Using soxr sources at ${SRC_DIR}"

build_abi() {
  local abi="$1"
  local triple cmake_abi
  case "${abi}" in
    arm64-v8a)
      triple=aarch64-linux-android
      cmake_abi=arm64-v8a
      ;;
    armeabi-v7a)
      triple=armv7a-linux-androideabi
      cmake_abi=armeabi-v7a
      ;;
    x86_64)
      triple=x86_64-linux-android
      cmake_abi=x86_64
      ;;
    x86)
      triple=i686-linux-android
      cmake_abi=x86
      ;;
    *)
      echo "Unknown ABI ${abi}" >&2
      return 1
      ;;
  esac

  local CC="${TOOLCHAIN}/bin/${triple}${API_LEVEL}-clang"
  local CXX="${TOOLCHAIN}/bin/${triple}${API_LEVEL}-clang++"
  local build_dir="${BUILD_ROOT}/${abi}"
  rm -rf "${build_dir}"
  mkdir -p "${build_dir}"

  echo "==> Configuring soxr for ${abi}"
  cmake -S "${SRC_DIR}" -B "${build_dir}" \
    -DCMAKE_SYSTEM_NAME=Android \
    -DCMAKE_SYSTEM_VERSION="${API_LEVEL}" \
    -DCMAKE_ANDROID_ARCH_ABI="${cmake_abi}" \
    -DCMAKE_ANDROID_NDK="${NDK}" \
    -DCMAKE_ANDROID_STL_TYPE=c++_shared \
    -DCMAKE_C_COMPILER="${CC}" \
    -DCMAKE_CXX_COMPILER="${CXX}" \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_SHARED_LIBS=ON \
    -DBUILD_TESTS=OFF \
    -DBUILD_EXAMPLES=OFF \
    -DWITH_OPENMP=OFF \
    -DWITH_LSR=OFF \
    -DWITH_AVFFT=OFF \
    -DCMAKE_INSTALL_PREFIX="${build_dir}/install"

  echo "==> Building soxr ${abi}"
  cmake --build "${build_dir}" -j"${JOBS}"
  cmake --install "${build_dir}"

  local out_dir="${OUT_ROOT}/${abi}"
  mkdir -p "${out_dir}"
  # Install may put .so in lib/ or lib64/
  local so
  so="$(find "${build_dir}/install" -name 'libsoxr.so*' -type f | head -1)"
  if [[ -z "${so}" ]]; then
    so="$(find "${build_dir}" -name 'libsoxr.so' -type f | head -1)"
  fi
  if [[ -z "${so}" ]]; then
    echo "ERROR: libsoxr.so not found for ${abi}" >&2
    return 1
  fi
  cp -f "${so}" "${out_dir}/libsoxr.so"
  "${TOOLCHAIN}/bin/llvm-strip" --strip-unneeded "${out_dir}/libsoxr.so" || true

  # Headers once into shared include/
  if [[ ! -f "${SCRIPT_DIR}/include/soxr.h" ]]; then
    mkdir -p "${SCRIPT_DIR}/include"
    cp -f "${build_dir}/install/include/soxr.h" "${SCRIPT_DIR}/include/"
    # soxr may also install soxr-lsr.h — skip LSR.
  fi

  # License
  if [[ -f "${SRC_DIR}/LICENCE" ]]; then
    cp -f "${SRC_DIR}/LICENCE" "${out_dir}/LICENCE"
  elif [[ -f "${SRC_DIR}/COPYING.LGPL" ]]; then
    cp -f "${SRC_DIR}/COPYING.LGPL" "${out_dir}/COPYING.LGPL"
  fi

  echo "==> Done ${abi}: ${out_dir}/libsoxr.so ($(du -h "${out_dir}/libsoxr.so" | cut -f1))"
}

ABIS=("$@")
if [[ ${#ABIS[@]} -eq 0 ]]; then
  ABIS=(arm64-v8a armeabi-v7a x86_64 x86)
fi

for abi in "${ABIS[@]}"; do
  build_abi "${abi}"
done

echo "All done. Rebuild :engine:audio to enable TF_HAVE_SOXR."
