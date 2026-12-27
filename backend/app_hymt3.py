"""LiveSub API adapter for Tencent Hy-MT3 1.8B GGUF via llama.cpp.

Run llama-server locally with the Q4_K_M model, then run this FastAPI app.
The Android client contract remains /translate and /audio-translate.
"""
import base64
import hmac
import io
import os
import re
import threading
import urllib.error
import urllib.request
import json
import wave
from contextlib import asynccontextmanager
from typing import Optional

from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field
from faster_whisper import WhisperModel

API_KEY = os.getenv("LIVESUB_API_KEY", "")
LLAMA_URL = os.getenv("LIVESUB_LLAMACPP_URL", "http://127.0.0.1:8081").rstrip("/")
LLAMA_MODEL = os.getenv("LIVESUB_MODEL_ID", "tencent/Hy-MT3-1.8B-GGUF:Q4_K_M")
ASR_MODEL_ID = os.getenv("LIVESUB_ASR_MODEL", "base")
ASR_CPU_THREADS = max(1, int(os.getenv("LIVESUB_ASR_CPU_THREADS", "2")))
MAX_AUDIO_BYTES = 900_000
translation_lock = threading.Lock()
asr_lock = threading.Lock()
asr_model = None

LANGUAGE_NAMES = {
    "zh": "Chinese", "zh-tr": "Traditional Chinese", "en": "English",
    "it": "Italian", "de": "German", "fr": "French", "pt": "Portuguese",
    "es": "Spanish", "ja": "Japanese", "tr": "Turkish", "ru": "Russian",
    "ar": "Arabic", "ko": "Korean", "th": "Thai", "nl": "Dutch",
    "vi": "Vietnamese", "ms": "Malay", "id": "Indonesian", "tl": "Filipino",
    "hi": "Hindi", "te": "Telugu", "mr": "Marathi", "he": "Hebrew",
    "bn": "Bengali", "ta": "Tamil", "cs": "Czech", "uk": "Ukrainian",
    "fa": "Persian", "gu": "Gujarati", "ur": "Urdu", "km": "Khmer",
    "my": "Burmese", "si": "Sinhala", "bo": "Tibetan", "mn": "Traditional Mongolian",
    "yue": "Cantonese", "kk": "Arabic-script Kazakh", "ug": "Uyghur",
    "el": "Greek", "cy": "Welsh", "ro": "Romanian", "ca": "Catalan",
    "pa": "Punjabi", "hu": "Hungarian", "gl": "Galician", "sd": "Sindhi",
    "bg": "Bulgarian", "eu": "Basque", "as": "Assamese", "sr": "Serbian",
    "or": "Odia", "hr": "Croatian", "af": "Afrikaans", "kn": "Kannada",
    "lb": "Luxembourgish", "ml": "Malayalam", "sk": "Slovak", "mt": "Maltese",
    "sl": "Slovenian", "eo": "Esperanto", "sa": "Sanskrit", "sq": "Albanian",
    "yi": "Yiddish", "lo": "Lao", "mk": "Macedonian", "hy": "Armenian",
    "be": "Belarusian", "jv": "Javanese", "lt": "Lithuanian", "ka": "Georgian",
    "su": "Sundanese", "lv": "Latvian", "az": "Azerbaijani", "et": "Estonian",
    "ceb": "Cebuano", "fi": "Finnish", "uz": "Uzbek", "sv": "Swedish",
    "ky": "Kyrgyz", "da": "Danish", "tk": "Turkmen", "nb": "Norwegian Bokmal",
    "tt": "Tatar", "ba": "Bashkir", "nn": "Norwegian Nynorsk", "ku": "Kurdish",
    "is": "Icelandic", "ckb": "Central Kurdish", "ga": "Irish", "ps": "Pashto",
    "gd": "Scottish Gaelic", "ne": "Nepali", "ht": "Haitian Creole",
    "mg": "Malagasy", "so": "Somali", "am": "Amharic", "sw": "Swahili",
    "kk-cyrl": "Cyrillic Kazakh", "mn-cyrl": "Cyrillic Mongolian"
}

def authorized(supplied: Optional[str]) -> bool:
    return bool(API_KEY and supplied and hmac.compare_digest(API_KEY, supplied))

def target_code(value: str) -> str:
    code = (value or "").strip().lower().replace("_", "-")
    if not re.fullmatch(r"[a-z]{2,3}(-[a-z]{2,4})?", code):
        raise HTTPException(status_code=422, detail="target_language must be a short language code")
    if code not in LANGUAGE_NAMES and code.split("-", 1)[0] not in LANGUAGE_NAMES:
        raise HTTPException(status_code=422, detail="Target language is not in the configured Hy-MT3 language list")
    return code

