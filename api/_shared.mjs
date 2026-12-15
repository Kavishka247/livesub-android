import { timingSafeEqual } from "node:crypto";

const LANGUAGES = {
  af:"Afrikaans", am:"Amharic", ar:"Arabic", az:"Azerbaijani", bn:"Bengali", bs:"Bosnian", bg:"Bulgarian",
  my:"Burmese", ca:"Catalan", zh:"Chinese", hr:"Croatian", cs:"Czech", da:"Danish", nl:"Dutch", en:"English",
  fi:"Finnish", fr:"French", de:"German", el:"Greek", gu:"Gujarati", he:"Hebrew", hi:"Hindi", hu:"Hungarian",
  id:"Indonesian", it:"Italian", ja:"Japanese", jv:"Javanese", kn:"Kannada", kk:"Kazakh", km:"Khmer",
  ko:"Korean", lo:"Lao", lv:"Latvian", lt:"Lithuanian", ms:"Malay", ml:"Malayalam", mr:"Marathi",
  ne:"Nepali", no:"Norwegian", fa:"Persian", pl:"Polish", pt:"Portuguese", pa:"Punjabi", ro:"Romanian",
  ru:"Russian", si:"Sinhala", sk:"Slovak", sl:"Slovenian", es:"Spanish", su:"Sundanese", sw:"Swahili",
  sv:"Swedish", tl:"Filipino", ta:"Tamil", te:"Telugu", th:"Thai", tr:"Turkish", uk:"Ukrainian",
  ur:"Urdu", uz:"Uzbek", vi:"Vietnamese", cy:"Welsh", yo:"Yoruba", zu:"Zulu"
};

export function json(data, status=200) {
  return new Response(JSON.stringify(data), {status, headers:{"content-type":"application/json; charset=utf-8","cache-control":"no-store"}});
}
export function authorized(req) {
  const expected=process.env.LIVESUB_API_KEY||"";
  const headers=req?.headers;
  const supplied=(typeof headers?.get==="function" ? headers.get("x-api-key") : (headers?.["x-api-key"]||headers?.["X-API-Key"]||headers?.["X-Api-Key"]))||"";
  if(!expected||!supplied) return false;
  const a=Buffer.from(expected), b=Buffer.from(supplied);
  return a.length===b.length && timingSafeEqual(a,b);
}
function languageName(code) {
  const short=String(code||"").trim().toLowerCase().replaceAll("_","-").split("-",1)[0];
  return LANGUAGES[short]||short||"the detected source language";
}
export async function translate(input) {
  const key=process.env.GEMINI_API_KEY||"";
  if(!key) return json({detail:"Gemini API key is not configured"},503);
  const text=String(input.text||"").trim();
  const targetCode=String(input.target_language||"").trim();
  const sourceCode=String(input.source_language||"").trim();
  if(!text||text.length>1800) return json({detail:"text must contain 1 to 1800 characters"},422);
  if(!targetCode||targetCode.length>32) return json({detail:"target_language is required"},422);
  const context=Array.isArray(input.recent_context)?input.recent_context.slice(-4).map(x=>String(x).slice(0,300)):[];
  const prompt="You are a professional real-time subtitle translator. Translate the NEW subtitle into "+languageName(targetCode)+". The source language is "+languageName(sourceCode)+" if known; otherwise detect it automatically. Preserve meaning, tone, names and punctuation. Use natural concise spoken language. Return only the translation.\nRecent context: "+JSON.stringify(context)+"\nGlossary: "+JSON.stringify(input.glossary||{})+"\nNEW SUBTITLE: "+text;
  const model=process.env.GEMINI_MODEL||"gemini-2.5-flash-lite";
  let response;
  try {
    response=await fetch("https://generativelanguage.googleapis.com/v1beta/models/"+model+":generateContent",{
      method:"POST",headers:{"content-type":"application/json","x-goog-api-key":key},
      body:JSON.stringify({contents:[{role:"user",parts:[{text:prompt}]}],generationConfig:{temperature:0.1,maxOutputTokens:256}}),
      signal:AbortSignal.timeout(16000)
    });
  } catch { return json({detail:"Gemini request timed out or could not connect"},504); }
  if(!response.ok) return json({detail:response.status===429?"Gemini free-tier quota/rate limit reached":"Gemini API rejected the key or request (HTTP "+response.status+")"},502);
  const data=await response.json().catch(()=>({}));
  const translated=(data?.candidates?.[0]?.content?.parts||[]).map(p=>p.text||"").join("").trim();
  if(!translated) return json({detail:"Gemini returned no translation"},502);
  return json({translated_text:translated,model,target_language:targetCode,context_used:context.length>0});
}
