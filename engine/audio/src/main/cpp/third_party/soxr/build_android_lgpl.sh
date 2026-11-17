#!/usr/bin/env bash
# Cross-compile libsoxr 0.1.3 as its OWN shared library (libsoxr.so, LGPL-2.1) for the
# shipped Android ABIs, with its SIMD engine active on every one of them (§2 [R2-17],
# Appendix B.2 [RB-10], BN-190).
#
# Upstream soxr 0.1.3 only knows NEON on 32-bit ARM (`__arm__`, FindSIMD32 matching "^arm"),
# so on arm64-v8a it silently built the scalar engines only (BN-013). patches/changes.diff
# (published with the source bundle, LGPL checklist item 6) teaches it AArch64 NEON.
#
# Engine selection: WITH_CR32=OFF removes the scalar single-precision engine, so the 32-bit
# recipes (Fast = QQ, Balanced = MQ) can only run `cr32s` (NEON on ARM, SSE on x86_64). With
# both engines built, soxr picks at runtime through cpu_has_simd32(), which returns false on
# ARM unless libavutil is linked, so armeabi-v7a used to compile cr32s and still run scalar.
# Audiophile (VHQ) stays on the scalar double-precision engine by design (A-076).
#
# Reproducible inputs:
#   - soxr 0.1.3 tarball pinned by SHA-256 (below). Set SOXR_TARBALL to a local copy; the
#     script never downloads anything.
#   - NDK 28.2.13676358 via its own android.toolchain.cmake, API 26.
#   - CMake + Ninja from PATH. Works from Git Bash on Windows, Linux and macOS.
#
# Usage:
#   ANDROID_NDK=<sdk>/ndk/28.2.13676358 SOXR_TARBALL=<path>/soxr-0.1.3.tar.gz \
#     bash build_android_lgpl.sh [abi ...]
#
# Outputs (tracked in git):
#   prebuilts/<abi>/libsoxr.so         stripped, SONAME libsoxr.so, 16 KB LOAD alignment, build ID
#   prebuilts/<abi>/LICENCE            soxr licence text
#   prebuilts/<abi>/SOXR_BUILD.txt     effective engine flags; read by :app:verify<Variant>NativePackaging
#   include/soxr.h
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SOXR_VERSION="0.1.3"
SOXR_SHA256="db6ca1b1e8405c6ef92f8294fc123d910abf0a114003b3f0f13fa57a95fd62d0"
API_LEVEL="${API_LEVEL:-26}"
EXPECTED_NDK="28.2.13676358"

NDK="${ANDROID_NDK:-${ANDROID_NDK_HOME:-}}"
if [[ -z "${NDK}" ]]; then
  echo "ERROR: set ANDROID_NDK to <sdk>/ndk/${EXPECTED_NDK}" >&2
  exit 1
fi
NDK_REV="$(sed -n 's/^Pkg.Revision *= *//p' "${NDK}/source.properties" | tr -d '\r')"
if [[ "${NDK_REV}" != "${EXPECTED_NDK}" ]]; then
  echo "ERROR: NDK ${NDK_REV:-unknown} at ${NDK}; this build is pinned to ${EXPECTED_NDK}" >&2
  exit 1
fi

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) HOST_TAG="windows-x86_64"; EXE=".exe" ;;
  Darwin*) HOST_TAG="darwin-x86_64"; EXE="" ;;
  *) HOST_TAG="linux-x86_64"; EXE="" ;;
esac
TOOLCHAIN="${NDK}/toolchains/llvm/prebuilt/${HOST_TAG}"
STRIP="${TOOLCHAIN}/bin/llvm-strip${EXE}"
READELF="${TOOLCHAIN}/bin/llvm-readelf${EXE}"

native_path() {
  if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi
}
sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

TARBALL="${SOXR_TARBALL:-${SCRIPT_DIR}/.src/soxr-${SOXR_VERSION}.tar.gz}"
if [[ ! -f "${TARBALL}" ]]; then
  echo "ERROR: ${TARBALL} not found. Set SOXR_TARBALL to soxr-${SOXR_VERSION}.tar.gz (sha256 ${SOXR_SHA256})." >&2
  exit 1
fi
ACTUAL_SHA="$(sha256_of "${TARBALL}")"
if [[ "${ACTUAL_SHA}" != "${SOXR_SHA256}" ]]; then
  echo "ERROR: ${TARBALL} sha256 ${ACTUAL_SHA} != pinned ${SOXR_SHA256}" >&2
  exit 1
fi

SRC_ROOT="${SCRIPT_DIR}/.src"
BUILD_ROOT="${SCRIPT_DIR}/.build"
OUT_ROOT="${SCRIPT_DIR}/prebuilts"
SRC_DIR="${SRC_ROOT}/soxr-${SOXR_VERSION}"
# Always start from a pristine tree so the patch applies exactly once.
rm -rf "${SRC_DIR}"
mkdir -p "${SRC_ROOT}" "${BUILD_ROOT}" "${OUT_ROOT}"
tar -C "${SRC_ROOT}" -xzf "${TARBALL}"
if [[ ! -f "${SRC_DIR}/CMakeLists.txt" ]]; then
  echo "ERROR: ${TARBALL} did not unpack to ${SRC_DIR}" >&2
  exit 1
fi
echo "==> Applying patches/changes.diff"
patch -d "${SRC_DIR}" -p1 --forward --batch < "${SCRIPT_DIR}/patches/changes.diff"