def translate_text(text: str, target: str, source: Optional[str] = None,
                   recent_context: Optional[list[str]] = None) -> str:
    clean = " ".join((text or "").split())
    if not clean:
        return ""
    target_name = LANGUAGE_NAMES.get(target, LANGUAGE_NAMES.get(target.split("-", 1)[0], ""))
    source_code = (source or "").lower().replace("_", "-")
    source_name = LANGUAGE_NAMES.get(source_code, LANGUAGE_NAMES.get(source_code.split("-", 1)[0], ""))
    context = [x.strip() for x in (recent_context or [])[-4:] if x and x.strip()]
    prompt_parts = []
    if source_name and source_name != target_name:
        prompt_parts.append(f"Source language: {source_name}.")
    if context:
        prompt_parts.append("Previous dialogue for context only (do not translate it):\n" + "\n".join(context))
    prompt_parts.append(f"Translate the following dialogue into {target_name}. Return only the translation, with no explanation. Preserve the meaning, names, tone and subtitle brevity:\n{clean}")
    payload = {
        "model": LLAMA_MODEL,
        "messages": [{"role": "user", "content": "\n\n".join(prompt_parts)}],
        "temperature": 0.2,
        "top_p": 0.6,
        "top_k": 20,
        "repeat_penalty": 1.05,
        "max_tokens": 256,
        "stream": False,
    }
    request = urllib.request.Request(
        LLAMA_URL + "/v1/chat/completions",
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with translation_lock, urllib.request.urlopen(request, timeout=90) as response:
            result = json.loads(response.read().decode("utf-8"))
        translated = result["choices"][0]["message"]["content"].strip()
    except (urllib.error.URLError, TimeoutError, KeyError, IndexError, ValueError) as exc:
        raise RuntimeError(f"Hy-MT3 llama.cpp request failed: {type(exc).__name__}") from exc
    if not translated:
        raise RuntimeError("Hy-MT3 returned an empty translation")
    return translated

@asynccontextmanager
async def lifespan(_app):
    global asr_model
    asr_model = WhisperModel(
        ASR_MODEL_ID,
        device="cpu",
        compute_type="int8",
        cpu_threads=ASR_CPU_THREADS,
    )
    yield
    asr_model = None

app = FastAPI(title="LiveSub Hy-MT3 CPU API", version="1.0.0", lifespan=lifespan)

class TranslateRequest(BaseModel):
    text: str = Field(min_length=1, max_length=1200)
    target_language: str = Field(min_length=2, max_length=32)
    source_language: Optional[str] = Field(default=None, max_length=32)
    recent_context: list[str] = Field(default_factory=list, max_length=6)

class AudioTranslateRequest(BaseModel):
    audio_base64: str = Field(min_length=1, max_length=1_200_000)
    target_language: str = Field(min_length=2, max_length=32)
    source_language: Optional[str] = Field(default="auto", max_length=32)
    recent_context: list[str] = Field(default_factory=list, max_length=6)

@app.get("/health")
def health(x_api_key: Optional[str] = Header(default=None)):
    if not authorized(x_api_key):
        raise HTTPException(status_code=401, detail="Invalid LiveSub server key")
    ready = asr_model is not None
    return {
        "status": "ok" if ready else "loading",
        "ready": ready,
        "device": "cpu",
        "model": LLAMA_MODEL,
        "speech_model": ASR_MODEL_ID,
        "translation_mode": "faster_whisper_plus_hymt3_gguf",
        "translation_server": LLAMA_URL,
    }

@app.post("/translate")
def translate(request: TranslateRequest, x_api_key: Optional[str] = Header(default=None)):
    if not authorized(x_api_key):
        raise HTTPException(status_code=401, detail="Invalid LiveSub server key")
    if asr_model is None:
        raise HTTPException(status_code=503, detail="Speech model is still loading")
    target = target_code(request.target_language)
    try:
        translated = translate_text(request.text, target, request.source_language, request.recent_context)
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Translation failed: {type(exc).__name__}") from exc
    return {
        "translated_text": translated,
        "model": LLAMA_MODEL,
        "target_language": target,
        "context_used": bool(request.recent_context),
    }

@app.post("/audio-translate")
def audio_translate(request: AudioTranslateRequest, x_api_key: Optional[str] = Header(default=None)):
    if not authorized(x_api_key):
        raise HTTPException(status_code=401, detail="Invalid LiveSub server key")
    if asr_model is None:
        raise HTTPException(status_code=503, detail="Speech model is still loading")
    try:
        pcm = base64.b64decode(request.audio_base64, validate=True)
    except Exception:
        raise HTTPException(status_code=400, detail="audio_base64 is not valid base64")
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
        target = target_code(request.target_language)
        translated = translate_text(transcript, target, detected_source, request.recent_context) if transcript else ""
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Audio translation failed: {type(exc).__name__}") from exc
    return {
        "translated_text": translated,
        "transcript": transcript,
        "source_language": detected_source,
        "speech_detected": bool(transcript),
        "model": f"{ASR_MODEL_ID}+{LLAMA_MODEL}",
        "target_language": target,
    }
