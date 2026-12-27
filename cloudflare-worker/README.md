# LiveSub Cloudflare Worker — two-stage speech pipeline

This Worker provides LiveSub's free-tier cloud inference path:

1. **Speech recognition:** `@cf/openai/whisper-large-v3-turbo` transcribes each 16 kHz mono PCM playback chunk.
2. **Language detection:** the Android app uses ML Kit Language ID on the recognized text when the source language is set to automatic.
3. **Text translation:** `@cf/meta/m2m100-1.2b` translates the recognized text into the selected target language.

The Worker wraps raw PCM in a WAV container before calling Whisper. Audio is sent only for the active subtitle session; this Worker does not intentionally store audio.

## ASR model comparison

The default remains `@cf/openai/whisper-large-v3-turbo`. To run a controlled comparison with the full Whisper model, add this non-secret Worker variable in Cloudflare:

- `LIVESUB_ASR_MODEL=@cf/openai/whisper`

Remove the variable or set any other value to return to the default Turbo model. The authenticated `/health` response reports the active ASR model. Compare both models with the same audio clips and language conditions before changing the default. Full Whisper may be slower; this switch does not guarantee better results or zero-cost unlimited use.

## API

- `GET /health` — authenticated readiness check; reports both model IDs.
- `POST /transcribe` — authenticated. Accepts `audio_base64` (raw 16 kHz mono PCM), optional `source_language`, and `recent_context`. Returns `recognized_text`.
- `POST /translate` — authenticated. Accepts `text`, detected `source_language`, `target_language`, and `recent_context`. Returns `translated_text`.

## Limits and quality

- Workers AI Free has a daily inference allowance (currently 10,000 Neurons/day); it is not unlimited. When exhausted, inference requests can fail until the daily reset. Check current provider limits and pricing before public release.
- Whisper is a batch ASR model, not a true continuous WebSocket streaming recognizer. Current Android capture sends short chunks, so there can still be a few seconds of delay and chunk-boundary errors.
- M2M100 is a multilingual translation model, not a dialogue-aware LLM or human subtitle editor. It does not guarantee film-level translation, preserve every idiom, or support every possible language pair equally.
- Context is supplied as a Whisper recognition hint. The current M2M100 adapter does not yet perform context-aware subtitle rewriting.
- Validate every intended source/target language pair, accents, fast dialogue, names, music, overlapping speakers, timing and omissions before claiming production quality.
- Free-tier quota and model availability can change. Do not promise unlimited service or use this prototype as a guaranteed public multi-user backend.

## Secrets

Set a private secret named `LIVESUB_API_KEY` in Cloudflare and use the same value in LiveSub's server settings. Never commit or paste the key into chat, source files or APK build configuration.

## Deploy

The repository's GitHub Actions workflow deploys this folder to the Worker after changes reach `main`. It requires the GitHub repository secrets `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID` and `LIVESUB_API_KEY`.

The Worker name is `livesub-translation`; the current default app URL is:

`https://livesub-translation.kavishkaakalanka274.workers.dev`

## Official references

- Whisper model: https://developers.cloudflare.com/workers-ai/models/whisper-large-v3-turbo/
- M2M100 model: https://developers.cloudflare.com/workers-ai/models/m2m100-1.2b/
- Workers AI pricing: https://developers.cloudflare.com/workers-ai/platform/pricing/
