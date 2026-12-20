"""Experimental multilingual translation API for LiveSub.

Select with LIVESUB_ENGINE=madlad or LIVESUB_ENGINE=hymt3.
This is an adapter implementation, not a claim of film-grade quality.
"""
import os
import hmac
import threading
from contextlib import asynccontextmanager
from typing import Optional, Dict, List

import torch
from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field
from transformers import AutoTokenizer, AutoModelForSeq2SeqLM, AutoModelForCausalLM

ENGINE = os.getenv("LIVESUB_ENGINE", "madlad").strip().lower()
MODEL_ID = os.getenv(
    "LIVESUB_MODEL_ID",
    "google/madlad400-3b-mt" if ENGINE == "madlad" else "tencent/Hy-MT3-1.8B",
)
API_KEY = os.getenv("LIVESUB_API_KEY", "")
MAX_INPUT_CHARS = int(os.getenv("LIVESUB_MAX_INPUT_CHARS", "1200"))
MAX_NEW_TOKENS = int(os.getenv("LIVESUB_MAX_NEW_TOKENS", "160"))

LANGUAGE_NAMES = {
    "af":"Afrikaans","am":"Amharic","ar":"Arabic","az":"Azerbaijani","bn":"Bengali",
    "bg":"Bulgarian","my":"Burmese","ca":"Catalan","zh":"Chinese","hr":"Croatian",
    "cs":"Czech","da":"Danish","nl":"Dutch","en":"English","fi":"Finnish","fr":"French",
    "de":"German","el":"Greek","gu":"Gujarati","he":"Hebrew","hi":"Hindi","hu":"Hungarian",
    "id":"Indonesian","it":"Italian","ja":"Japanese","jv":"Javanese","kn":"Kannada",
    "kk":"Kazakh","km":"Khmer","ko":"Korean","lo":"Lao","lv":"Latvian","lt":"Lithuanian",
    "ms":"Malay","ml":"Malayalam","mr":"Marathi","ne":"Nepali","fa":"Persian","pl":"Polish",
    "pt":"Portuguese","pa":"Punjabi","ro":"Romanian","ru":"Russian","si":"Sinhala",
    "sk":"Slovak","sl":"Slovenian","es":"Spanish","su":"Sundanese","sw":"Swahili",
    "sv":"Swedish","tl":"Filipino","ta":"Tamil","te":"Telugu","th":"Thai","tr":"Turkish",
    "uk":"Ukrainian","ur":"Urdu","uz":"Uzbek","vi":"Vietnamese","cy":"Welsh","yo":"Yoruba",
    "zu":"Zulu","bo":"Tibetan","yue":"Cantonese","ug":"Uyghur","mn":"Mongolian",
    "ceb":"Cebuano","ky":"Kyrgyz","tk":"Turkmen","tg":"Tajik","tt":"Tatar","ba":"Bashkir",
    "ku":"Kurdish","ckb":"Central Kurdish","ps":"Pashto","ga":"Irish","gd":"Scottish Gaelic",
    "is":"Icelandic","nb":"Norwegian Bokmal","nn":"Norwegian Nynorsk","mg":"Malagasy",
    "ht":"Haitian Creole","et":"Estonian","eu":"Basque","gl":"Galician","lb":"Luxembourgish",
    "mt":"Maltese","eo":"Esperanto","sa":"Sanskrit","sq":"Albanian","yi":"Yiddish",
    "mk":"Macedonian","hy":"Armenian","be":"Belarusian","ka":"Georgian","sd":"Sindhi",
    "as":"Assamese","or":"Odia","sr":"Serbian",
}

tokenizer = None
model = None
device = "cpu"
inference_lock = threading.Lock()


class TranslateRequest(BaseModel):
    text: str = Field(min_length=1, max_length=MAX_INPUT_CHARS)
    target_language: str = Field(min_length=2, max_length=40)
    source_language: Optional[str] = None
    recent_context: List[str] = Field(default_factory=list, max_length=6)
    glossary: Dict[str, str] = Field(default_factory=dict, max_length=40)


def auth(value: Optional[str]) -> None:
    if not API_KEY:
        raise HTTPException(503, "LIVESUB_API_KEY is not configured")
    if not value or not hmac.compare_digest(value, API_KEY):
        raise HTTPException(401, "Invalid LiveSub server key")


def normalized_code(value: str) -> str:
    return (value or "").strip().replace("_", "-").lower().split("-", 1)[0]


def language_name(value: str) -> str:
    code = normalized_code(value)
    return LANGUAGE_NAMES.get(code, value or "unknown")


