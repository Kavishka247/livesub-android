# LiveSub Hy-MT3 CPU backend

This is a separate CPU-first backend option. It keeps the Android app API contract
(`/translate`, `/audio-translate`, `X-API-Key`) and replaces the MADLAD
translation engine with Tencent Hy-MT3 1.8B in Q4_K_M GGUF format through llama.cpp.

## Why this model

- Tencent lists **Sinhala (`si`) and Tamil (`ta`)** among Hy-MT3's 102 supported languages.
- The model is published under **Apache-2.0**.
- The Q4_K_M GGUF download is listed as **1.35 GB**; it is smaller than the full-precision weights, but still a substantial one-time download.
- llama.cpp supports CPU inference with `--n-gpu-layers 0`; no GPU is required.

Official model information: https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF

## Run

Install a CPU build of llama.cpp that includes `llama-server`, install the Python
packages in `requirements.txt`, then run:

```bash
export LIVESUB_API_KEY='your-private-long-random-key'
bash backend/run_hymt3_cpu.sh
```

The script starts llama-server and the LiveSub FastAPI backend. The model downloads
on first start. Keep the API behind HTTPS and do not expose the llama-server port
8081 publicly.

## API compatibility

The Android app's existing audio client posts to `/audio-translate` and expects
`translated_text`, `transcript`, and `source_language`; this backend returns
those fields. `/health` reports the active model and readiness.

## Important limits

- This removes the GPU requirement, **not the server requirement**. A host still
  needs enough RAM, disk, CPU time and network bandwidth.
- CPU inference may be too slow for live subtitles on a small free VM. No free
  24/7 host is guaranteed, and this backend has not yet been deployed or benchmarked
  on a real host.
- Whisper CPU transcription and translation are sequential in this version.
  Low latency and film-grade quality are not claimed.
- Sinhala/Tamil language support in the model card does not prove equal quality
  for every source/target pair. Real dialogue evaluation is still required.
- Audio is processed in memory and is not written to disk by this API.
