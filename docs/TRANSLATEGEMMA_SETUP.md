# TranslateGemma integration test

This branch adds an optional TranslateGemma translation adapter to the existing audio pipeline.
It does not change the production `main` branch.

## Required server configuration

The audio endpoint still uses the existing Vaaya Whisper transcription service, so keep
`VAAYA_API_KEY` configured for ASR. To route translation through TranslateGemma, configure:

- `TRANSLATION_PROVIDER=translategemma`
- `TRANSLATEGEMMA_BASE_URL=https://YOUR-MODEL-SERVER` (base URL only; the adapter appends `/v1/chat/completions`)
- `TRANSLATEGEMMA_MODEL=google/translategemma-4b-it` (optional; this is the default)
- `TRANSLATEGEMMA_API_KEY=...` (optional, only if the model server requires bearer authentication)

The model server must expose an OpenAI-compatible chat-completions endpoint and must actually
load `google/translategemma-4b-it`. Vercel serverless functions do not host the 4B model weights;
this repository change is only the adapter/proxy side.

## Important limitations before enabling

- Google requires users to accept the Gemma usage terms on Hugging Face before downloading
  the gated model files.
- The model card describes 55 supported languages. This integration's language-code map does
  not prove that every listed language is supported; Sinhala, Tamil and Malayalam must be
  tested against the running model before enabling those language pairs for users.
- Keep `TRANSLATION_PROVIDER` unset or set to `vaaya` until a real inference test passes.
- Whisper remains the existing Vaaya ASR service; this branch changes only the translation
  provider selection.
- No model weights, hosting, API key, or running inference endpoint are included in this commit.
