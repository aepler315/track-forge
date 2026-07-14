#!/usr/bin/env bash
# Install (user-local, no sudo) nasm + Linux NDK for build_android_lgpl.sh.
set -euo pipefail

TOOLS="${HOME}/tools"
NDK_VER="28.2.13676358"
NDK_ROOT="${HOME}/android/ndk/${NDK_VER}"
mkdir -p "${TOOLS}" "${HOME}/android"

export PATH="${TOOLS}:${PATH}"

if [[ ! -x "${TOOLS}/nasm" ]]; then
  echo "Fetching nasm..."
  curl -fsSL -o /tmp/nasm.tgz \
    "https://www.nasm.us/pub/nasm/releasebuilds/2.16.03/nasm-2.16.03-linux.tar.xz"
  tar -C /tmp -xf /tmp/nasm.tgz
  cp /tmp/nasm-2.16.03/nasm "${TOOLS}/nasm"
  chmod +x "${TOOLS}/nasm"
fi
"${TOOLS}/nasm" -v

if [[ ! -d "${NDK_ROOT}/toolchains/llvm/prebuilt/linux-x86_64" ]]; then
  echo "Fetching Android NDK (linux host) — this is ~1GB..."
  cd "${HOME}/android"
  # r28c matches the r28.x line used by the project (exact patch not required for FFmpeg).
  if [[ ! -f ndk-linux.zip ]]; then
    curl -fL --retry 3 -o ndk-linux.zip \
      "https://dl.google.com/android/repository/android-ndk-r28c-linux.zip"
  fi
  echo "Unzipping NDK..."
  rm -rf android-ndk-r28c
  unzip -q ndk-linux.zip
  mkdir -p "${HOME}/android/ndk"
  rm -rf "${NDK_ROOT}"
  mv android-ndk-r28c "${NDK_ROOT}"
  rm -f ndk-linux.zip
fi

ls "${NDK_ROOT}/toolchains/llvm/prebuilt/linux-x86_64/bin" | head -5
echo "export ANDROID_NDK=${NDK_ROOT}"
echo "export PATH=${TOOLS}:\$PATH"
echo "DEPS_OK"
