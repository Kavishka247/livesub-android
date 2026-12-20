# Experimental multilingual translation adapter

This file documents the experimental API added in `app_multilingual.py`.
It is deliberately separate from the existing `app.py` so the current APK/backend
contract is not silently changed.

## Start on a GPU test machine

Install the existing backend dependencies, then set the key only in the host's
private environment (never commit it or put it in the Android APK):

```bash
export LIVESUB_API_KEY='set-a-long-random-secret-in-your-host'
export LIVESUB_ENGINE=madlad
export LIVESUB_MODEL_ID=google/madlad400-3b-mt
uvicorn app_multilingual:app --host 0.0.0.0 --port 8000
```

For the experimental Hy-MT3 adapter instead:

```bash
export LIVESUB_ENGINE=hymt3
export LIVESUB_MODEL_ID=tencent/Hy-MT3-1.8B
uvicorn app_multilingual:app --host 0.0.0.0 --port 8000
```

Send requests to `POST /translate` with the existing fields:
`text`, `target_language`, optional `source_language`, `recent_context`,
and `glossary`. Send the secret as the `X-API-Key` header. The `/health`
endpoint also requires that header.

## Important limitations

- MADLAD uses a target prefix such as `<2si>` and currently translates only the
  new text segment. It does not use the context/glossary fields in this adapter.
- Hy-MT3 receives the context/glossary prompt, but earlier English-to-Sinhala
  sample outputs were inaccurate. It is experimental, not approved for Sinhala.
- The language-code table is an input-validation list, not a verified support
  matrix. A code being accepted does not prove that the model handles that pair.
- This does not add speech recognition, timestamp synchronization, subtitle
  buffering, or Android overlay changes. It is only the translation HTTP service.
- No film-quality claim is made. Each source/target pair needs a repeatable test
  set and fluent-speaker review before it is advertised as supported.
- A 3B model needs a suitable remote GPU. The user's 4 GB Android phone is not
  an appropriate host for this model. A temporary notebook GPU is for testing,
  not dependable 24/7 hosting.
- Keep API secrets in private host environment variables. Never put them in the
  APK, public repository, or notebook cells that are shared publicly.
