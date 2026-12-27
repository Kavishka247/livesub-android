# LiveSub Modal server (experimental)

This is a separate Modal deployment for the existing Vercel proxy. It uses the
Transformers-compatible MADLAD-400 3B checkpoint and faster-whisper. It does not
use Colab, Kaggle, or a Hugging Face hosted inference API; model files are
downloaded into the Modal container from the public model repository on first
startup.

## Required setup

1. Create a Modal Secret named `livesub-api-key` with one environment variable:
   `LIVESUB_API_KEY`. Use the same private value as the Vercel Preview
   `LIVESUB_API_KEY`. Never commit or paste the secret into chat.
2. From a trusted computer with the Modal CLI authenticated, run:
   `modal deploy backend/modal_app.py`
3. Copy the deployed HTTPS URL and set Vercel **Preview only**:
   `LIVESUB_TRANSLATION_SERVER_URL=<Modal URL>`
   Keep `LIVESUB_API_KEY` identical in both services, then redeploy Preview.
4. Verify authenticated `GET /health` returns `ready: true`, then test
   `POST /translate` and `POST /audio-translate`.

## Cost and limitations

- The app requests one NVIDIA L4 GPU and scales down after 300 seconds idle.
- A cold start downloads several GB of model files and loads MADLAD into GPU
  memory. First request can be slow.
- Modal compute is billable. Free credits are not a guarantee of zero charges;
  do not deploy or invoke the GPU until an adult account owner has reviewed
  billing and usage limits.
- This file is prepared but has **not** been deployed or run against Modal.
- Translation quality, Sinhala/Tamil quality, real-time latency, and continuous
  subtitle capture still require measured tests. Film-level quality is not
  guaranteed.

The model's public model card documents Transformers loading and the target
language prefix format. This avoids the previous mismatch between the original
Google T5X checkpoint and the PyTorch Transformers loader used by the API.
