---
title: LiveSub Self-Hosted AI API
emoji: "💬"
colorFrom: blue
colorTo: purple
sdk: docker
app_port: 7860
pinned: false
---

# LiveSub self-hosted AI API

This Space runs the repository backend in `backend/app.py`:

- faster-whisper for speech recognition and automatic source-language detection.
- MADLAD-400-3B-MT for multilingual subtitle translation.
- `GET /health`, `POST /translate`, and `POST /audio-translate`.
- Private API authentication using the `LIVESUB_API_KEY` secret and `X-API-Key` header.

## Hardware requirement

The root Dockerfile uses a CUDA-enabled PyTorch runtime. Select a compatible GPU Space hardware for practical MADLAD-400-3B inference. A CUDA-enabled container does **not** grant GPU hardware and does not make GPU hosting free. On CPU-only hardware, this 3B model may be too slow or exceed available memory. Do not assume a free tier can run it.

The model weights are downloaded from Hugging Face during first startup. Allow several minutes or longer, depending on network and disk speed. The Space must finish building and loading before it can serve requests.

## Required secret

In Space **Settings → Variables and secrets**, add `LIVESUB_API_KEY` as a private secret. Generate a long random value and enter the same value in LiveSub's **Configure LiveSub AI server** screen. Never commit the key, put it in the APK, or send it in chat.

## Connect the Android app

1. Deploy this repository as a Docker Space with compatible GPU hardware.
2. Wait for the Space build and model startup to finish.
3. Use the Space's HTTPS URL as the server address in LiveSub (do not add `/health` or `/translate` to the base URL).
4. Enter the same private API key in the app and tap **Test AI server connection**.
5. Only after the health test succeeds, test one short audio session.

The Android client already sends `/translate` requests for recognized text and `/audio-translate` requests for 16 kHz mono PCM16 audio chunks. The backend's `/audio-translate` path runs faster-whisper followed by MADLAD. This is an integration path in source code; it is not proof that a deployed Space is running or that the complete audio-to-overlay flow has passed device testing.

## Current limitations

- Colab T4 testing confirms the model can load and produced useful spot-check translations in 17 languages. This is not a formal benchmark or a professional subtitle-quality certification.
- Speech recognition accuracy, subtitle timing, chunk overlap, dropped-sentence behavior, latency, and long-session stability still need end-to-end tests on the actual deployed GPU and Android phone.
- A temporary notebook runtime is for evaluation, not dependable 24/7 hosting.
- A free, always-on GPU service is not guaranteed. Check hardware and billing terms before enabling any paid resource.
