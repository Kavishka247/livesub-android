"""Self-hosted LiveSub translation API using an existing multilingual MT model.

This is a baseline translation service, not a newly trained or film-grade model.
MADLAD is given only the current subtitle cue: adding free-form dialogue prompts
to this translation-only model can contaminate its output. Context-aware dialogue
translation requires a separately evaluated instruction model or fine-tuning.
"""
import os
import re
import threading
import base64
import io
import wave
from contextlib import asynccontextmanager
from typing import Dict, List, Optional

import torch
from fastapi import FastAPI, HTTPException, Header
from pydantic import BaseModel, Field
from transformers import AutoModelForImageTextToText, AutoTokenizer

MODEL_ID = os.getenv("LIVESUB_MODEL_ID", "17slever17/translate-gemma-4-sub-e2b")
MAX_INPUT_CHARS = int(os.getenv("LIVESUB_MAX_INPUT_CHARS", "1200"))
MAX_NEW_TOKENS = int(os.getenv("LIVESUB_MAX_NEW_TOKENS", "256"))
MAX_SOURCE_TOKENS = int(os.getenv("LIVESUB_MAX_SOURCE_TOKENS", "384"))

tokenizer = None
model = None
device = "cuda" if torch.cuda.is_available() else "cpu"
asr_model = None
model_lock = threading.Lock()
asr_lock = threading.Lock()
ASR_MODEL_ID = os.getenv("LIVESUB_ASR_MODEL", "base")
API_KEY = os.getenv("LIVESUB_API_KEY", "")


class TranslateRequest(BaseModel):
    text: str = Field(min_length=1, max_length=MAX_INPUT_CHARS)
    target_language: str = Field(min_length=2, max_length=32)
    source_language: Optional[str] = Field(default=None, max_length=32)
    recent_context: List[str] = Field(default_factory=list, max_length=6)
    glossary: Dict[str, str] = Field(default_factory=dict, max_length=40)


class AudioTranslateRequest(BaseModel):
    audio_base64: str = Field(min_length=1, max_length=1200000)
    target_language: str = Field(min_length=2, max_length=32)
    source_language: Optional[str] = Field(default="auto", max_length=32)
    recent_context: List[str] = Field(default_factory=list, max_length=6)


class TranslateResponse(BaseModel):
    translated_text: str
    model: str
    target_language: str
    context_used: bool


@asynccontextmanager
async def lifespan(app: FastAPI):
    global tokenizer, model, device, asr_model
    device = "cuda" if torch.cuda.is_available() else "cpu"
    try:
        tokenizer = AutoTokenizer.from_pretrained(MODEL_ID)
        model = AutoModelForImageTextToText.from_pretrained(
            MODEL_ID,
            torch_dtype="auto",
            device_map="auto",
        )
        model.eval()
        from faster_whisper import WhisperModel
        asr_model = WhisperModel(
            ASR_MODEL_ID,
            device=device,
            compute_type="float16" if device == "cuda" else "int8",
            cpu_threads=max(1, int(os.getenv("LIVESUB_ASR_CPU_THREADS", "4"))),
        )
    except Exception as exc:
        raise RuntimeError(
            f"Could not load translation model {MODEL_ID}. "
            "Check model access, available memory and runtime dependencies."
        ) from exc
    yield
    model = None
    tokenizer = None
    asr_model = None


app = FastAPI(title="LiveSub Self-Hosted Translation API", version="0.3.0", lifespan=lifespan)


@app.get("/health")
def health(x_api_key: Optional[str] = Header(default=None)):
    require_api_key(x_api_key)
    ready = model is not None and tokenizer is not None and asr_model is not None
    return {
        "status": "ok" if ready else "loading",
        "model": MODEL_ID,
        "device": device,
        "ready": ready,
        "translation_mode": "self_hosted_whisper_plus_translate_gemma_sub",
        "speech_model": ASR_MODEL_ID,
    }


@app.post("/translate", response_model=TranslateResponse)
def translate(request: TranslateRequest, x_api_key: Optional[str] = Header(default=None)):
    require_api_key(x_api_key)
    if model is None or tokenizer is None:
        raise HTTPException(status_code=503, detail="Translation model is not ready")

    target = request.target_language.strip().lower().replace("_", "-").split("-", 1)[0]
    if not re.fullmatch(r"[a-z]{2,3}", target):
        raise HTTPException(status_code=422, detail="target_language must be a valid short language code")

    cue = " ".join(request.text.split())
    if not cue:
        raise HTTPException(status_code=422, detail="text must contain non-whitespace characters")

    try:
        translated = run_gemma_translation(
            cue, target, request.source_language, request.recent_context, request.glossary
        )
        return TranslateResponse(
            translated_text=translated,
            model=MODEL_ID,
            target_language=target,
            context_used=bool(request.recent_context or request.glossary),
        )
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Translation failed: {type(exc).__name__}") from exc