build_abi() {
  local abi="$1"
  case "${abi}" in
    arm64-v8a|armeabi-v7a|x86_64) ;;
    *) echo "Unknown or unshipped ABI ${abi} (R1-05: arm64-v8a, armeabi-v7a, x86_64)" >&2; return 1 ;;
  esac
  local build_dir="${BUILD_ROOT}/${abi}"
  local install_dir="${build_dir}/install"
  rm -rf "${build_dir}"
  mkdir -p "${build_dir}"

  echo "==> Configuring soxr ${SOXR_VERSION} for ${abi}"
  cmake -G Ninja -S "$(native_path "${SRC_DIR}")" -B "$(native_path "${build_dir}")" \
    -DCMAKE_TOOLCHAIN_FILE="$(native_path "${NDK}/build/cmake/android.toolchain.cmake")" \
    -DANDROID_ABI="${abi}" \
    -DANDROID_PLATFORM="android-${API_LEVEL}" \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DBUILD_SHARED_LIBS=ON \
    -DBUILD_TESTS=OFF \
    -DBUILD_EXAMPLES=OFF \
    -DWITH_OPENMP=OFF \
    -DWITH_LSR_BINDINGS=OFF \
    -DWITH_AVFFT=OFF \
    -DWITH_CR32=OFF \
    -DWITH_CR32S=ON \
    -DWITH_PFFFT=ON \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384 -Wl,--build-id=sha1" \
    -DCMAKE_INSTALL_PREFIX="$(native_path "${install_dir}")"

  # Gate (RB-10): the SIMD engine must be configured in and the scalar 32-bit one out.
  local config_h="${build_dir}/soxr-config.h"
  if [[ ! -f "${config_h}" ]]; then
    config_h="$(find "${build_dir}" -name soxr-config.h | head -1)"
  fi
  local cr32s cr32 cr64 cr64s
  cr32s="$(sed -n 's/^#define WITH_CR32S *\([0-9]\).*/\1/p' "${config_h}" | head -1)"
  cr32="$(sed -n 's/^#define WITH_CR32 *\([0-9]\).*/\1/p' "${config_h}" | head -1)"
  cr64="$(sed -n 's/^#define WITH_CR64 *\([0-9]\).*/\1/p' "${config_h}" | head -1)"
  cr64s="$(sed -n 's/^#define WITH_CR64S *\([0-9]\).*/\1/p' "${config_h}" | head -1)"
  if [[ "${cr32s}" != "1" || "${cr32}" != "0" ]]; then
    echo "ERROR: ${abi} soxr-config.h has WITH_CR32S=${cr32s:-?} WITH_CR32=${cr32:-?}; need 1 and 0" >&2
    grep '^#define WITH_' "${config_h}" >&2 || true
    return 1
  fi
  local simd_flags
  simd_flags="$(sed -n 's/^SIMD32_C_FLAGS:STRING=//p' "${build_dir}/CMakeCache.txt")"

  echo "==> Building soxr ${abi}"
  cmake --build "$(native_path "${build_dir}")"
  cmake --install "$(native_path "${build_dir}")"

  local so
  so="$(find "${install_dir}" -name 'libsoxr.so' | head -1)"
  if [[ -z "${so}" ]]; then
    echo "ERROR: libsoxr.so not installed for ${abi}" >&2
    return 1
  fi
  local out_dir="${OUT_ROOT}/${abi}"
  mkdir -p "${out_dir}"
  cp -fL "${so}" "${out_dir}/libsoxr.so"
  "${STRIP}" --strip-unneeded "${out_dir}/libsoxr.so"
  cp -f "${SRC_DIR}/LICENCE" "${out_dir}/LICENCE"

  local soname
  soname="$("${READELF}" -d "${out_dir}/libsoxr.so" | sed -n 's/.*(SONAME).*\[\(.*\)\].*/\1/p')"
  if [[ "${soname}" != "libsoxr.so" ]]; then
    echo "ERROR: ${abi} SONAME is '${soname}', expected libsoxr.so" >&2
    return 1
  fi
  if ! "${READELF}" -n "${out_dir}/libsoxr.so" | grep -q 'Build ID'; then
    echo "ERROR: ${abi} libsoxr.so has no GNU build ID" >&2
    return 1
  fi

  {
    echo "# Written by build_android_lgpl.sh; checked by :app:verify<Variant>NativePackaging (BN-190)."
    echo "soxr.version=${SOXR_VERSION}"
    echo "soxr.sha256=${SOXR_SHA256}"
    echo "ndk=${EXPECTED_NDK}"
    echo "abi=${abi}"
    echo "patch=patches/changes.diff"
    echo "WITH_CR32S=${cr32s}"
    echo "WITH_CR32=${cr32}"
    echo "WITH_CR64=${cr64:-0}"
    echo "WITH_CR64S=${cr64s:-0}"
    echo "SIMD32_C_FLAGS=${simd_flags}"
  } > "${out_dir}/SOXR_BUILD.txt"

  if [[ ! -f "${SCRIPT_DIR}/include/soxr.h" ]]; then
    mkdir -p "${SCRIPT_DIR}/include"
    cp -f "${install_dir}/include/soxr.h" "${SCRIPT_DIR}/include/"
  fi
  echo "==> Done ${abi}: ${out_dir}/libsoxr.so ($(du -h "${out_dir}/libsoxr.so" | cut -f1))"
}

ABIS=("$@")
if [[ ${#ABIS[@]} -eq 0 ]]; then
  ABIS=(arm64-v8a armeabi-v7a x86_64)
fi
for abi in "${ABIS[@]}"; do
  build_abi "${abi}"
done
echo "All done. Rebuild :engine:audio; third_party/soxr/CMakeLists.txt imports the prebuilts."
