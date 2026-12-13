"""Lightweight LiveSub translation API backed by the Gemini Developer API.

The Gemini key stays on the server. The Android app uses a separate
LIVESUB_API_KEY to authenticate with this backend.
"""
import hmac
import json
import os
import urllib.error
import urllib.request
from typing import Dict, List, Optional

from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field

GEMINI_API_KEY = os.getenv("GEMINI_API_KEY", "")
API_KEY = os.getenv("LIVESUB_API_KEY", "")
GEMINI_MODEL = os.getenv("GEMINI_MODEL", "gemini-2.5-flash-lite")
MAX_INPUT_CHARS = int(os.getenv("LIVESUB_MAX_INPUT_CHARS", "1800"))

LANGUAGES = {
    "af": "Afrikaans", "am": "Amharic", "ar": "Arabic", "ast": "Asturian",
    "az": "Azerbaijani", "ba": "Bashkir", "be": "Belarusian", "bn": "Bengali",
    "bs": "Bosnian", "br": "Breton", "bg": "Bulgarian", "my": "Burmese",
    "ca": "Catalan", "ceb": "Cebuano", "zh": "Chinese", "hr": "Croatian",
    "cs": "Czech", "da": "Danish", "nl": "Dutch", "en": "English",
    "et": "Estonian", "fi": "Finnish", "fr": "French", "fy": "Western Frisian",
    "ff": "Fulah", "gl": "Galician", "ka": "Georgian", "de": "German",
    "el": "Greek", "gu": "Gujarati", "ha": "Hausa", "he": "Hebrew",
    "hi": "Hindi", "hu": "Hungarian", "is": "Icelandic", "ig": "Igbo",
    "ilo": "Ilocano", "id": "Indonesian", "ga": "Irish", "it": "Italian",
    "ja": "Japanese", "jv": "Javanese", "kn": "Kannada", "kk": "Kazakh",
    "km": "Khmer", "ko": "Korean", "lo": "Lao", "lv": "Latvian",
    "lt": "Lithuanian", "lb": "Luxembourgish", "lg": "Luganda",
    "ln": "Lingala", "mg": "Malagasy", "ms": "Malay", "ml": "Malayalam",
    "mr": "Marathi", "mk": "Macedonian", "mn": "Mongolian", "ne": "Nepali",
    "nso": "Northern Sotho", "no": "Norwegian", "oc": "Occitan",
    "pa": "Punjabi", "ps": "Pashto", "fa": "Persian", "pl": "Polish",
    "pt": "Portuguese", "ro": "Romanian", "ru": "Russian", "gd": "Scottish Gaelic",
    "sr": "Serbian", "sd": "Sindhi", "si": "Sinhala", "sk": "Slovak",
    "sl": "Slovenian", "so": "Somali", "es": "Spanish", "su": "Sundanese",
    "sw": "Swahili", "sv": "Swedish", "ss": "Swati", "tl": "Filipino",
    "ta": "Tamil", "te": "Telugu", "th": "Thai", "tn": "Tswana",
    "tr": "Turkish", "uk": "Ukrainian", "ur": "Urdu", "uz": "Uzbek",
    "vi": "Vietnamese", "cy": "Welsh", "wo": "Wolof", "xh": "Xhosa",
    "yi": "Yiddish", "yo": "Yoruba", "zu": "Zulu",
}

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
        raise HTTPException(status_code=503, detail="Server app key is not configured")
    if not x_api_key or not hmac.compare_digest(x_api_key, API_KEY):
        raise HTTPException(status_code=401, detail="Invalid LiveSub server key")

def language_name(code: str) -> str:
    short = (code or "").strip().lower().replace("_", "-").split("-", 1)[0]
    return LANGUAGES.get(short, short)

def call_gemini(prompt: str) -> str:
    if not GEMINI_API_KEY:
        raise HTTPException(status_code=503, detail="Gemini API key is not configured on the server")
    url = f"https://generativelanguage.googleapis.com/v1beta/models/{GEMINI_MODEL}:generateContent"
    payload = {
        "contents": [{"role": "user", "parts": [{"text": prompt}]}],
        "generationConfig": {
            "temperature": 0.1,
            "maxOutputTokens": 256,
            "responseMimeType": "text/plain"
        }
    }
    request = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Content-Type": "application/json",
            "x-goog-api-key": GEMINI_API_KEY,
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=22) as response:
            data = json.loads(response.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode("utf-8", errors="replace")[:500]
        if exc.code == 429:
            raise HTTPException(status_code=429, detail="Gemini free-tier quota or rate limit reached. Try again later.") from exc
        if exc.code in (400, 403):
            raise HTTPException(status_code=502, detail=f"Gemini rejected the request or API key (HTTP {exc.code}). Check server configuration.") from exc
        raise HTTPException(status_code=502, detail=f"Gemini API error (HTTP {exc.code}).") from exc
    except (TimeoutError, urllib.error.URLError) as exc:
        raise HTTPException(status_code=504, detail="Gemini request timed out. Please try again.") from exc
    try:
        parts = data["candidates"][0]["content"]["parts"]
        result = "".join(part.get("text", "") for part in parts).strip()
    except (KeyError, IndexError, TypeError):
        raise HTTPException(status_code=502, detail="Gemini returned no translation text")
    if not result:
        raise HTTPException(status_code=502, detail="Gemini returned an empty translation")
    return result

app = FastAPI(title="LiveSub Gemini Translation API", version="2.0.0")

@app.get("/healthz")
def render_health_check():
    # Public liveness endpoint used only by Render's platform health monitor.
    return {"status": "ok"}

@app.get("/health")
def health(x_api_key: Optional[str] = Header(default=None)):
    require_api_key(x_api_key)
    return {
        "status": "ok",
        "ready": bool(GEMINI_API_KEY),
        "model": GEMINI_MODEL,
        "translation_mode": "gemini_multilingual",
    }

@app.post("/translate", response_model=TranslateResponse)
def translate(request: TranslateRequest, x_api_key: Optional[str] = Header(default=None)):
    require_api_key(x_api_key)
    target = language_name(request.target_language)
    text = " ".join(request.text.split())
    if not text:
        raise HTTPException(status_code=422, detail="Text is empty")
    context = [item.strip()[:300] for item in request.recent_context[-4:] if item.strip()]
    glossary = request.glossary
    prompt = (
        "You are a professional real-time subtitle translator. Translate the NEW subtitle below "
        f"into {target}. The spoken source language is {language_name(request.source_language or '')} "
        "if known; otherwise detect it automatically. Preserve the original meaning, tone, names, "
        "and punctuation. Use natural, concise spoken language. Do not explain, add notes, or repeat "
        "the source. Return only the translation.\n"
        f"Recent dialogue context (for meaning only): {json.dumps(context, ensure_ascii=False)}\n"
        f"Glossary: {json.dumps(glossary, ensure_ascii=False)}\n"
        f"NEW SUBTITLE: {text}"
    )
    translated = call_gemini(prompt)
    return TranslateResponse(
        translated_text=translated,
        model=GEMINI_MODEL,
        target_language=request.target_language,
        context_used=bool(context),
    )
