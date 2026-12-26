# LiveSub TranslateGemma 4B — Kaggle GPU test

This is an isolated evaluation notebook. It does not modify the LiveSub Android app, the `main` branch, or the production Vercel backend.

## Open and run

1. Open the notebook file: [LiveSub_TranslateGemma4B_Kaggle_Test.ipynb](https://github.com/Kavishka247/livesub-android/blob/translategemma-kaggle-test/tests/LiveSub_TranslateGemma4B_Kaggle_Test.ipynb).
2. Download the notebook using the GitHub download button.
3. Open [Kaggle Notebooks](https://www.kaggle.com/code) and create a new notebook. Use **File → Import Notebook** to upload the downloaded `.ipynb`.
4. In Notebook options, set **Accelerator → GPU**. If GPU is unavailable, do not run the model cell.
5. The model may require accepting Google's usage conditions on [the TranslateGemma 4B model page](https://huggingface.co/google/translategemma-4b-it). If Hugging Face requests authentication, create a read token and add it to Kaggle **Add-ons → Secrets** with label `HF_TOKEN`. Never paste the token into the notebook or chat.
6. Run cells from top to bottom. The first model download may take several GB and some time.
7. Review the printed translations and execution times. Save outputs before the Kaggle session ends.

## Scope

This first test validates text translation calls only, including English↔Sinhala/Tamil/Malayalam samples. It does not prove accuracy, film-level dialogue quality, Whisper audio transcription, real-time latency, or continuous subtitle performance. Kaggle GPU sessions are temporary and quota-limited; this is not a permanent public inference server.

Do not switch the LiveSub production provider based on this test alone.
