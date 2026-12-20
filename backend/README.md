# LiveSub self-hosted AI server

This backend runs both stages on infrastructure you control:

1. **Speech recognition:** faster-whisper (Whisper multilingual model), with automatic source-language detection.
2. **Translation:** MADLAD-400-3B-MT, an open multilingual translation model.

It does not call Gemini or another hosted AI API. It does not train a new foundation model, and the baseline is **not yet film-grade**.

## Hardware reality

The default translation model has 3 billion parameters. Plan for a Linux host with substantial memory (16 GB RAM is a practical starting point for CPU experiments; more is safer) or a compatible GPU with sufficient VRAM. Whisper also needs memory and compute. CPU-only operation can be slow and is not suitable for a low-latency public service without benchmarking.

The model weights are downloaded on first startup. Allow sufficient disk space and outbound network access for this initial download. The Android phone is only the client; it does not host these models.

## Build and run

From the repository root:

```bash
docker build -t livesub-own-ai ./backend
docker run --rm -p 8000:8000 \
  -e LIVESUB_API_KEY='use-a-long-private-random-secret' \
  -e LIVESUB_MODEL_ID='google/madlad400-3b-mt' \
  -e LIVESUB_ASR_MODEL='base' \
  -v livesub-model-cache:/models \
  livesub-own-ai
```

The included Dockerfile is CPU-first. For GPU deployment, use a CUDA-enabled PyTorch base image and install the matching CUDA PyTorch/CTranslate2 dependencies. Do not expose the service publicly without HTTPS, authentication, rate limits and monitoring.

## API

Every endpoint requires the `X-API-Key` header matching `LIVESUB_API_KEY`.

- `GET /health` reports readiness and model names.
- `POST /translate` translates a recognized text cue.
- `POST /audio-translate` accepts the Android app's 16 kHz mono PCM16 audio chunks, runs Whisper, then translates the recognized text with MADLAD.

Audio request:

```json
{
  "audio_base64": "<base64 PCM16 audio>",
  "target_language": "si",
  "source_language": "auto",
  "recent_context": []
}
```

Audio response contains `transcript`, `translated_text`, `source_language`, `speech_detected` and the engine names. The existing Android `AudioChunkTranslationClient` already calls `/audio-translate`; set LiveSub's custom translation endpoint to this server's HTTPS base URL and save the same private API key.

## Important limitations

- MADLAD is a translation model, not a conversational dialogue editor. This baseline translates the recognized cue faithfully but does not yet use recent context as an instruction prompt.
- Whisper language and word accuracy vary by language, accent, recording quality and background noise.
- Support for 400+ languages in a model card does not mean every language pair has equal quality. Validate each pair separately.
- This backend has not yet been deployed, load-tested, or verified against the user's sample audio.
- Hosting, GPU compute, disk, bandwidth and uptime can cost money. No free unlimited server is promised.
- Audio is processed in memory; do not add raw-audio logging. Configure host-level retention and access controls before production use.
