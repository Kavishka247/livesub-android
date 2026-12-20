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
  const sourceHint=sourceCode && sourceCode.toLowerCase()!=="auto"
    ? "The source-language hint is "+languageName(sourceCode)+"; verify it from the text and do not blindly trust a wrong hint."
    : "Identify the source language from the supplied dialogue.";
  const glossary=input.glossary && typeof input.glossary==="object" && !Array.isArray(input.glossary)
    ? Object.fromEntries(Object.entries(input.glossary).slice(0,40).map(([k,v])=>[String(k).slice(0,80),String(v).slice(0,120)]))
    : {};
  const prompt=[
    "ROLE: Senior native-language film subtitle adapter and dialogue editor.",
    "Translate only the NEW SUBTITLE into "+languageName(targetCode)+". "+sourceHint,
    "Write idiomatic, natural spoken dialogue that sounds authored by a skilled native speaker, not word-for-word translated. Preserve the complete meaning, intent, facts, names, numbers, tense, negation, point of view, relationships, politeness level and emotional tone.",
    "Adapt idioms and humor naturally without changing their intent. Keep terminology and character names consistent with the recent context and glossary. Do not invent, explain, censor, embellish, summarize or omit meaningful content.",
    "Make the subtitle concise and easy to read at a glance. Keep natural target-language punctuation and orthography. Use at most two balanced lines when a line break is needed; do not force English character limits onto CJK or other writing systems.",
    "Return only the final translated subtitle text. No labels, quotation marks, markdown, alternatives or commentary.",
    "RECENT DIALOGUE CONTEXT (oldest to newest): "+JSON.stringify(context),
    "GLOSSARY: "+JSON.stringify(glossary),
    "NEW SUBTITLE: "+text
  ].join("\\n");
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
