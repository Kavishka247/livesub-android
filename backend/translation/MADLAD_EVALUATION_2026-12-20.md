# LiveSub MADLAD-400 evaluation — 2026-12-20

## Environment
- Google Colab runtime with NVIDIA Tesla T4 (15 GB VRAM)
- `torch.cuda.is_available()` returned `True`
- Model: `google/madlad400-3b-mt`
- Loaded successfully with Transformers using FP16 and `device_map="auto"`

## Results supplied from the evaluation run

The following language outputs were produced without runtime errors:

- Sinhala (`si`)
- Tamil (`ta`)
- French (`fr`)
- Spanish (`es`)
- Hindi (`hi`)
- Japanese (`ja`)
- Arabic (`ar`)
- German (`de`)
- Italian (`it`)
- Portuguese (`pt`)
- Chinese (`zh`)
- Korean (`ko`)
- Russian (`ru`)
- Malay (`ms`)
- Indonesian (`id`)
- Bengali (`bn`)
- Urdu (`ur`)

## Sinhala and Tamil multi-sentence spot checks

Three English inputs were translated into both Sinhala and Tamil:
1. A past event followed by a future plan.
2. A short conversational exchange.
3. A longer sentence with a concessive clause and reason.

The supplied outputs were generally understandable. The Tamil conversational output contained a grammatical/naturalness issue. These are small spot checks, not a formal quality benchmark.

## Decision

MADLAD-400-3B-MT is selected as the **primary experimental multilingual translation candidate** for the next LiveSub integration stage.

This evaluation does **not** establish:
- film-grade or professional subtitle quality;
- verified quality for all 17 tested languages or all language pairs;
- support for 50–100 languages at production quality;
- streaming latency or throughput under concurrent use;
- speech-recognition accuracy, subtitle timing, or end-to-end audio-to-overlay performance;
- availability of a free, persistent 24/7 GPU host.

## Next engineering gates

1. Integrate the experimental MADLAD adapter with the existing Android client contract without exposing the API key in the APK.
2. Verify a real server deployment with authenticated `/health` and `/translate` requests.
3. Run end-to-end audio → ASR → translation → timed subtitle → Android overlay tests.
4. Build a larger subtitle benchmark for Sinhala and Tamil first, then add other language pairs after review by fluent speakers.
5. Measure latency, memory, throughput, and failure recovery on the actual hosting hardware.

The Colab T4 session is an evaluation environment only; it is not a production server.
