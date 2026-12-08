# LiveSub self-hosted multilingual translation server (prototype)

This folder starts LiveSub's own translation service. It is an inference wrapper
around an existing open multilingual model; it does **not** train a new foundation
model from scratch.

## Model

Default: `google/madlad400-3b-mt`. Check the model card and license before each
commercial release or redistribution. Model weights are downloaded when the
server starts and require substantial RAM/VRAM and disk space.

## Run

Use a machine with enough memory (a compatible GPU is strongly recommended):

```bash
docker build -t livesub-translator ./backend
docker run --rm -p 8000:8000 --gpus all livesub-translator
```

For CPU-only experiments, omit `--gpus all`; expect slow inference and high
memory requirements. The model download may be several gigabytes.

## API

`GET /health`

`POST /translate`

```json
{
  "text": "Good morning. How are you?",
  "target_language": "si",
  "source_language": "en"
}
```

The target must be a language code supported by the selected model. The source
field is accepted for API compatibility but the baseline model detects/handles
source text implicitly; validate each language pair before shipping.

## Important production work still required

- Add request authentication, quotas, abuse prevention and TLS before public launch.
- Add a bounded job queue, batching, GPU worker pools, autoscaling and monitoring.
- Add robust speech-to-text timestamps, context-aware clause segmentation, glossary
  memory and subtitle formatting in the Android client/service.
- Benchmark language-pair quality with fluent reviewers.
- Test throughput, latency, memory, battery and failure recovery.
- Provide privacy notices and retention controls. Do not log raw speech/transcripts
  by default.
- A public service is not free to operate at unlimited scale: GPU/CPU, bandwidth,
  storage and uptime have real costs. Start with a small capped pilot and expand
  only when capacity is available.

This prototype has not yet been deployed or load-tested. Do not expose it publicly
without the production controls above.
