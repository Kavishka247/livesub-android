"""Self-hosted multilingual translation API for LiveSub.

This is an initial inference-server scaffold, not a trained model. It loads an
open model once per server process. Production deployments need GPU capacity,
request limits, monitoring, authentication and a queue/load balancer.
"""
import os
import threading
from contextlib import asynccontextmanager
from typing import Optional

import torch
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field
from transformers import AutoModelForSeq2SeqLM, AutoTokenizer

MODEL_ID = os.getenv("LIVESUB_MODEL_ID", "google/madlad400-3b-mt")
MAX_INPUT_CHARS = int(os.getenv("LIVESUB_MAX_INPUT_CHARS", "1200"))
MAX_NEW_TOKENS = int(os.getenv("LIVESUB_MAX_NEW_TOKENS", "256"))

tokenizer = None
model = None
model_lock = threading.Lock()


class TranslateRequest(BaseModel):
    text: str = Field(min_length=1, max_length=MAX_INPUT_CHARS)
    target_language: str = Field(min_length=2, max_length=32)
    source_language: Optional[str] = Field(default=None, max_length=32)


class TranslateResponse(BaseModel):
    translated_text: str
    model: str
    target_language: str


@asynccontextmanager
async def lifespan(app: FastAPI):
    global tokenizer, model
    try:
        tokenizer = AutoTokenizer.from_pretrained(MODEL_ID)
        model = AutoModelForSeq2SeqLM.from_pretrained(
            MODEL_ID,
            torch_dtype=torch.float16 if torch.cuda.is_available() else torch.float32,
            low_cpu_mem_usage=True,
        )
        if torch.cuda.is_available():
            model = model.to("cuda")
        model.eval()
    except Exception as exc:
        raise RuntimeError(
            f"Could not load translation model {MODEL_ID}. "
            "Check model access, available memory and runtime dependencies."
        ) from exc
    yield
    model = None
    tokenizer = None


app = FastAPI(title="LiveSub Self-Hosted Translation API", version="0.1.0", lifespan=lifespan)


@app.get("/health")
def health():
    return {
        "status": "ok" if model is not None else "loading",
        "model": MODEL_ID,
        "device": "cuda" if torch.cuda.is_available() else "cpu",
    }


@app.post("/translate", response_model=TranslateResponse)
def translate(request: TranslateRequest):
    if model is None or tokenizer is None:
        raise HTTPException(status_code=503, detail="Translation model is not ready")

    # MADLAD-400 uses target-language tags such as <2en>, <2fr>, <2de>.
    # Pass a model-supported language code (not a display name like 'French').
    target = request.target_language.strip().lower().replace("_", "-")
    if "-" in target:
        target = target.split("-", 1)[0]
    prompt = f"<2{target}> {request.text.strip()}"

    try:
        with model_lock, torch.inference_mode():
            inputs = tokenizer(prompt, return_tensors="pt", truncation=True, max_length=512)
            if torch.cuda.is_available():
                inputs = {key: value.to("cuda") for key, value in inputs.items()}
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
        )
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Translation failed: {type(exc).__name__}") from exc
