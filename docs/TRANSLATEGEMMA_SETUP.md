# TranslateGemma integration test

This branch adds an optional TranslateGemma translation adapter and a Hugging Face ZeroGPU
Gradio test app. It does not change the production `main` branch.

## A. Create the temporary model test Space

1. Sign in to Hugging Face and accept Google's Gemma usage conditions on
   https://huggingface.co/google/translategemma-4b-it
2. Create a **new** Gradio Space (do not replace the existing LiveSub Space).
3. Select **ZeroGPU** hardware.
4. Upload the three files from `deploy/hf-zerogpu/` in this branch:
   - `app.py`
   - `README.md`
   - `requirements.txt`
5. Wait for the Space to build, then test English-to-Sinhala and other language pairs in its UI.

The app uses the official TranslateGemma chat template: exactly one text content item with
`source_lang_code`, `target_lang_code`, and `text`.

## B. Connect the test Space to the LiveSub preview backend

After the Space is running, add these environment variables to the **preview/test** Vercel
environment for this branch (do not change production):

- `TRANSLATION_PROVIDER=translategemma_gradio`
- `TRANSLATEGEMMA_GRADIO_URL=https://YOUR-SPACE-SUBDOMAIN.hf.space`
- `TRANSLATEGEMMA_HF_TOKEN=...` (optional for a public Space; if used, create a read-only token
  and add it directly in Vercel, never commit or share it in chat)
- Keep the existing `VAAYA_API_KEY` because Whisper audio transcription still uses the current
  Vaaya service.
- Keep the existing `LIVESUB_API_KEY` for app-to-backend authentication.

The adapter submits to `/gradio_api/call/translate` and reads the completed result. The existing
Android audio request shape is unchanged.

## C. Limits and verification

- Hugging Face ZeroGPU is quota-limited. Free accounts have a small daily GPU allowance, and
  requests may queue or fail after quota is exhausted. This is for model evaluation only, not
  unlimited or 24/7 public service.
- Sinhala, Tamil and Malayalam support must be tested. The model card says 55 languages, but
  this alone does not confirm every requested language pair.
- Keep `main` and production environment variables unchanged until real audio tests pass.
- The adapter code does not include model weights or create a Hugging Face account/Space for you.
