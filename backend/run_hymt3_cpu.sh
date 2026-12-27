#!/usr/bin/env bash
set -euo pipefail

# Start the quantized Hy-MT3 translation engine on CPU.
# llama-server must be installed (llama.cpp build with server support).
# It downloads the 1.35 GB Q4_K_M model on first launch.
llama-server \
  --hf-repo tencent/Hy-MT3-1.8B-GGUF:Q4_K_M \
  --host 127.0.0.1 \
  --port 8081 \
  --n-gpu-layers 0 \
  --ctx-size 4096 \
  --threads "${LIVESUB_TRANSLATION_THREADS:-2}" \
  --parallel 1 &
LLAMA_PID=$!
trap 'kill "$LLAMA_PID" 2>/dev/null || true' EXIT

export LIVESUB_LLAMACPP_URL="${LIVESUB_LLAMACPP_URL:-http://127.0.0.1:8081}"
export LIVESUB_ASR_MODEL="${LIVESUB_ASR_MODEL:-base}"
export LIVESUB_ASR_CPU_THREADS="${LIVESUB_ASR_CPU_THREADS:-2}"

python -m uvicorn app_hymt3:app --host 0.0.0.0 --port "${PORT:-8000}" --workers 1
