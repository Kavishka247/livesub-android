# LiveSub self-hosted multilingual translation server (prototype)

This service runs an existing multilingual machine-translation model. It does not
train a new foundation model and it is **not yet a film-grade contextual subtitle
engine**.

## Model and hardware

Default model: `google/madlad400-3b-mt`. Review the model card and license before
commercial distribution. Model weights are downloaded at startup and require
several gigabytes of storage and substantial RAM/VRAM. A compatible GPU is strongly
recommended. A low-memory Android phone is not a realistic host for this 3B model.

## Run on a suitable Linux machine

```bash
docker build -t livesub-translator ./backend
docker run --rm -p 8000:8000 --gpus all livesub-translator
```

CPU-only execution may be extremely slow and memory-intensive. The current Docker
image is a prototype and has not been deployed or load-tested.

## API

`GET /health` reports model readiness, selected device and baseline mode.

`POST /translate` accepts:

```json
{
  "text": "Good morning. How are you?",
  "target_language": "si",
  "source_language": "en",
  "recent_context": [],
  "glossary": {}
}
```

MADLAD-400 expects a target language token followed by the text to translate.
The service intentionally sends only the current subtitle cue in that format.
The model is a translation model, not an instruction-following dialogue editor;
prepending free-form conversation prompts can leak context into the translated
subtitle or degrade the result. Accordingly, the API currently reports
`context_used: false`. The context and glossary fields are reserved for a future
context-capable engine and are not falsely advertised as active.

The source language field is accepted for client compatibility; this baseline
model detects source language implicitly. Verify language-pair quality separately.

## Local helper tests

From the backend directory:

```bash
python -m unittest discover -s tests -v
```

These tests validate deterministic text/context helpers only. They do not prove
translation quality, latency, or model compatibility.

## Required before calling this film-quality or production-ready

- Integrate and benchmark a genuinely context-capable multilingual instruction
  model or a subtitle-specific fine-tuned model.
- Add clause assembly, timestamps, speaker/character continuity and glossary
  handling in the app/engine.
- Evaluate each language pair with fluent reviewers using dialogue, idioms,
  names, fast speech, accents, overlap and background noise.
- Measure end-to-end speech recognition and translation latency on the target
  phone and on the actual inference host.
- Add authentication, quotas, abuse prevention, TLS, bounded queues, monitoring
  and privacy/retention controls before any public deployment.
- Do not log raw speech or transcripts by default.
- GPU compute, bandwidth and uptime cost money; free unlimited hosting cannot
  be promised.

No public server is deployed by this repository. A server address must be supplied
only after a real host is configured and secured.
