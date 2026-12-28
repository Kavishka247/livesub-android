# LiveSub Cloudflare Worker — two-stage speech pipeline

This Worker exposes LiveSub's authenticated audio transcription and subtitle translation APIs.

## Actual inference models

1. **Speech recognition:** `@cf/openai/whisper-large-v3-turbo` receives 16 kHz mono PCM audio wrapped as WAV.
2. **Subtitle translation:** `@cf/zai-org/glm-4.7-flash` translates recognized dialogue using recent scene context and an optional glossary.
3. **Source language:** Whisper's detected language is returned when available. The Android client may apply its own language identification when automatic detection is selected.

The Android client currently calls `/transcribe` and then `/translate` as separate HTTP requests for each audio chunk. This is a two-stage request path, not a single streaming session.

## API

- `GET /health` — authenticated readiness check; reports the active ASR and translation model IDs.
- `POST /transcribe` — authenticated. Accepts `audio_base64` (raw 16 kHz mono PCM), optional `source_language`, and `recent_context`. Returns `recognized_text`, `source_language`, and model metadata.
- `POST /translate` — authenticated. Accepts `text`, detected `source_language`, `target_language`, optional `recent_context`, and optional `glossary`. Returns `translated_text`.

## Latency, limits and quality

- Android currently captures audio in short chunks and submits them sequentially. The two HTTP stages add network and inference latency; this is not true continuous, low-latency streaming.
- Chunk boundaries, overlapping speech, music, accents, quiet dialogue and recognition errors can cause omissions or mistranslations. Translation cannot restore words that ASR failed to recognize.
- The translation prompt is designed for context-aware audiovisual subtitles, but prompt wording alone does not establish film-level quality. Quality must be measured on real clips with human-reviewed reference translations.
- Workers AI has usage limits and quotas that can change. It is not unlimited or guaranteed to remain free. Check current provider limits and pricing before public release.
- Validate each source/target language pair, accents, fast dialogue, names, idioms, advertisements, timing, omissions, duplicates and end-to-end latency before claiming production quality.
- Do not promise support for every language pair or production-grade performance without test evidence.

## Privacy and secrets

Set a private secret named `LIVESUB_API_KEY` in Cloudflare and use the same value in LiveSub's server settings. Never commit or paste the key into chat, source files or APK build configuration.

Audio is submitted to the configured inference provider for processing. Do not describe the service as fully offline or guarantee provider-side retention behavior without checking the provider's current terms.

## Deploy

The repository's GitHub Actions workflow deploys this folder to the Worker after changes reach `main`. It requires the GitHub repository secrets `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID` and `LIVESUB_API_KEY`.

The Worker name is `livesub-translation`.

## Official references

- Whisper large-v3-turbo: https://developers.cloudflare.com/workers-ai/models/whisper-large-v3-turbo/
- GLM-4.7-Flash: https://developers.cloudflare.com/workers-ai/models/glm-4.7-flash/
- Workers AI pricing: https://developers.cloudflare.com/workers-ai/platform/pricing/
