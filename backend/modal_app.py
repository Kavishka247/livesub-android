"""Modal-hosted LiveSub Whisper + MADLAD translation API.

Deploy from a trusted machine with:
  modal deploy backend/modal_app.py

Create a Modal Secret named "livesub-api-key" containing LIVESUB_API_KEY.
The app scales to zero after idle time; cold starts include model loading.
"""
import base64
import hmac
import io
import os
import re
import threading
import wave
from contextlib import asynccontextmanager
from typing import Optional

import modal

APP_NAME = "livesub-madlad"
MODEL_ID = os.getenv("LIVESUB_MODEL_ID", "google/madlad400-3b-mt")
ASR_MODEL_ID = os.getenv("LIVESUB_ASR_MODEL", "base")
MAX_INPUT_CHARS = 1200
MAX_AUDIO_BYTES = 900_000

image = (
    modal.Image.debian_slim(python_version="3.11")
    .uv_pip_install(
        "torch==2.6.0",
        "transformers==4.57.1",
        "accelerate>=1.0.0",
        "sentencepiece>=0.2.0",
        "safetensors>=0.5.3",
        "fastapi[standard]>=0.115.0",
        "faster-whisper==1.1.1",
    )
)

app = modal.App(APP_NAME, image=image)
model_lock = threading.Lock()
asr_lock = threading.Lock()
tokenizer = None
translation_model = None
asr_model = None
device = "cpu"


def _authorized(supplied: Optional[str]) -> bool:
    expected = os.getenv("LIVESUB_API_KEY", "")
    return bool(expected and supplied and hmac.compare_digest(expected, supplied))


def _target_code(value: str) -> str:
    target = (value or "").strip().lower().replace("_", "-").split("-", 1)[0]
    if not re.fullmatch(r"[a-z]{2,3}", target):
        from fastapi import HTTPException
        raise HTTPException(status_code=422, detail="target_language must be a valid short language code")
    return target


@asynccontextmanager
async def lifespan(_api):
    global tokenizer, translation_model, asr_model, device
    import torch
    from transformers import AutoModelForSeq2SeqLM, AutoTokenizer
    from faster_whisper import WhisperModel

    if not torch.cuda.is_available():
        raise RuntimeError("Modal GPU is not available; refusing slow CPU model startup")
    device = "cuda"
    tokenizer = AutoTokenizer.from_pretrained(MODEL_ID)
    translation_model = AutoModelForSeq2SeqLM.from_pretrained(
        MODEL_ID,
        torch_dtype=torch.float16,
        device_map="auto",
    )
    translation_model.eval()
    # Keep Whisper on CPU to avoid competing with MADLAD for GPU memory.
    asr_model = WhisperModel(ASR_MODEL_ID, device="cpu", compute_type="int8", cpu_threads=4)
    yield
    tokenizer = None
    translation_model = None
    asr_model = None


from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field

api = FastAPI(title="LiveSub Modal MADLAD API", version="1.0.0", lifespan=lifespan)


class TranslateRequest(BaseModel):
    text: str = Field(min_length=1, max_length=MAX_INPUT_CHARS)
    target_language: str = Field(min_length=2, max_length=32)
    source_language: Optional[str] = Field(default=None, max_length=32)


class AudioTranslateRequest(BaseModel):
    audio_base64: str = Field(min_length=1, max_length=1_200_000)
    target_language: str = Field(min_length=2, max_length=32)
    source_language: Optional[str] = Field(default="auto", max_length=32)


@api.get("/health")
def health(x_api_key: Optional[str] = Header(default=None)):
    if not _authorized(x_api_key):
        raise HTTPException(status_code=401, detail="Invalid LiveSub server key")
    ready = tokenizer is not None and translation_model is not None and asr_model is not None
    return {
        "status": "ok" if ready else "loading",
        "ready": ready,
        "device": device,
        "model": MODEL_ID,
        "speech_model": ASR_MODEL_ID,
        "translation_mode": "self_hosted_whisper_plus_madlad400",
    }


def _translate(text: str, target: str) -> str:
    import torch
    prompt = f"<2{target}> {text.strip()}"
    with model_lock, torch.inference_mode():
        inputs = tokenizer(prompt, return_tensors="pt").to(translation_model.device)
        output = translation_model.generate(
            **inputs,
            max_new_tokens=256,
            num_beams=1,
            do_sample=False,
        )
        result = tokenizer.decode(output[0], skip_special_tokens=True).strip()
    if not result:
        raise RuntimeError("MADLAD returned an empty translation")
    return result


@api.post("/translate")
def translate(request: TranslateRequest, x_api_key: Optional[str] = Header(default=None)):
    if not _authorized(x_api_key):
        raise HTTPException(status_code=401, detail="Invalid LiveSub server key")
    if translation_model is None or tokenizer is None:
        raise HTTPException(status_code=503, detail="MADLAD model is not ready")
    target = _target_code(request.target_language)
    text = " ".join(request.text.split())
    if not text:
        raise HTTPException(status_code=422, detail="text must not be blank")
    try:
        translated = _translate(text, target)
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Translation failed: {type(exc).__name__}") from exc
    return {
        "translated_text": translated,
        "model": MODEL_ID,
        "target_language": target,
        "context_used": False,
    }


@api.post("/audio-translate")
def audio_translate(request: AudioTranslateRequest, x_api_key: Optional[str] = Header(default=None)):
    if not _authorized(x_api_key):
        raise HTTPException(status_code=401, detail="Invalid LiveSub server key")
    if asr_model is None or translation_model is None or tokenizer is None:
        raise HTTPException(status_code=503, detail="Whisper and MADLAD models are not ready")
    try:
        pcm = base64.b64decode(request.audio_base64, validate=True)
    except Exception as exc:
        raise HTTPException(status_code=400, detail="audio_base64 is not valid base64") from exc
    if len(pcm) < 16_000 or len(pcm) > MAX_AUDIO_BYTES or len(pcm) % 2:
        raise HTTPException(status_code=422, detail="Audio must be 0.5 to 28 seconds of 16 kHz mono PCM16")

    wav_buffer = io.BytesIO()
    with wave.open(wav_buffer, "wb") as wav_file:
        wav_file.setnchannels(1)
        wav_file.setsampwidth(2)
        wav_file.setframerate(16_000)
        wav_file.writeframes(pcm)
    wav_buffer.seek(0)

    source_hint = (request.source_language or "auto").strip().lower().replace("_", "-").split("-", 1)[0]
    if source_hint in ("", "auto", "und"):
        source_hint = None
    try:
        with asr_lock:
            segments, info = asr_model.transcribe(
                wav_buffer,
                language=source_hint,
                beam_size=1,
                vad_filter=True,
                condition_on_previous_text=False,
            )
            transcript = " ".join(segment.text.strip() for segment in segments).strip()
            detected_source = (info.language or "und").lower()
        target = _target_code(request.target_language)
        translated = _translate(transcript, target) if transcript else ""
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Audio pipeline failed: {type(exc).__name__}") from exc

    return {
        "translated_text": translated,
        "transcript": transcript,
        "source_language": detected_source,
        "speech_detected": bool(transcript),
        "model": f"{ASR_MODEL_ID}+{MODEL_ID}",
        "target_language": target,
    }


@app.function(
    gpu="L4",
    timeout=900,
    startup_timeout=900,
    scaledown_window=300,
    max_containers=1,
    secrets=[modal.Secret.from_name("livesub-api-key")],
)
@modal.asgi_app()
def web():
    return api
