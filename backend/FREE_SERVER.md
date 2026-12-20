# LiveSub self-hosted CPU server

The actual backend in `app.py` runs:

1. faster-whisper for speech recognition and automatic source-language detection.
2. MADLAD-400-3B-MT for multilingual text translation.

It is not the smaller M2M100 model, and it does not call Gemini. The Android app's
`AudioChunkTranslationClient` sends 16 kHz mono PCM16 chunks to `/audio-translate`.

## Hardware and cost reality

The default translation model has 3 billion parameters. A practical CPU experiment
needs around 16 GB RAM or more, sufficient disk for model weights, and several CPU
cores. A 12 GB free VM or small free CPU container may run out of memory. CPU-only
translation can be slow and is not a promise of live, low-latency subtitles.

There is no guaranteed free unlimited server or free GPU. Cloud availability,
quotas, sleep behaviour and billing rules vary. Check the provider's current terms
before creating a server. Do not enable paid resources or add payment details
unless the account holder has reviewed and approved the cost.

## Build and run on a suitable Linux host

From the repository root:

```bash
docker build -f backend/Dockerfile.free -t livesub-own-ai backend
```

Create a long random secret privately on the server, then run:

```bash
export LIVESUB_API_KEY='YOUR_PRIVATE_RANDOM_SECRET'
docker run -d --name livesub-ai --restart unless-stopped \
  -p 127.0.0.1:8000:8000 \
  -e LIVESUB_API_KEY="$LIVESUB_API_KEY" \
  -e LIVESUB_MODEL_ID='google/madlad400-3b-mt' \
  -e LIVESUB_ASR_MODEL='base' \
  -v livesub-model-cache:/srv/model-cache \
  livesub-own-ai
```

Keep port 8000 private. Put a correctly configured HTTPS reverse proxy in front
before using the endpoint remotely. Save the same private API key in LiveSub's
server settings. Never commit the key or send it in chat.

## API

- `GET /health` with `X-API-Key`; wait for `ready: true`.
- `POST /translate` for recognized text.
- `POST /audio-translate` for base64-encoded 16 kHz mono PCM16 audio, target
  language code and optional source-language hint.

## Current limitations

- This is an open-model baseline, not a newly trained AI model or film-grade engine.
- The translation model does not currently use dialogue context as an instruction.
- Quality varies by language pair, accent, noise and recognition accuracy.
- The repository's CI checks Python syntax and helper tests; it does not deploy,
  load-test, or prove model quality against real audio.
- Before public multi-user release, add rate limits, monitoring, privacy controls,
  abuse protection and language-pair evaluation by fluent speakers.
