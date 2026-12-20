# LiveSub split-host deployment

LiveSub can run speech recognition and machine translation on separate FastAPI hosts.

## Services

- Whisper ASR: build context `backend/whisper`, Dockerfile `Dockerfile`, listens on port 8000. POST `/transcribe`, GET `/health`.
- MADLAD translation: build context `backend/translation`, Dockerfile `Dockerfile`, listens on port 8000. POST `/translate`, GET `/health`.
- Vercel remains the public gateway and calls both private services.

## Environment variables on BOTH hosts

- `LIVESUB_API_KEY`: set the same long random secret on both hosts. Never commit or share it publicly.

## Whisper host

- `LIVESUB_ASR_MODEL=tiny` for very small CPU instances; `base` is better but needs more memory.
- `LIVESUB_ASR_CPU_THREADS=2`
- Expose port 8000 and use the generated HTTPS service URL.

## Translation host

- `LIVESUB_MODEL_ID=google/madlad400-3b-mt`
- This model needs several GB of RAM and is not suitable for a 1GB free container. Do not expect it to start on CoalByte's advertised 1GB tier. Use a host with sufficient memory; CPU inference can be slow.
- Expose port 8000 and use the generated HTTPS service URL.

## Vercel project environment variables

Set these in Project Settings -> Environment Variables, then redeploy:

- `LIVESUB_WHISPER_SERVER_URL=https://YOUR-WHISPER-HOST`
- `LIVESUB_TRANSLATION_SERVER_URL=https://YOUR-MADLAD-HOST`
- `LIVESUB_API_KEY`: exactly the same secret configured on both backend hosts.

Do not include a trailing slash in either URL. Do not put the backend secret in the Android app or a public GitHub file.

## Endpoints

- Gateway `GET /api/health` checks both hosts separately.
- Gateway `POST /api/audio-translate` sends audio to Whisper, then sends the recognized transcript to MADLAD.
- Gateway `POST /api/translate` calls MADLAD directly.

## Current limitation

The repository now contains the split-host service code and gateway routing. This does not deploy either AI host. Both hosts must be created and their environment variables configured before the gateway health endpoint can become ready. Free 24/7 compute and model memory are not guaranteed.
