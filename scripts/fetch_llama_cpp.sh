#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
TARGET_DIR="$ROOT_DIR/third_party/llama.cpp"
LLAMA_TAG="${LLAMA_TAG:-b13602}"

if [ -f "$TARGET_DIR/CMakeLists.txt" ]; then
  echo "llama.cpp already present at $TARGET_DIR"
  exit 0
fi

mkdir -p "$ROOT_DIR/third_party"
git clone --depth 1 --branch "$LLAMA_TAG" https://github.com/ggml-org/llama.cpp.git "$TARGET_DIR"
echo "Fetched llama.cpp ($LLAMA_TAG) into $TARGET_DIR"
