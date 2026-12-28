import os, base64, io, wave, hmac
from contextlib import asynccontextmanager
from typing import Optional
from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field
from faster_whisper import WhisperModel

MODEL_ID=os.getenv("LIVESUB_ASR_MODEL","large-v3-turbo")
ASR_DEVICE=os.getenv("LIVESUB_ASR_DEVICE","auto")
ASR_COMPUTE_TYPE=os.getenv("LIVESUB_ASR_COMPUTE_TYPE","default")
API_KEY=os.getenv("LIVESUB_API_KEY","")
model=None

class TranscribeRequest(BaseModel):
    audio_base64: str = Field(min_length=1,max_length=1200000)
    source_language: Optional[str] = "auto"
    recent_context: list[str] = Field(default_factory=list, max_length=6)

def auth(value):
    if not API_KEY: raise HTTPException(503,"LIVESUB_API_KEY is not configured")
    if not value or not hmac.compare_digest(value,API_KEY): raise HTTPException(401,"Invalid LiveSub server key")

@asynccontextmanager
async def lifespan(app):
    global model
    model=WhisperModel(MODEL_ID,device=ASR_DEVICE,compute_type=ASR_COMPUTE_TYPE,cpu_threads=max(1,int(os.getenv("LIVESUB_ASR_CPU_THREADS","2"))))
    yield
    model=None

app=FastAPI(title="LiveSub Whisper ASR",version="1.0.0",lifespan=lifespan)

@app.get("/health")
def health(x_api_key: Optional[str]=Header(default=None)):
    auth(x_api_key)
    return {"status":"ok" if model else "loading","ready":model is not None,"service":"whisper-asr","model":MODEL_ID}

@app.post("/transcribe")
def transcribe(req:TranscribeRequest,x_api_key:Optional[str]=Header(default=None)):
    auth(x_api_key)
    if model is None: raise HTTPException(503,"Whisper model is loading")
    try: pcm=base64.b64decode(req.audio_base64,validate=True)
    except Exception: raise HTTPException(400,"audio_base64 is invalid")
    if len(pcm)<16000 or len(pcm)>900000 or len(pcm)%2: raise HTTPException(422,"Expected 0.5 to 28 seconds of 16 kHz mono PCM16")
    buf=io.BytesIO()
    with wave.open(buf,"wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000); w.writeframes(pcm)
    buf.seek(0)
    lang=(req.source_language or "auto").strip().lower().split("-",1)[0]
    if lang in ("","auto","und"): lang=None
    try:
        context = [str(item).strip()[:180] for item in req.recent_context[-3:] if str(item).strip()]
        # Use source-language dialogue only; translated subtitles can bias Whisper
        # toward recognizing the target language instead of the spoken language.
        source_context = []
        for item in context:
            source_line = next((line for line in item.splitlines() if line.lstrip().lower().startswith("source:")), item)
            source_context.append(source_line.split(":", 1)[-1].strip() if source_line else "")
        options = {"language": lang, "beam_size": 5, "vad_filter": True, "condition_on_previous_text": False}
        if source_context:
            options["initial_prompt"] = "Recent source dialogue (reference only): " + " ".join(source_context)
        segments,info=model.transcribe(buf,**options)
        transcript=" ".join(s.text.strip() for s in segments).strip()
        return {"recognized_text":transcript,"transcript":transcript,"source_language":(info.language or "und").lower(),"speech_detected":bool(transcript),"model":MODEL_ID,"asr_device":ASR_DEVICE,"asr_compute_type":ASR_COMPUTE_TYPE}
    except Exception as exc: raise HTTPException(502,"Whisper transcription failed: "+type(exc).__name__)
