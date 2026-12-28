# LiveSub self-hosted audio translation backend

This service is the current **single-process audio path** used by the Android client:

1. **Speech recognition:** faster-whisper. The default is the `base` model; set `LIVESUB_ASR_MODEL` to a supported Whisper model size to change it.
2. **Translation:** Translate Gemma Sub, default model ID `17slever17/translate-gemma-4-sub-e2b` (override with `LIVESUB_MODEL_ID`).

The separate `backend/whisper` and `backend/translation` directories are standalone services; they are **not automatically connected** to this main `backend/app.py` audio endpoint. In particular, the standalone translation service defaults to Tencent Hy-MT3, while the main endpoint uses Translate Gemma Sub.

## Quality and performance status

This is an experimental baseline, **not a validated film-grade translator**. No model name or language-count claim guarantees equal quality for every language pair. Accuracy depends on the spoken language, accent, recording quality, dialogue context and target language.

The current `/audio-translate` endpoint processes each submitted audio chunk independently:
- 16 kHz, mono, PCM16 audio, 0.5–28 seconds per request.
- Whisper currently uses `beam_size=1`, VAD filtering, and disables previous-text conditioning.
- The recognized chunk is translated after transcription. The request's recent dialogue context is passed to the translation prompt.
- There is no persistent streaming ASR session in this endpoint. Short or poorly segmented chunks can lose context; longer chunks increase end-to-end delay.
- The API does not currently provide a measured latency or quality guarantee.

Film-quality validation still requires repeatable real-video tests across representative languages, reference transcripts/translations, subtitle timing checks, and end-to-end measurements on the actual hosting hardware.

## Hardware and cost

Model weights may be openly downloadable, but inference still requires compute, memory, storage and bandwidth. CPU-only operation can be slow; GPU hosting may incur charges. This repository does not provide a free, unlimited, always-on GPU server. Model weights are downloaded on first startup, so allow disk space and outbound network access.

## Build and run

From the repository root:

```bash
docker build -t livesub-audio-api ./backend
docker run --rm -p 8000:8000 \
  -e LIVESUB_API_KEY='use-a-long-private-random-secret' \
  -e LIVESUB_MODEL_ID='17slever17/translate-gemma-4-sub-e2b' \
  -e LIVESUB_ASR_MODEL='base' \
  -v livesub-model-cache:/models \
  livesub-audio-api
```

The included Dockerfile installs CPU PyTorch. For GPU inference, use a CUDA-compatible image and matching PyTorch/CTranslate2 dependencies; validate the image on the intended host before deployment.

## API

Every endpoint requires the `X-API-Key` header matching `LIVESUB_API_KEY`.

- `GET /health`: reports readiness, device and configured model IDs.
- `POST /translate`: translates text with optional recent source-dialogue context and glossary.
- `POST /audio-translate`: accepts base64-encoded 16 kHz mono PCM16 audio, transcribes it with Whisper, then translates the recognized text.

Example audio request:

```json
{
  "audio_base64": "<base64 PCM16 audio>",
  "target_language": "si",
  "source_language": "auto",
  "recent_context": []
}
```

The audio response includes `transcript`, `translated_text`, `source_language`, `speech_detected`, `model` and `target_language`.

## Security and privacy

Use HTTPS, a private API key, rate limits and monitoring before exposing the service. Do not log raw audio or API keys. Audio is decoded and processed in memory by this application; hosting-provider logs, retention and access controls must also be reviewed separately.
