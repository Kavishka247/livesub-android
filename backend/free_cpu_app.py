"""Low-cost CPU translation API for LiveSub.

Designed as a first deployment target on a small ARM Linux VM.
This is a translation baseline, not a film-grade contextual subtitle model.
"""
import os
import re
import threading
from contextlib import asynccontextmanager
from typing import Dict, List, Optional

import torch
from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field
from transformers import M2M100ForConditionalGeneration, M2M100Tokenizer

MODEL_ID = os.getenv("LIVESUB_MODEL_ID", "facebook/m2m100_418M")
API_KEY = os.getenv("LIVESUB_API_KEY", "")
MAX_INPUT_CHARS = int(os.getenv("LIVESUB_MAX_INPUT_CHARS", "1000"))
MAX_NEW_TOKENS = int(os.getenv("LIVESUB_MAX_NEW_TOKENS", "192"))

tokenizer = None
model = None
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


def require_api_key(x_api_key: Optional[str]) -> None:
    if not API_KEY:
        raise HTTPException(status_code=503, detail="Server API key is not configured")
    if not x_api_key or x_api_key != API_KEY:
        raise HTTPException(status_code=401, detail="Invalid API key")


@asynccontextmanager
async def lifespan(app: FastAPI):
    global tokenizer, model
    if not API_KEY:
        raise RuntimeError("Set LIVESUB_API_KEY before starting the server")
    torch.set_num_threads(max(1, int(os.getenv("LIVESUB_CPU_THREADS", "2"))))
    tokenizer = M2M100Tokenizer.from_pretrained(MODEL_ID)
    model = M2M100ForConditionalGeneration.from_pretrained(
        MODEL_ID,
        low_cpu_mem_usage=True,
    )
    model.eval()
    yield
    model = None
    tokenizer = None


app = FastAPI(
    title="LiveSub Private CPU Translation Server",
    version="1.0.0",
    lifespan=lifespan,
)


@app.get("/health")
def health():
    # Public readiness probe; only /translate consumes protected model resources.
    ready = model is not None and tokenizer is not None
    return {
        "status": "ok" if ready else "loading",
        "model": MODEL_ID,
        "device": "cpu",
        "ready": ready,
        "translation_mode": "m2m100_multilingual_baseline",
    }


@app.post("/translate", response_model=TranslateResponse)
def translate(
    request: TranslateRequest,
    x_api_key: Optional[str] = Header(default=None),
):
    require_api_key(x_api_key)
    if model is None or tokenizer is None:
        raise HTTPException(status_code=503, detail="Translation model is not ready")

    source = (request.source_language or "").strip().lower().replace("_", "-").split("-", 1)[0]
    target = request.target_language.strip().lower().replace("_", "-").split("-", 1)[0]
    supported = tokenizer.lang_code_to_id
    if source not in supported:
        raise HTTPException(status_code=422, detail=f"Unsupported or undetected source language: {source or 'missing'}")
    if target not in supported:
        raise HTTPException(status_code=422, detail=f"Unsupported target language: {target}")

    cue = " ".join(request.text.split())
    if not cue:
        raise HTTPException(status_code=422, detail="text must contain non-whitespace characters")

    try:
        with model_lock, torch.inference_mode():
            tokenizer.src_lang = source
            inputs = tokenizer(cue, return_tensors="pt", truncation=True, max_length=256)
            generated = model.generate(
                **inputs,
                forced_bos_token_id=tokenizer.get_lang_id(target),
                max_new_tokens=MAX_NEW_TOKENS,
                num_beams=1,
                do_sample=False,
            )
            translated = tokenizer.batch_decode(generated, skip_special_tokens=True)[0].strip()
        if not translated:
            raise ValueError("The model returned an empty translation")
        return TranslateResponse(
            translated_text=translated,
            model=MODEL_ID,
            target_language=target,
            # This baseline does not yet use dialogue context or glossary prompts.
            context_used=False,
        )
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Translation failed: {type(exc).__name__}") from exc
