# LiveSub public-server prototype (isolated test only)

This folder is a **separate prototype**. It does not replace the current Vercel backend, does not change Android settings, and is not production-ready.

## Current candidate pipeline
- ASR: `@cf/openai/whisper-large-v3-turbo`
- Translation: `@cf/google/gemma-4-26b-a4b-it`
- Public API: `POST /audio-translate`
- Health: `GET /health`

The endpoint accepts the existing 16 kHz mono PCM16 `audio_base64` format and returns a response shaped similarly to LiveSub's current audio translation endpoint.

## Daily quota guard
- Per device: 120 seconds of submitted audio per UTC day.
- Whole public test: 900 seconds (15 minutes) of submitted audio per UTC day.
- Quota is reserved before inference. Failed model calls still consume the reserved quota to prevent retry abuse.
- A single Durable Object serializes quota reservations.
- The public device ID is an anonymous identifier, not strong authentication; it can be spoofed. The global cap is the final safety limit.

## Cost warning
A quota is a usage ceiling, **not a guarantee that provider inference is free**. Cloudflare currently lists Whisper Large v3 Turbo at $0.000513 per audio minute and Gemma 4 at $0.10/M input and $0.30/M output tokens. Workers AI also documents a 10,000-Neuron/day free allocation, but model-specific unit pricing and account eligibility must be checked before enabling public traffic. Do not add a payment method or enable paid overages for this prototype without an explicit decision.

## Test/deployment status
- Not deployed.
- Not connected to Android.
- Existing Vercel backend and production Worker are untouched.
- Test Sinhala, Tamil, English, Malayalam, mixed-language dialogue, long names, negation, overlap, and response latency before any migration.
- This candidate is not yet verified as film-level or as supporting every requested language.

## Deploy prerequisites
Requires a Cloudflare account with Workers AI and Durable Objects enabled. Deploy only as a separate Worker named `livesub-public-test`; do not change the existing `livesub-translation` Worker. A manual deployment workflow should be added only after credentials and account billing behavior are verified.
