import os, re, hmac, threading
from contextlib import asynccontextmanager
from typing import Optional, Dict, List
import torch
from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field
from transformers import AutoModelForSeq2SeqLM, AutoTokenizer

MODEL_ID=os.getenv("LIVESUB_MODEL_ID","google/madlad400-3b-mt")
API_KEY=os.getenv("LIVESUB_API_KEY","")
MAX_INPUT_CHARS=int(os.getenv("LIVESUB_MAX_INPUT_CHARS","1200"))
tokenizer=None; model=None; lock=threading.Lock(); device="cuda" if torch.cuda.is_available() else "cpu"

class TranslateRequest(BaseModel):
    text:str=Field(min_length=1,max_length=MAX_INPUT_CHARS)
    target_language:str=Field(min_length=2,max_length=32)
    source_language:Optional[str]=None
    recent_context:List[str]=Field(default_factory=list,max_length=6)
    glossary:Dict[str,str]=Field(default_factory=dict,max_length=40)

def auth(value):
    if not API_KEY: raise HTTPException(503,"LIVESUB_API_KEY is not configured")
    if not value or not hmac.compare_digest(value,API_KEY): raise HTTPException(401,"Invalid LiveSub server key")

@asynccontextmanager
async def lifespan(app):
    global tokenizer,model,device
    device="cuda" if torch.cuda.is_available() else "cpu"
    tokenizer=AutoTokenizer.from_pretrained(MODEL_ID)
    model=AutoModelForSeq2SeqLM.from_pretrained(MODEL_ID,torch_dtype=torch.float16 if device=="cuda" else torch.float32,low_cpu_mem_usage=True).to(device)
    model.eval()
    yield
    model=None; tokenizer=None

app=FastAPI(title="LiveSub MADLAD Translation",version="1.0.0",lifespan=lifespan)

@app.get("/health")
def health(x_api_key:Optional[str]=Header(default=None)):
    auth(x_api_key)
    return {"status":"ok" if model is not None else "loading","ready":model is not None,"service":"madlad-translation","model":MODEL_ID,"device":device}

@app.post("/translate")
def translate(req:TranslateRequest,x_api_key:Optional[str]=Header(default=None)):
    auth(x_api_key)
    if model is None or tokenizer is None: raise HTTPException(503,"MADLAD model is loading")
    target=req.target_language.strip().lower().replace("_","-").split("-",1)[0]
    if not re.fullmatch(r"[a-z]{2,3}",target): raise HTTPException(422,"target_language must be a short language code")
    cue=" ".join(req.text.split())
    try:
        with lock,torch.inference_mode():
            inputs=tokenizer(f"<2{target}> {cue}",return_tensors="pt",truncation=True,max_length=int(os.getenv("LIVESUB_MAX_SOURCE_TOKENS","384")))
            inputs={k:v.to(device) for k,v in inputs.items()}
            out=model.generate(**inputs,max_new_tokens=int(os.getenv("LIVESUB_MAX_NEW_TOKENS","256")),num_beams=1,do_sample=False)
            translated=tokenizer.decode(out[0],skip_special_tokens=True).strip()
        if not translated: raise ValueError("Empty translation")
        return {"translated_text":translated,"model":MODEL_ID,"target_language":target,"context_used":False}
    except Exception as exc: raise HTTPException(502,"MADLAD translation failed: "+type(exc).__name__)