def build_hymt3_prompt(req: TranslateRequest) -> str:
    target = language_name(req.target_language)
    source = language_name(req.source_language or "")
    context = [str(x).strip()[:400] for x in req.recent_context[-6:] if str(x).strip()]
    glossary = [
        f"{str(k).strip()[:80]} => {str(v).strip()[:120]}"
        for k, v in list(req.glossary.items())[:40] if str(k).strip() and str(v).strip()
    ]
    parts = []
    if source != "unknown":
        parts.append(f"Source-language hint: {source}.")
    if context:
        parts.append("[Previous dialogue for context only]\n" + "\n".join(context))
    if glossary:
        parts.append("[Preferred terminology]\n" + "\n".join(glossary))
    parts.append(
        f"Translate the NEW SUBTITLE into natural, idiomatic {target}, suitable for a professionally "
        "localized film. Preserve meaning, names, numbers, negation, tense, relationships and emotional "
        "tone. Do not add or omit information. Keep it concise and readable. Return only the translation."
    )
    parts.append("[NEW SUBTITLE]\n" + req.text.strip())
    return "\n\n".join(parts)


@asynccontextmanager
async def lifespan(app):
    global tokenizer, model, device
    if ENGINE not in ("madlad", "hymt3"):
        raise RuntimeError("LIVESUB_ENGINE must be 'madlad' or 'hymt3'")
    device = "cuda" if torch.cuda.is_available() else "cpu"
    if ENGINE == "madlad":
        tokenizer = AutoTokenizer.from_pretrained(MODEL_ID)
        model = AutoModelForSeq2SeqLM.from_pretrained(
            MODEL_ID, torch_dtype=torch.float16 if device == "cuda" else torch.float32,
            device_map="auto",
        )
    else:
        tokenizer = AutoTokenizer.from_pretrained(MODEL_ID, trust_remote_code=True)
        model = AutoModelForCausalLM.from_pretrained(
            MODEL_ID, torch_dtype=torch.bfloat16 if device == "cuda" else torch.float32,
            device_map="auto", trust_remote_code=True,
        )
    model.eval()
    yield
    model = None
    tokenizer = None


app = FastAPI(title="LiveSub Experimental Multilingual Translation", version="3.0.0", lifespan=lifespan)


@app.get("/health")
def health(x_api_key: Optional[str] = Header(default=None)):
    auth(x_api_key)
    return {
        "status": "ok" if model is not None else "loading",
        "ready": model is not None,
        "service": "livesub-multilingual-translation",
        "engine": ENGINE,
        "model": MODEL_ID,
        "device": device,
        "context_support": ENGINE == "hymt3",
        "experimental": True,
    }


@app.post("/translate")
def translate(req: TranslateRequest, x_api_key: Optional[str] = Header(default=None)):
    auth(x_api_key)
    if model is None or tokenizer is None:
        raise HTTPException(503, "Translation model is not ready")
    target = normalized_code(req.target_language)
    if target not in LANGUAGE_NAMES:
        raise HTTPException(400, f"Unknown target language code: {req.target_language}")
    try:
        with inference_lock, torch.inference_mode():
            if ENGINE == "madlad":
                # MADLAD uses a target-language prefix such as <2si> or <2ta>.
                prompt = f"<2{target}> {req.text.strip()}"
                batch = tokenizer(prompt, return_tensors="pt")
                batch = {key: value.to(model.device) for key, value in batch.items()}
                output = model.generate(
                    **batch, max_new_tokens=MAX_NEW_TOKENS, num_beams=4, do_sample=False
                )
                translated = tokenizer.decode(output[0], skip_special_tokens=True).strip()
            else:
                messages = [{"role": "user", "content": build_hymt3_prompt(req)}]
                inputs = tokenizer.apply_chat_template(
                    messages, add_generation_prompt=True, return_dict=True, return_tensors="pt"
                ).to(model.device)
                output = model.generate(
                    **inputs, max_new_tokens=MAX_NEW_TOKENS, do_sample=False,
                    repetition_penalty=1.05,
                )
                generated = output[0][inputs["input_ids"].shape[-1]:]
                translated = tokenizer.decode(generated, skip_special_tokens=True).strip()
        if not translated:
            raise ValueError("Empty translation")
        return {
            "translated_text": translated,
            "model": MODEL_ID,
            "engine": ENGINE,
            "target_language": language_name(target),
            "context_used": bool(ENGINE == "hymt3" and (req.recent_context or req.glossary)),
            "experimental": True,
        }
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(502, "Translation failed: " + type(exc).__name__)
