"""Self-hosted LiveSub translation API using an existing multilingual MT model.

This is a baseline translation service, not a newly trained or film-grade model.
MADLAD is given only the current subtitle cue: adding free-form dialogue prompts
to this translation-only model can contaminate its output. Context-aware dialogue
translation requires a separately evaluated instruction model or fine-tuning.
"""
import os
import re
import threading
from contextlib import asynccontextmanager
from typing import Dict, List, Optional

import torch
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field
from transformers import AutoModelForSeq2SeqLM, AutoTokenizer

MODEL_ID = os.getenv("LIVESUB_MODEL_ID", "google/madlad400-3b-mt")
MAX_INPUT_CHARS = int(os.getenv("LIVESUB_MAX_INPUT_CHARS", "1200"))
MAX_NEW_TOKENS = int(os.getenv("LIVESUB_MAX_NEW_TOKENS", "256"))
MAX_SOURCE_TOKENS = int(os.getenv("LIVESUB_MAX_SOURCE_TOKENS", "384"))

tokenizer = None
model = None
device = "cuda" if torch.cuda.is_available() else "cpu"
model_lock = threading.Lock()


class TranslateRequest(BaseModel):
    text: str = Field(min_length=1, max_length=MAX_INPUT_CHARS)
    target_language: str = Field(min_length=2, max_length=32)
    source_language: Optional[str] = Field(default=None, max_length=32)
    recent_context: List[str] = Field(default_factory=list, max_length=6)
    glossary: Dict[str, str] = Field(default_factory=dict, max_length=40)


class TranslateResponse(BaseModel):
    translated_text: str
    model: str
    target_language: str
    context_used: bool


@asynccontextmanager
async def lifespan(app: FastAPI):
    global tokenizer, model, device
    device = "cuda" if torch.cuda.is_available() else "cpu"
    try:
        tokenizer = AutoTokenizer.from_pretrained(MODEL_ID)
        model = AutoModelForSeq2SeqLM.from_pretrained(
            MODEL_ID,
            torch_dtype=torch.float16 if device == "cuda" else torch.float32,
            low_cpu_mem_usage=True,
        ).to(device)
        model.eval()
    except Exception as exc:
        raise RuntimeError(
            f"Could not load translation model {MODEL_ID}. "
            "Check model access, available memory and runtime dependencies."
        ) from exc
    yield
    model = None
    tokenizer = None


app = FastAPI(title="LiveSub Self-Hosted Translation API", version="0.3.0", lifespan=lifespan)


@app.get("/health")
def health():
    ready = model is not None and tokenizer is not None
    return {
        "status": "ok" if ready else "loading",
        "model": MODEL_ID,
        "device": device,
        "ready": ready,
        "translation_mode": "multilingual_mt_baseline",
    }


@app.post("/translate", response_model=TranslateResponse)
def translate(request: TranslateRequest):
    if model is None or tokenizer is None:
        raise HTTPException(status_code=503, detail="Translation model is not ready")

    target = request.target_language.strip().lower().replace("_", "-").split("-", 1)[0]
    if not re.fullmatch(r"[a-z]{2,3}", target):
        raise HTTPException(status_code=422, detail="target_language must be a valid short language code")

    cue = " ".join(request.text.split())
    if not cue:
        raise HTTPException(status_code=422, detail="text must contain non-whitespace characters")

    # MADLAD-400 is a translation model. Its expected input is the target tag
    # followed by the source cue. Do not prepend conversational context: that
    # prompt format is not part of its training interface and can be translated
    # into the subtitle or otherwise degrade output.
    prompt = f"<2{target}> {cue}"
    try:
        with model_lock, torch.inference_mode():
            inputs = tokenizer(
                prompt,
                return_tensors="pt",
                truncation=True,
                max_length=MAX_SOURCE_TOKENS,
            )
            inputs = {key: value.to(device) for key, value in inputs.items()}
            output = model.generate(
                **inputs,
                max_new_tokens=MAX_NEW_TOKENS,
                num_beams=1,
                do_sample=False,
            )
            translated = tokenizer.decode(output[0], skip_special_tokens=True).strip()
        if not translated:
            raise ValueError("The model returned an empty translation")
        return TranslateResponse(
            translated_text=translated,
            model=MODEL_ID,
            target_language=target,
            # Context/glossary are accepted for forward compatibility but are
            # deliberately not claimed as used by this translation-only model.
            context_used=False,
        )
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Translation failed: {type(exc).__name__}") from exc
