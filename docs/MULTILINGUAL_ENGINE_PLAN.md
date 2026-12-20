# LiveSub multilingual translation engine plan

## Goal

Support a broad set of major world languages (target: 50–100+) with one target-language selector. Detect the spoken source language automatically where the speech-recognition engine can identify it. Do not advertise a language as supported until its speech recognition and translation pair has passed tests.

## Current repository findings (2026-12-20)

- `backend/translation/app.py` currently loads `tencent/Hy-MT3-1.8B`.
- The language-name table contains many language codes, but a code in that table does **not** prove that the configured model supports that language or translates it well.
- The current app's `apply_chat_template(..., return_tensors="pt")` result is treated as a mapping (`**inputs`, `inputs["input_ids"]`). In the Colab test, the reliable form was `return_dict=True`; the server implementation should use that form and test it against the selected Transformers version.
- The Colab T4 run loaded Hy-MT3, but the user's English-to-Sinhala examples were materially inaccurate. Therefore Hy-MT3 must not be declared production-ready for Sinhala or film subtitles based on model loading alone.
- The repository README and runtime implementation are inconsistent: README describes MADLAD-400-3B-MT, while `app.py` defaults to Hy-MT3-1.8B. Documentation must match the actual selected model before deployment.
- No end-to-end LiveSub audio-to-subtitle service is currently verified as ready.

## Proposed architecture

1. **Audio capture (Android):** retain the existing internal-audio / microphone capture path and send short, timestamped audio chunks. Keep the user's selected target language independent from source-language detection.
2. **ASR (Whisper / faster-whisper):** return transcript segments with start/end timestamps and detected source language. Preserve segment boundaries; do not merge unrelated dialogue.
3. **Translation interface:** define one stable internal contract:
   - input: text, source language (optional), target language, recent dialogue context, glossary, and subtitle constraints;
   - output: translated text, engine/model identifier, detected/used language codes, and a clear error if the pair is unsupported.
4. **Multilingual model adapters:** allow a configured engine to translate supported pairs. Evaluate Hy-MT3 and MADLAD-400-3B-MT first; keep other models as candidates only after checking language coverage, license, runtime requirements, and measured quality. Do not chain several models by default because that adds delay and can compound errors.
5. **Subtitle post-processing:** preserve meaning, names, numbers, negation and tone; keep context across adjacent lines; apply concise reading-length rules without dropping meaning. Do not invent dialogue.
6. **Overlay:** display translated text using original ASR timestamps, with buffering/reordering safeguards to reduce late or out-of-order subtitles.

## Model selection rules

- **Hy-MT3-1.8B:** broad multilingual candidate (Tencent documents 102 languages), but current Sinhala sample tests failed. Keep it as an experimental adapter, not the default production engine until it passes a repeatable test set.
- **MADLAD-400-3B-MT:** candidate for wider language coverage. Its larger model footprint means it must be tested on a temporary GPU host; it is not suitable for the user's 4 GB Android phone. Verify the exact language list and license for the chosen checkpoint before enabling commercial distribution.
- **SeamlessM4T / NLLB family:** optional comparison candidates only. Check exact text-to-text direction support and license restrictions before commercial use; do not assume speech support means every text translation direction is supported.

## Acceptance tests before enabling a language

Create a fixed evaluation set for every proposed source→target pair, including:
- ordinary conversation;
- idioms and slang;
- questions, negation, tense and pronouns;
- names, numbers and mixed-language dialogue;
- multi-sentence film dialogue with context.

Have fluent speakers review meaning, naturalness and subtitle readability. Record pair-level results. A language can be selectable only when ASR detection and translation both pass. Do not claim “film-level” or “100 languages supported” from a model card alone.

## Operational constraints

- The translation model runs on a remote GPU host, not on the user's 4 GB phone.
- A temporary Colab GPU session is suitable for evaluation, not a reliable public backend. It can disconnect and is not a 24/7 host.
- No free, always-available GPU or zero-cost inference is guaranteed. Do not add paid APIs, billing, or card requirements without the user's explicit approval.
- Never place model credentials or API keys in the Android app, repository, notebook output, or public commits.

## Immediate engineering sequence

1. Keep this work isolated on the `multilingual-engine-plan` branch; do not alter the working APK or production endpoints yet.
2. Fix and unit-test the chat-template input handling in the Hy-MT3 adapter.
3. Build a small repeatable evaluation script for English→Sinhala, English→Tamil, English→Spanish, English→French, and a non-Latin language pair.
4. Compare Hy-MT3 and MADLAD on the same examples using the same subtitle instructions.
5. Choose a model per validated language-pair coverage and measured quality; then integrate the adapter into the existing `/translate` contract.
6. Reconcile README, environment variables, health response, and deployment instructions with the actual running model.

## Important status

This document is an engineering plan, not a completed implementation. No model has been proven film-quality, no 50–100 language matrix has passed evaluation, and no production AI host is currently confirmed ready.


## Implementation update (2026-12-20)

- Added `backend/translation/app_multilingual.py`: a separate experimental FastAPI adapter selectable between MADLAD-400-3B-MT and Hy-MT3 through private environment variables. It preserves the existing `/health` and `/translate` style contract and requires the API key in the `X-API-Key` header.
- Added `backend/translation/EXPERIMENTAL_MULTILINGUAL.md` with GPU test-run instructions and limitations.
- The new adapter is isolated from `app.py`; the existing APK and production endpoint are not changed.
- MADLAD context/glossary support is not implemented in this first adapter; the Hy-MT3 path does accept context, but its Sinhala quality remains unproven and previously poor.
- No inference run, Android integration, audio pipeline test, latency benchmark, or fluent-speaker review has been completed for this adapter. It is not film-level or production-ready.
