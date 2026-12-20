#!/usr/bin/env bash
set -euo pipefail

# Vendors complete required third-party C++ inference backends into native-core/third_party/.
# Detects and repairs partial/truncated checkouts where CMakeLists.txt exists without src/.
# Usage:
#   ./native-core/scripts/vendor_deps.sh              # vendors complete stable-diffusion.cpp + ggml
#   ./native-core/scripts/vendor_deps.sh --all        # adds llama.cpp + whisper.cpp

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
THIRD_PARTY_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)/third_party"
SD_REF="${SD_REF:-master}"
LLAMA_REF="${LLAMA_REF:-master}"
WHISPER_REF="${WHISPER_REF:-master}"

mkdir -p "${THIRD_PARTY_DIR}"

sd_dir="${THIRD_PARTY_DIR}/stable-diffusion.cpp"
if [ ! -f "${sd_dir}/CMakeLists.txt" ] || [ ! -d "${sd_dir}/src" ]; then
  echo "[vendor_deps] stable-diffusion.cpp missing or incomplete (src/ absent). Performing clean shallow clone (${SD_REF})..."
  rm -rf "${sd_dir}"
  git clone --depth 1 --branch "${SD_REF}" https://github.com/leejet/stable-diffusion.cpp.git "${sd_dir}"
fi

if [ ! -f "${sd_dir}/ggml/CMakeLists.txt" ] || [ ! -d "${sd_dir}/ggml/src" ]; then
  echo "[vendor_deps] Initializing stable-diffusion.cpp ggml submodule..."
  git -C "${sd_dir}" submodule update --init --depth 1 ggml
fi

# Verify completeness strictly
for req in "${sd_dir}/CMakeLists.txt" "${sd_dir}/src" "${sd_dir}/ggml/CMakeLists.txt" "${sd_dir}/ggml/src"; do
  if [ ! -e "${req}" ]; then
    echo "[vendor_deps] ERROR: Required path missing after vendoring: ${req}" >&2
    exit 1
  fi
done

if [[ "${1:-}" == "--all" ]]; then
  if [ ! -f "${THIRD_PARTY_DIR}/llama.cpp/CMakeLists.txt" ] || [ ! -d "${THIRD_PARTY_DIR}/llama.cpp/src" ]; then
    rm -rf "${THIRD_PARTY_DIR}/llama.cpp"
    git clone --depth 1 --branch "${LLAMA_REF}" https://github.com/ggml-org/llama.cpp.git "${THIRD_PARTY_DIR}/llama.cpp"
  fi
  if [ ! -f "${THIRD_PARTY_DIR}/whisper.cpp/CMakeLists.txt" ] || [ ! -d "${THIRD_PARTY_DIR}/whisper.cpp/src" ]; then
    rm -rf "${THIRD_PARTY_DIR}/whisper.cpp"
    git clone --depth 1 --branch "${WHISPER_REF}" https://github.com/ggml-org/whisper.cpp.git "${THIRD_PARTY_DIR}/whisper.cpp"
  fi
fi

echo "[vendor_deps] Verified complete native sources. Ready for ./gradlew :app:assembleDebug -PenableNativeBuild=true -PstrictNativeBuild=true"
