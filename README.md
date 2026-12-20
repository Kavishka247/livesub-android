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

This container starts the repository's own backend:

- faster-whisper for speech recognition and automatic source-language detection.
- MADLAD-400-3B-MT for multilingual subtitle translation.
- `GET /health`, `POST /translate`, and `POST /audio-translate`.
- Private API authentication using the `LIVESUB_API_KEY` secret and `X-API-Key` header.

## Required secret

In Space **Settings → Variables and secrets**, add `LIVESUB_API_KEY` as a secret.
Use the same private value in LiveSub's server settings. Never commit or share it.

## Hardware warning

The default translation model has 3 billion parameters. A practical CPU test host
needs around 16 GB RAM or more, plus disk for model downloads; Whisper also needs
memory and CPU. A small free CPU Space may fail to load the model or respond too
slowly. This Docker configuration fixes which application starts; it does not
provide free GPU, guarantee that a free host has enough memory, or guarantee
film-quality translation.

Model weights download during first startup. Allow several minutes (or longer)
and check the Space logs for model-loading errors. Do not describe the server as
ready until `/health` returns `ready: true`.
