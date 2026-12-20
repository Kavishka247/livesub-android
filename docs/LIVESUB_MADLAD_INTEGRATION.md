# LiveSub MADLAD integration path

Status recorded after the Colab evaluation on 2026-12-20.

## Android client contract (already present in this branch)

- `SelfHostedTranslationClient` sends recognized text to `POST /translate`.
- `AudioChunkTranslationClient` sends 16 kHz mono PCM16 audio as base64 to `POST /audio-translate`.
- Both clients send `X-API-Key` and expect JSON responses.
- `MainActivity` already lets the user save an HTTPS server base URL and API key, then checks `GET /health`.

The server base URL is the origin only, for example `https://<your-space-host>`. The app adds `/health`, `/translate`, and `/audio-translate` itself.

## Backend contract

The production candidate is `backend/app.py`:

- Loads `google/madlad400-3b-mt` for translation.
- Loads faster-whisper for automatic source-language recognition.
- `GET /health` requires `X-API-Key` and reports `ready: true` only after both models are loaded.
- `POST /translate` accepts `text`, `target_language`, and optional source/context fields.
- `POST /audio-translate` accepts `audio_base64`, `target_language`, and optional `source_language`; it transcribes and translates the chunk.

The Android audio client currently sends approximately 2.2-second chunks with a small overlap. The backend's accepted audio range is 0.5–28 seconds of 16 kHz mono PCM16.

## Deploy and connect

1. Deploy this repository as a Docker-based model Space using the root CUDA-enabled `Dockerfile`.
2. Select compatible GPU hardware. The CUDA Docker image does not provide GPU hardware by itself.
3. In the Space's private Variables and Secrets settings, create `LIVESUB_API_KEY`. Never commit the value.
4. Wait for model loading to finish. The Space must return `ready: true` from `/health`.
5. In LiveSub, open **Configure LiveSub AI server**, enter the Space HTTPS base URL and the same key, save, then use **Test AI server connection**.
6. Test one short microphone session and one permitted video-audio session. Record latency, source transcript accuracy, translated subtitle quality, missing/repeated chunks, and long-session stability.

## Vercel boundary

Vercel is not the MADLAD GPU inference host. The Vercel Hobby project can host lightweight routing/functions, but it does not provide a persistent GPU for this 3B model. The direct Android-to-Space URL is the current simplest integration path for private testing. A public app needs a safer server-side credential/proxy design; do not ship a shared backend secret inside a public APK.

## Not yet verified

- No MADLAD GPU Space deployment or persistent server URL has been confirmed.
- No live `/health` request has yet returned `ready: true` from a MADLAD server.
- No live Android-to-server `/translate` request has been verified.
- No end-to-end audio-to-overlay run has been verified with MADLAD.
- No film-grade quality claim is made. The 17-language Colab outputs are spot checks only.
- A free, always-on GPU host is not guaranteed.
