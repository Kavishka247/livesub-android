# LiveSub Cloudflare Worker — Android audio translation adapter

This Worker now implements the Android app's expected `POST /audio-translate` contract.

## Pipeline

1. Accepts mono 16 kHz PCM16 audio as `audio_base64`.
2. Wraps PCM in WAV and calls Cloudflare Whisper Large V3 Turbo.
3. Sends the transcript to Meta M2M100 1.2B for the selected target language.
4. Returns `transcript`, `translated_text`, and `source_language` to the Android app.

It also retains `/transcribe`, `/translate`, and authenticated `/health`.

## Language support

The translation adapter maps language codes to M2M100 language names. Sinhala (`si`) and Tamil (`ta`) are included in the model's published 100-language coverage. Only language codes present in the Worker's `LANGUAGES` map are accepted by this adapter; extend and validate the map before using other app languages.

## Important automatic-detection limitation

The documented Cloudflare Whisper response schema exposes transcription text and subtitle segments, but does not guarantee a detected-language field. The Worker uses a language field if the provider returns one; otherwise it uses the source language sent by the app. If the app sends `source_language: "auto"` and Whisper does not return a language, the Worker returns HTTP 422 rather than guessing. Automatic source-language detection is therefore **not yet verified end-to-end**.

## Free-tier limits and cost

Workers AI currently includes 10,000 Neurons per day on the Free plan. This is a daily allowance, not unlimited use. Whisper audio and M2M100 translation both consume that allowance; requests may fail after it is exhausted. Check the current Cloudflare pricing page before relying on the quota for frequent or long video sessions.

## Deploy

The repository workflow is intentionally manual-only. Deployment requires the Cloudflare account's existing GitHub repository secrets:
- `CLOUDFLARE_API_TOKEN`
- `CLOUDFLARE_ACCOUNT_ID`
- `LIVESUB_API_KEY`

The app's server URL should be the Worker base URL, and the app's API key must exactly match the Worker's `LIVESUB_API_KEY` secret.

Do not expose the API key in source code, commit it, or send it in chat. Keep the Worker behind HTTPS.

## Quality and privacy limits

- This is a two-stage transcription + machine translation pipeline, not film-grade subtitle localization.
- Whisper batch inference and sequential translation can add delay; dropped or overlapping dialogue still needs real-device testing.
- Sinhala/Tamil being listed as supported languages does not prove high quality for every language pair.
- The Worker does not intentionally persist submitted audio; Cloudflare model data-retention and service terms should be reviewed before public release.
- No unlimited free quota or 24/7 uptime is promised.

## Official references

- Whisper model: https://developers.cloudflare.com/workers-ai/models/whisper-large-v3-turbo/
- M2M100 model: https://developers.cloudflare.com/workers-ai/models/m2m100-1.2b/
- Workers AI pricing: https://developers.cloudflare.com/workers-ai/platform/pricing/
