# LiveSub Cloudflare Worker — video/audio translation

This Worker provides LiveSub's video/audio translation path:

1. **Speech recognition:** Cloudflare Workers AI Whisper transcribes each 16 kHz mono PCM playback chunk. The default model is `@cf/openai/whisper-large-v3-turbo`.
2. **Language detection:** the Android app uses ML Kit Language ID on recognized text when source language is set to automatic.
3. **Subtitle translation:** `@cf/zai-org/glm-4.7-flash` translates the recognized dialogue into the selected target language.

The Worker wraps raw PCM in a WAV container before calling Whisper. Audio is sent only for the active subtitle session; this Worker does not intentionally store audio.

## ASR model comparison

The default remains `@cf/openai/whisper-large-v3-turbo`. For a controlled comparison, add this non-secret Worker variable in Cloudflare:

- `LIVESUB_ASR_MODEL=@cf/openai/whisper`

Remove the variable or set any other value to return to Turbo. The authenticated `/health` response reports the active ASR model. Compare both models using the same real audio, language and target-language settings before changing the default. The full Whisper model is a comparison candidate, not a guaranteed accuracy improvement; it may have different latency and output characteristics.

## API

- `GET /health` — authenticated readiness check; reports the active ASR and translation model IDs.
- `POST /transcribe` — authenticated. Accepts `audio_base64` (raw 16 kHz mono PCM), optional `source_language`, and `recent_context`. Returns `recognized_text`.
- `POST /translate` — authenticated. Accepts `text`, detected `source_language`, `target_language`, and `recent_context`. Returns `translated_text`.

## Free-tier limits and quality

- Cloudflare Workers AI currently provides a daily free Neuron allocation. It is limited, shared across model calls, and can be exhausted; this is not unlimited free inference. Check the live Cloudflare pricing page before public release.
- Whisper is a batch ASR model, not a true continuous WebSocket streaming recognizer. Short audio chunks can still introduce delay, omissions and boundary errors.
- GLM-4.7-Flash is the current subtitle translation model in this Worker. Context and glossary support must be verified against the deployed implementation; do not assume that model prompts guarantee cinematic translation quality.
- Validate every intended source/target language pair, accents, fast dialogue, names, music, overlapping speakers, timing and omissions against trusted reference transcripts and human review before claiming film-level quality.
- Free-tier quota, pricing and model availability can change. Do not promise unlimited service or guaranteed public multi-user capacity.

## Secrets

Set a private secret named `LIVESUB_API_KEY` in Cloudflare and use the same value in LiveSub's server settings. Never commit or paste the key into chat, source files or APK build configuration.

## Deploy

The repository's GitHub Actions workflow deploys this folder to the Worker after changes reach `main`. It requires the GitHub repository secrets `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID` and `LIVESUB_API_KEY`.

The Worker name is `livesub-translation`; the current default app URL is:

`https://livesub-translation.kavishkaakalanka274.workers.dev`

## Official references

- Whisper: https://developers.cloudflare.com/workers-ai/models/whisper/
- Whisper large-v3-turbo: https://developers.cloudflare.com/workers-ai/models/whisper-large-v3-turbo/
- GLM-4.7-Flash: https://developers.cloudflare.com/workers-ai/models/glm-4.7-flash/
- Workers AI pricing: https://developers.cloudflare.com/workers-ai/platform/pricing/