LANGUAGE_NAMES = {
    "af":"Afrikaans","ar":"Arabic","bn":"Bengali","zh":"Chinese","nl":"Dutch",
    "en":"English","fi":"Finnish","fr":"French","de":"German","el":"Greek",
    "hi":"Hindi","id":"Indonesian","it":"Italian","ja":"Japanese","ko":"Korean",
    "ms":"Malay","ml":"Malayalam","ne":"Nepali","fa":"Persian","pl":"Polish",
    "pt":"Portuguese","ru":"Russian","si":"Sinhala","es":"Spanish","sw":"Swahili",
    "sv":"Swedish","ta":"Tamil","te":"Telugu","th":"Thai","tr":"Turkish",
    "uk":"Ukrainian","ur":"Urdu","vi":"Vietnamese","he":"Hebrew","hu":"Hungarian",
    "ro":"Romanian","cs":"Czech","da":"Danish","no":"Norwegian","hr":"Croatian",
    "sr":"Serbian","bg":"Bulgarian","et":"Estonian","lt":"Lithuanian","lv":"Latvian"
}

def language_name(code: Optional[str]) -> str:
    raw = (code or "").strip()
    short = raw.replace("_", "-").lower().split("-", 1)[0]
    return LANGUAGE_NAMES.get(short, raw or "automatically detected language")

def gemma_messages(text: str, target: str, source: Optional[str],
                   recent_context: List[str], glossary: Optional[Dict[str, str]] = None):
    source_name = language_name(source)
    target_name = language_name(target)
    rules = []
    for key, value in list((glossary or {}).items())[:30]:
        key, value = str(key).strip()[:80], str(value).strip()[:120]
        if key and value:
            rules.append(f"{key} => {value}")
    system = (
        f"TASK: Translate {source_name} subtitles into {target_name}.\\n"
        "RULES: Preserve meaning, tone, slang, uncertainty, repetitions, names and incomplete speech. "
        "Do not invent or omit information. Keep recurring terms consistent.\\n"
        + ("GLOSSARY: " + "; ".join(rules) + "\\n" if rules else "")
        + "STYLE: natural, concise, conversational film subtitles.\\n"
        "Translate only CURRENT_SOURCE. PREVIOUS_SOURCE is context only. "
        "Return only the final translation without labels or commentary."
    )
    previous = "\\n".join(str(x).strip()[:400] for x in recent_context[-6:] if str(x).strip())
    user = (f"[PREVIOUS_SOURCE]\\n{previous}\\n\\n" if previous else "")
    user += f"[CURRENT_SOURCE]\\n{text.strip()}"
    return [
        {"role": "system", "content": system},
        {"role": "user", "content": user},
    ]

def run_gemma_translation(text: str, target: str, source: Optional[str],
                           recent_context: List[str], glossary: Optional[Dict[str, str]] = None) -> str:
    messages = gemma_messages(text, target, source, recent_context, glossary)
    with model_lock, torch.inference_mode():
        inputs = tokenizer.apply_chat_template(
            messages,
            add_generation_prompt=True,
            return_tensors="pt",
            return_dict=True,
        ).to(model.device)
        output = model.generate(
            **inputs,
            max_new_tokens=MAX_NEW_TOKENS,
            do_sample=False,
        )
        generated = output[0, inputs["input_ids"].shape[-1]:]
        translated = tokenizer.decode(generated, skip_special_tokens=True).strip()
    if not translated:
        raise ValueError("Translate Gemma returned an empty translation")
    return translated

def require_api_key(supplied: Optional[str]):
    import hmac
    if not API_KEY:
        raise HTTPException(status_code=503, detail="LIVESUB_API_KEY is not configured on this server")
    if not supplied or not hmac.compare_digest(supplied, API_KEY):
        raise HTTPException(status_code=401, detail="Invalid LiveSub server key")


@app.post("/audio-translate")
def audio_translate(request: AudioTranslateRequest, x_api_key: Optional[str] = Header(default=None)):
    """Transcribe PCM audio locally, then translate with the self-hosted MADLAD model."""
    require_api_key(x_api_key)
    if model is None or tokenizer is None or asr_model is None:
        raise HTTPException(status_code=503, detail="Self-hosted AI models are still loading")

    try:
        pcm = base64.b64decode(request.audio_base64, validate=True)
    except Exception:
        raise HTTPException(status_code=400, detail="audio_base64 is not valid base64")
    if len(pcm) < 16000 or len(pcm) > 900000 or len(pcm) % 2:
        raise HTTPException(status_code=422, detail="Audio must be 0.5 to 28 seconds of 16 kHz mono PCM16")

    wav_buffer = io.BytesIO()
    with wave.open(wav_buffer, "wb") as wav_file:
        wav_file.setnchannels(1)
        wav_file.setsampwidth(2)
        wav_file.setframerate(16000)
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
            recognized = " ".join(segment.text.strip() for segment in segments).strip()
            detected_source = (info.language or "und").lower()
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Speech recognition failed: {type(exc).__name__}") from exc

    if not recognized:
        return {
            "translated_text": "",
            "transcript": "",
            "source_language": detected_source,
            "speech_detected": False,
            "model": f"{ASR_MODEL_ID}+{MODEL_ID}",
            "target_language": request.target_language,
        }

    target = request.target_language.strip().lower().replace("_", "-").split("-", 1)[0]
    if not re.fullmatch(r"[a-z]{2,3}", target):
        raise HTTPException(status_code=422, detail="target_language must be a valid short language code")

    try:
        translated = run_gemma_translation(
            recognized, target, detected_source, request.recent_context
        )
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Translation failed: {type(exc).__name__}") from exc

    return {
        "translated_text": translated,
        "transcript": recognized,
        "source_language": detected_source,
        "speech_detected": True,
        "model": f"{ASR_MODEL_ID}+{MODEL_ID}",
        "target_language": target,
    }
