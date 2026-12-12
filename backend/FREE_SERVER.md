# LiveSub free CPU server (first deployment)

This is the first practical self-hosted deployment profile. It uses the open-source
`facebook/m2m100_418M` translation model (MIT license), which supports 100+ languages,
including Sinhala, Tamil and Malayalam. It is a text translation model, not speech
recognition and not a film-grade contextual dialogue model.

## Free hosting target

Oracle Cloud Always Free currently lists up to 2 OCPUs and 12 GB RAM for Ampere A1
compute in the account's home region. This is CPU-only; do not expect GPU speed or
guaranteed real-time film-quality translation. Capacity can be unavailable, and
cloud terms/quotas can change. Check the provider's current limits before creating
anything.

An adult account holder/parent or guardian must handle any cloud-account registration,
identity checks, and billing verification. Do not share passwords, identity documents,
payment details, or private keys in chat.

## Deploy with Docker

Use an Ubuntu ARM64 VM with the Always Free eligible shape only. Keep resource
allocation within the currently advertised free allowance. Install Docker using
the provider's official Ubuntu instructions, then:

```bash
git clone https://github.com/Kavishka247/livesub-android.git
cd livesub-android
openssl rand -hex 32
```

Save the generated value privately as the server's `LIVESUB_API_KEY`. Never commit
it to GitHub or send it in chat.

```bash
export LIVESUB_API_KEY='PASTE_THE_RANDOM_VALUE_ON_THE_SERVER_ONLY'
docker build -f backend/Dockerfile.free -t livesub-free-cpu backend
docker run -d --name livesub-ai --restart unless-stopped \
  -p 127.0.0.1:8000:8000 \
  -e LIVESUB_API_KEY="$LIVESUB_API_KEY" \
  -e LIVESUB_CPU_THREADS=2 \
  -v livesub-model-cache:/srv/model-cache \
  livesub-free-cpu
```

The model downloads on first startup and needs several GB of disk. Keep port 8000
private; do not expose it directly to the public internet. Put a TLS reverse proxy
in front of it and configure HTTPS before entering the address in the Android app.
Use a strong private API key. Do not log raw speech or subtitle text.

## API

- `GET /health` with header `X-API-Key`
- `POST /translate` with header `X-API-Key`

Example body:

```json
{
  "text": "Good morning. How are you?",
  "source_language": "en",
  "target_language": "si",
  "recent_context": [],
  "glossary": {}
}
```

The server only translates text that LiveSub's Android speech recognizer has already
captured. Audio recognition remains on the phone in this first version. The API
accepts context and glossary fields for compatibility but the M2M100 baseline does
not use them; `context_used` therefore remains false.

## Limits and next work

- 2 CPU cores can make translation slow; only one model worker is configured.
- Free hosting is not a promise of unlimited uptime, unlimited traffic, or free GPU.
- This is a private prototype. Before public multi-user release add per-user auth,
  quotas, abuse protection, monitoring, privacy controls and load tests.
- Evaluate Sinhala, Tamil, Malayalam and each intended language pair with fluent
  speakers before describing quality as professional.
- The model's MIT license permits broad use, subject to its license terms; preserve
  notices where required.
