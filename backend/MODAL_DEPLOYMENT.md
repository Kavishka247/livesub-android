# LiveSub Modal server (experimental)

This is a separate Modal deployment for the existing Vercel proxy. It uses the
Transformers-compatible MADLAD-400 3B checkpoint and faster-whisper. It does not
use Colab, Kaggle, or a Hugging Face hosted inference API; model files are
downloaded into the Modal container from the public model repository on first
startup.

## Phone-friendly deployment through GitHub Actions

A manual workflow is included at
`.github/workflows/deploy-livesub-modal.yml` on branch
`madlad-colab-integration`. It deploys the server without needing a PC.

Before running it, an adult account owner must review Modal's current billing
terms and confirm that any GPU usage is acceptable. The workflow starts an L4
GPU deployment; it is not guaranteed to stay within any free credit.

In the GitHub repository, open **Settings → Secrets and variables → Actions**
and add these three repository secrets:

- `MODAL_TOKEN_ID`: a Modal programmatic token ID.
- `MODAL_TOKEN_SECRET`: the matching Modal programmatic token secret.
- `LIVESUB_API_KEY`: a long, random private key used by LiveSub and the server.

Do not paste any of these values into a chat, issue, commit, or screenshot.
After the secrets are added, open **Actions → Deploy LiveSub to Modal →
Run workflow**, select `madlad-colab-integration`, and run it. The job installs
the Modal CLI, creates/overwrites the Modal Secret named `livesub-api-key`,
then deploys `backend/modal_app.py`.

When the workflow succeeds, its log shows the deployed Modal web URL. Set the
Vercel **Preview only** environment variables:

`LIVESUB_TRANSLATION_SERVER_URL=<Modal URL>`

`LIVESUB_API_KEY=<the same private key stored as the GitHub secret>`

Then redeploy the Vercel Preview deployment. Do not change Production settings.
Verify authenticated `GET /health` returns `ready: true`, then test
`POST /translate` and `POST /audio-translate`.

## Cost and limitations

- The app requests one NVIDIA L4 GPU and scales down after 300 seconds idle.
- A cold start downloads several GB of model files and loads MADLAD into GPU
  memory. First request can be slow.
- Modal compute is billable. Free credits are not a guarantee of zero charges.
  Do not deploy or invoke the GPU until an adult account owner has reviewed
  billing and usage limits.
- This file is prepared but has **not** been deployed or run against Modal.
- Translation quality, Sinhala/Tamil quality, real-time latency, and continuous
  subtitle capture still require measured tests. Film-level quality is not
  guaranteed.

The model's public model card documents Transformers loading and the target
language prefix format. This avoids the previous mismatch between the original
Google T5X checkpoint and the PyTorch Transformers loader used by the API.
