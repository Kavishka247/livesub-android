# LiveSub Cloudflare Worker — streaming subtitles

This Worker provides LiveSub's cloud inference path:

1. **Speech recognition fallback:** `@cf/openai/whisper-large-v3-turbo` transcribes 16 kHz mono PCM playback chunks for source languages not handled by the on-device streaming recognizer.
2. **On-device streaming speech recognition:** LiveSub uses the sherpa-onnx Nemotron 3.5 ASR streaming model for 32 transcription-ready and broad-coverage language codes. This runs locally after the one-time model download.
3. **Translation:** `@cf/zai-org/glm-4.7-flash` translates dialogue with recent context and an optional glossary.
4. **Incremental subtitle rendering:** `POST /translate-stream` returns model tokens as Server-Sent Events. The Android overlay updates as translation text arrives, while ignoring stale results from older partial speech hypotheses.

## API

- `GET /health` — authenticated readiness check; reports model IDs.
- `POST /transcribe` — authenticated. Accepts `audio_base64` (raw 16 kHz mono PCM), optional `source_language`, and `recent_context`. Returns `recognized_text`.
- `POST /translate` — authenticated JSON translation response.
- `POST /translate-stream` — authenticated SSE translation response. Each event streams incremental model output; the final translated text is assembled by the Android client.

## Quality and runtime limits

- The local streaming recognizer has 560 ms model chunks and is supported for its documented language tiers only. Other source languages use the cloud Whisper chunk fallback, which is not true continuous streaming and may be slower.
- GLM-4.7-Flash supports multilingual generation, but it is a general-purpose model, not a dedicated human subtitle editor. Validate each source/target pair with real dialogue before claiming professional quality.
- Workers AI usage is subject to account quotas and pricing. It is not guaranteed unlimited or permanently free; when limits are reached, requests can fail until quota resets or billing is enabled.
- Translation output streams as the model generates it. Streaming reduces perceived wait but cannot make the model know words that the speech recognizer has not heard yet.
- Context helps preserve names and continuity, but the system cannot guarantee film-level accuracy. Test accents, fast speech, music, overlapping speakers, idioms, negation and names.

## Secrets

Set a private secret named `LIVESUB_API_KEY` in Cloudflare and enter the same value in LiveSub's **Configure LiveSub AI server** settings. Never commit or paste the key into chat, source files or APK build configuration.

## CI validation

Every LiveSub build now bundles this Worker with Wrangler in dry-run mode before publishing an APK. This catches TypeScript/bundling errors without deploying or requiring Cloudflare credentials.

## Deploy

The repository's GitHub Actions workflow deploys this folder to the Worker after changes reach `main`. It requires repository secrets `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID` and `LIVESUB_API_KEY`.

Worker URL:
`https://livesub-translation.kavishkaakalanka274.workers.dev`

## References

- [Nemotron 3.5 streaming ASR documentation](https://k2-fsa.github.io/sherpa/onnx/nemo/nemotron-streaming.html)
- [Cloudflare GLM-4.7-Flash model documentation](https://developers.cloudflare.com/workers-ai/models/glm-4.7-flash/)
