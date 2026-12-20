# LiveSub split-host deployment

LiveSub uses separate speech-recognition and translation services behind the Vercel gateway.

## Services

- Whisper ASR: build context `backend/whisper`, Dockerfile `Dockerfile`, port 8000. POST `/transcribe`, GET `/health`.
- Tencent Hy-MT3 translation: build context `backend/translation`, Dockerfile `Dockerfile`, port 8000. POST `/translate`, GET `/health`.
- Vercel remains the public gateway and calls both private services.

## Translation model

Default model: `tencent/Hy-MT3-1.8B`.

Hy-MT3 supports 102 languages, including Sinhala, Tamil and Malayalam. It uses Transformers 5.6+ and the model's chat template. The API passes recent dialogue and glossary terms as context and asks the model to translate only the new subtitle cue.

The 1.8B model is several gigabytes in BF16. It is not suitable for a 4GB Android phone or tiny free containers. Plan for a GPU host or a sufficiently large RAM host; CPU inference may be slow. The model weights are open-source under Apache-2.0, but compute/hosting can still cost money. Do not assume free 24/7 inference.

## Environment variables on BOTH hosts

- `LIVESUB_API_KEY`: same long random secret on both services. Never commit or share it publicly.

## Whisper host

- `LIVESUB_ASR_MODEL=large-v3-turbo` for a stronger recognition starting point when the host has enough memory/compute; use `base` only for constrained CPU testing.
- `LIVESUB_ASR_CPU_THREADS=2`
- Expose port 8000 and use the generated HTTPS service URL.

## Hy-MT3 translation host

- `LIVESUB_MODEL_ID=tencent/Hy-MT3-1.8B`
- `LIVESUB_MAX_NEW_TOKENS=160`
- Expose port 8000 and use the generated HTTPS service URL.
- Use a host with enough RAM/GPU memory to load the BF16 model. A small 1GB/4GB free container is not sufficient.

## Vercel project environment variables

Set these in Project Settings -> Environment Variables, then redeploy:

- `LIVESUB_WHISPER_SERVER_URL=https://YOUR-WHISPER-HOST`
- `LIVESUB_TRANSLATION_SERVER_URL=https://YOUR-HYMT3-HOST`
- `LIVESUB_API_KEY`: exactly the same secret configured on both backend hosts.
- `GEMINI_API_KEY` is optional and is used only as a fallback when no Hy-MT3 translation host is configured.

Do not include trailing slashes in service URLs. Do not put backend secrets in the Android app or public GitHub files.

## Endpoints

- Gateway `GET /api/health` checks configured hosts.
- Gateway `POST /api/audio-translate` sends audio to Whisper, then sends the transcript and recent dialogue context to Hy-MT3.
- Gateway `POST /api/translate` calls Hy-MT3 directly.

## Current limitations

The repository contains the split-host service code and gateway routing. This does not deploy either AI host. Both hosts must be created and their environment variables configured before the gateway can become ready. Free 24/7 compute is not guaranteed. Model quality must be benchmarked for each language pair before describing output as film-level.
