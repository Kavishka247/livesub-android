# LiveSub multilingual film-subtitle translation engine

## Product target

LiveSub is a general-purpose live subtitle translator. It must not be Sinhala-only:
- Detect the spoken/source language automatically when the speech recognizer provides a reliable language signal.
- Let the viewer choose the target language.
- Support any source/target pair that the selected translation model actually supports.
- Preserve meaning, tone, names, speaker intent and continuity across subtitle segments.
- Display readable, timed subtitles over other apps where Android and the source app permit capture.

## Quality target: film-style subtitles

A professional subtitle workflow does more than translate isolated words. The engine should:
1. Keep a rolling context window of recent recognized utterances.
2. Buffer speech into meaning-complete clauses rather than translating every partial recognition fragment.
3. Retain a small session glossary for names, places, recurring terms and character-specific wording.
4. Translate each clause with the preceding context and target-language instructions.
5. Keep subtitle lines concise and readable without deleting important meaning.
6. Avoid showing unstable partial translations; replace them when a better final recognition result arrives.
7. Preserve timestamps and avoid displaying old translations after newer speech.
8. Fall back gracefully when source language, network or model is unavailable.

Machine translation cannot guarantee the same quality as human-edited film subtitles. Quality must be evaluated separately for each language pair.

## Model strategy

### Broad-coverage baseline

Evaluate Google's MADLAD-400 3B MT as the first broad multilingual baseline. Its published model card describes 400+ languages and an Apache-2.0 license. The model is a translation model, not a conversational context-aware subtitle editor; context must therefore be supplied through careful clause batching and post-processing, and quality must be benchmarked.

Do not select Meta NLLB-200 as the default product model without a separate license review: its published license is non-commercial.

### Runtime constraint

Do not attempt to load a multi-billion-parameter model directly into the current Android app until memory, storage, speed, battery and thermal tests pass on the actual target phone. A 3B model is not a realistic assumption for a low-memory phone-only setup. The Android app should call a replaceable translation-engine interface. A self-hosted/free community inference endpoint may be explored, but free hosting is not guaranteed to be always-on, private, fast or unlimited.

No paid API key is required for the open model itself. Compute/hosting can still cost money. Never hard-code secrets in the APK or ask the user to paste private keys into chat.

## Proposed app architecture

1. **Audio capture:** retain the existing microphone and Android playback-capture paths, respecting Android permissions and source-app capture restrictions.
2. **Speech recognition:** emit partial and final utterances with timestamps and language metadata where available.
3. **Language routing:** normalize source and target language identifiers; use explicit source detection rather than assuming English.
4. **Subtitle segmenter:** merge recognition fragments into meaning-complete clauses with a short bounded wait.
5. **Context manager:** keep a small rolling transcript window and glossary for the current session only.
6. **Translation adapter:** expose a provider-neutral interface so the app can switch between local and self-hosted open models without rewriting the overlay.
7. **Subtitle formatter:** concise target-language phrasing, line wrapping, timing, speaker labels when known, and stale-result suppression.
8. **Overlay:** display the newest stable translation and allow drag positioning.

## Required validation before claiming film-subtitle quality

Build a multilingual evaluation set with permission-cleared sample speech/subtitles. Test multiple language pairs, accents, fast dialogue, names, idioms, overlapping speakers, background music and noisy audio. Have fluent readers assess meaning, naturalness and omissions. Measure recognition delay, translation delay, dropped utterances, subtitle readability, memory, battery and crash rate on the actual Android phone.

## Current implementation status

The current Android app still uses Android speech recognition, ML Kit language identification/translation and an optional MyMemory online fallback. This is not yet the proposed contextual film-subtitle engine. The architecture above is a plan, not a claim that the new model has already been integrated or that a new APK is ready.

## Next engineering milestones

- Add the provider-neutral translation request/result interface.
- Add a bounded context and glossary manager.
- Add subtitle clause segmentation and stale-result handling.
- Prototype the selected open model outside the Android app and benchmark all target language pairs.
- Choose a sustainable inference runtime only after device and hosting constraints are measured.
- Integrate and build an APK only after the prototype passes basic multilingual tests.
