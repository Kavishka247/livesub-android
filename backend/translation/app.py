import os, hmac, threading
from contextlib import asynccontextmanager
from typing import Optional, Dict, List

import torch
from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field
from transformers import AutoModelForCausalLM, AutoTokenizer

MODEL_ID = os.getenv("LIVESUB_MODEL_ID", "tencent/Hy-MT3-1.8B")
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
    "ms":"Malay","ml":"Malayalam","mr":"Marathi","ne":"Nepali","no":"Norwegian",
    "fa":"Persian","pl":"Polish","pt":"Portuguese","pa":"Punjabi","ro":"Romanian",
    "ru":"Russian","si":"Sinhala","sk":"Slovak","sl":"Slovenian","es":"Spanish",
    "su":"Sundanese","sw":"Swahili","sv":"Swedish","tl":"Filipino","ta":"Tamil",
    "te":"Telugu","th":"Thai","tr":"Turkish","uk":"Ukrainian","ur":"Urdu",
    "uz":"Uzbek","vi":"Vietnamese","cy":"Welsh","yo":"Yoruba","zu":"Zulu",
    "bo":"Tibetan","yue":"Cantonese","ug":"Uyghur","mn":"Mongolian",
    "ceb":"Cebuano","war":"Waray","ky":"Kyrgyz","tk":"Turkmen","tg":"Tajik",
    "tt":"Tatar","ba":"Bashkir","ku":"Kurdish","ckb":"Central Kurdish",
    "ps":"Pashto","ga":"Irish","gd":"Scottish Gaelic","is":"Icelandic",
    "nb":"Norwegian Bokmal","nn":"Norwegian Nynorsk","mg":"Malagasy",
    "ht":"Haitian Creole","et":"Estonian","eu":"Basque","gl":"Galician",
    "lb":"Luxembourgish","mt":"Maltese","eo":"Esperanto","sa":"Sanskrit",
    "sq":"Albanian","yi":"Yiddish","mk":"Macedonian","hy":"Armenian",
    "be":"Belarusian","ka":"Georgian","ceb":"Cebuano","sd":"Sindhi",
    "as":"Assamese","or":"Odia","sr":"Serbian","hr":"Croatian","sl":"Slovenian",
    "sk":"Slovak","ro":"Romanian","hu":"Hungarian","bg":"Bulgarian",
    "kk-Cyrl":"Kazakh (Cyrillic)","mn-Cyrl":"Mongolian (Cyrillic)",
    "zh-Hant":"Traditional Chinese"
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

def auth(value):
    if not API_KEY:
        raise HTTPException(503, "LIVESUB_API_KEY is not configured")
    if not value or not hmac.compare_digest(value, API_KEY):
        raise HTTPException(401, "Invalid LiveSub server key")

def language_name(value: str) -> str:
    raw = (value or "").strip()
    code = raw.replace("_", "-").lower()
    if code in LANGUAGE_NAMES:
        return LANGUAGE_NAMES[code]
    short = code.split("-", 1)[0]
    return LANGUAGE_NAMES.get(short, raw)

def build_translation_prompt(req: TranslateRequest) -> str:
    target = language_name(req.target_language)
    source = language_name(req.source_language or "")
    context = [str(item).strip()[:400] for item in req.recent_context[-6:] if str(item).strip()]
    glossary = []
    for key, value in list(req.glossary.items())[:40]:
        key, value = str(key).strip()[:80], str(value).strip()[:120]
        if key and value:
            glossary.append(f"{key} => {value}")
    sections = []
    if source:
        sections.append(f"Source-language hint: {source}. Verify from the dialogue; do not blindly trust a wrong hint.")
    if context:
        sections.append("[Previous dialogue - context only; do not translate again]\n" + "\n".join(context))
    if glossary:
        sections.append("[Preferred terminology]\n" + "\n".join(glossary))
    sections.append(
        "[Translation instructions]\n"
        f"Translate the NEW SUBTITLE into {target}. Write natural, idiomatic dialogue suitable for a professionally "
        "localized film. Preserve the complete meaning, intent, facts, names, numbers, negation, tense, relationships "
        "and emotional tone. Adapt idioms naturally without inventing or omitting information. Keep character names "
        "and recurring terms consistent with the context and glossary. Keep the subtitle concise and easy to read. "
        "Return only the translated subtitle, with no explanation or label."
    )
    sections.append("[NEW SUBTITLE]\n" + req.text.strip())
    return "\n\n".join(sections)

@asynccontextmanager
async def lifespan(app):
    global tokenizer, model, device
    device = "cuda" if torch.cuda.is_available() else "cpu"
    try:
        tokenizer = AutoTokenizer.from_pretrained(MODEL_ID, trust_remote_code=True)
        model = AutoModelForCausalLM.from_pretrained(
            MODEL_ID,
            dtype=torch.bfloat16,
            device_map="auto",
            trust_remote_code=True,
        )
        model.eval()
    except Exception:
        tokenizer = None
        model = None
        raise
    yield
    model = None
    tokenizer = None

app = FastAPI(title="LiveSub Hy-MT3 Translation", version="2.0.0", lifespan=lifespan)

@app.get("/health")
def health(x_api_key: Optional[str] = Header(default=None)):
    auth(x_api_key)
    return {
        "status": "ok" if model is not None else "loading",
        "ready": model is not None,
        "service": "hymt3-translation",
        "model": MODEL_ID,
        "device": device,
        "context_support": True,
    }

@app.post("/translate")
def translate(req: TranslateRequest, x_api_key: Optional[str] = Header(default=None)):
    auth(x_api_key)
    if model is None or tokenizer is None:
        raise HTTPException(503, "Hy-MT3 model is not ready")
    try:
        prompt = build_translation_prompt(req)
        messages = [{"role": "user", "content": prompt}]
        with inference_lock, torch.inference_mode():
            inputs = tokenizer.apply_chat_template(
                messages,
                add_generation_prompt=True,
                return_dict=True,
                return_tensors="pt",
            ).to(model.device)
            outputs = model.generate(
                **inputs,
                max_new_tokens=MAX_NEW_TOKENS,
                temperature=0.7,
                top_p=0.6,
                top_k=20,
                repetition_penalty=1.05,
                do_sample=True,
            )
            generated = outputs[0][inputs["input_ids"].shape[-1]:]
            translated = tokenizer.decode(generated, skip_special_tokens=True).strip()
        if not translated:
            raise ValueError("Empty translation")
        return {
            "translated_text": translated,
            "model": MODEL_ID,
            "target_language": language_name(req.target_language),
            "context_used": bool(req.recent_context or req.glossary),
            "translation_engine": "Tencent Hy-MT3",
        }
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(502, "Hy-MT3 translation failed: " + type(exc).__name__)
