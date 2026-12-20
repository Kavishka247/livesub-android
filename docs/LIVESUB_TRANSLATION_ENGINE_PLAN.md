# LiveSub multilingual film-subtitle translation engine

## Product target

LiveSub is a general-purpose live subtitle translator:
- Detect the spoken/source language automatically when the speech recognizer provides a reliable language signal.
- Let the viewer choose the target language.
- Support language pairs covered by the selected translation model.
- Preserve meaning, tone, names, speaker intent and continuity across subtitle segments.
- Display readable, timed subtitles over other apps where Android and the source app permit capture.

## Quality target

Professional film subtitles require more than a strong translation model:
1. High-quality speech recognition with stable final segments and timestamps.
2. Meaning-complete subtitle clauses rather than isolated partial fragments.
3. Rolling dialogue context and a session glossary for names, places and recurring terms.
4. Natural target-language dialogue that preserves meaning, tone and relationships.
5. Consistent terminology and concise readable line breaks.
6. Stale-result suppression and subtitle/audio synchronization.
7. Per-language-pair evaluation by fluent readers, including omissions and mistranslations.

Machine translation cannot guarantee human-edited film-subtitle quality. Do not describe the app as film-level until real audio tests and language-pair evaluations pass.

## Current selected model stack

- ASR service: faster-whisper, default model `large-v3-turbo` (configurable using `LIVESUB_ASR_MODEL`).
- Translation service: Tencent `tencent/Hy-MT3-1.8B`, loaded with Transformers 5.6+ and its chat template.
- Context: recent dialogue and optional glossary passed from the Android client through the Vercel gateway.
- Gateway: Vercel `/api/audio-translate` calls Whisper first, then Hy-MT3. Gemini remains an optional fallback only when no Hy-MT3 translation host is configured.

Hy-MT3's model card lists Sinhala, Tamil and Malayalam among its supported languages and publishes the model under Apache-2.0. Verify each language pair with real samples; model coverage is not a quality guarantee.

## Runtime constraints

Hy-MT3-1.8B is a multi-gigabyte BF16 model. It cannot run on the user's 4GB Android phone and is not suitable for tiny free containers. A sufficiently provisioned GPU host or high-memory machine is needed; CPU inference can be slow. Whisper large-v3-turbo also needs a host with adequate memory/compute for responsive use. Open model weights do not make compute hosting free.

Do not hard-code secrets in the APK or ask the user to paste private keys into chat.

## Implemented in repository

- Split FastAPI services for Whisper ASR and translation.
- Translation service adapter changed from MADLAD's seq2seq interface to Tencent Hy-MT3's causal language model and chat template.
- Translation prompt now includes source-language hint, recent dialogue, glossary and film-subtitle style constraints.
- Vercel gateway now prefers the configured Hy-MT3 host; Gemini is a fallback only when the Hy-MT3 host URL is absent.
- Deployment guide documents required host and Vercel environment variables.

## Not yet completed or verified

- Neither AI host is confirmed deployed and connected to Vercel.
- Model loading and inference have not been run against a provisioned host in this change.
- The Android APK has not been rebuilt and tested with the new live engine.
- Real-audio tests, Sinhala/Tamil/Malayalam quality evaluation, latency, dropped-chunk and synchronization checks remain outstanding.
- No claim of film-level quality is justified until these tests pass.

## Required validation

Use permission-cleared speech and reference subtitles. Evaluate English→Sinhala, English→Tamil, Sinhala→English, Tamil→English and additional supported pairs. Include names, idioms, fast speech, accents, music, noise and overlapping speakers. Measure ASR omissions, translation fidelity/naturalness, delay, dropped utterances, subtitle readability, RAM, GPU use and stability on the actual deployment host and Android phone.
