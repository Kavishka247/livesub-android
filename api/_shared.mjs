import { timingSafeEqual } from "node:crypto";

const LANGUAGES = {
  af:"Afrikaans", am:"Amharic", ar:"Arabic", az:"Azerbaijani", bn:"Bengali", bs:"Bosnian", bg:"Bulgarian",
  my:"Burmese", ca:"Catalan", zh:"Chinese", hr:"Croatian", cs:"Czech", da:"Danish", nl:"Dutch", en:"English",
  fi:"Finnish", fr:"French", de:"German", el:"Greek", gu:"Gujarati", he:"Hebrew", hi:"Hindi", hu:"Hungarian",
  id:"Indonesian", it:"Italian", ja:"Japanese", jv:"Javanese", kn:"Kannada", kk:"Kazakh", km:"Khmer",
  ko:"Korean", lo:"Lao", lv:"Latvian", ms:"Malay", ml:"Malayalam", mr:"Marathi", ne:"Nepali", no:"Norwegian",
  fa:"Persian", pl:"Polish", pt:"Portuguese", pa:"Punjabi", ro:"Romanian", ru:"Russian", si:"Sinhala",
  sk:"Slovak", sl:"Slovenian", es:"Spanish", su:"Sundanese", sw:"Swahili", sv:"Swedish", tl:"Filipino",
  ta:"Tamil", te:"Telugu", th:"Thai", tr:"Turkish", uk:"Ukrainian", ur:"Urdu", uz:"Uzbek", vi:"Vietnamese",
  cy:"Welsh", yo:"Yoruba", zu:"Zulu",
  ast:"Asturian", ba:"Bashkir", be:"Belarusian", br:"Breton", ceb:"Cebuano",
  et:"Estonian", ff:"Fulah", fy:"Western Frisian", ga:"Irish", gd:"Scottish Gaelic",
  gl:"Galician", ha:"Hausa", hy:"Armenian", ig:"Igbo", ilo:"Ilocano", is:"Icelandic",
  ka:"Georgian", lb:"Luxembourgish", lg:"Luganda", ln:"Lingala", mg:"Malagasy",
  mk:"Macedonian", mn:"Mongolian", ns:"Northern Sotho", oc:"Occitan", ps:"Pashto",
  sd:"Sindhi", sq:"Albanian", ss:"Swati", tn:"Tswana", wo:"Wolof", xh:"Xhosa",
  yi:"Yiddish"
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
export function languageName(code) {
  const short=String(code||"").trim().toLowerCase().replaceAll("_","-").split("-",1)[0];
  return LANGUAGES[short]||short||"the detected source language";
}
export async function vaayaChat(input) {
  const key=String(process.env.VAAYA_API_KEY||"").trim();
  if(!key) return {ok:false,status:503,data:{detail:"VAAYA_API_KEY is not configured in Vercel"}};
  const text=String(input.text||"").trim();
  const target=String(input.target_language||"").trim();
  if(!text||text.length>1800) return {ok:false,status:422,data:{detail:"text must contain 1 to 1800 characters"}};
  if(!target) return {ok:false,status:422,data:{detail:"target_language is required"}};
  const context=Array.isArray(input.recent_context)?input.recent_context.slice(-6).map(x=>String(x).slice(0,300)):[];
  const glossary=input.glossary&&typeof input.glossary==="object"&&!Array.isArray(input.glossary)
    ? Object.fromEntries(Object.entries(input.glossary).slice(0,30).map(([k,v])=>[String(k).slice(0,80),String(v).slice(0,120)])) : {};
  const prompt=[
    "You are an expert native-language film subtitle translator.",
    "Translate the NEW DIALOGUE into "+languageName(target)+". The detected source language is "+languageName(input.source_language)+".",
    "Translate only NEW DIALOGUE. RECENT CONTEXT is reference material, not text to translate again.",
    "Preserve complete meaning, intent, names, facts, tense, negation, relationships, slang, emotion, register and speaker tone. Adapt idioms naturally without changing intent.",
    "Do not invent, omit, summarize, explain or censor dialogue. Keep questions, interruptions, hesitation and emphasis when meaningful.",
    "Use natural spoken language that a native speaker would expect in a professionally localized film subtitle.",
    "Keep recurring character names, forms of address and terminology consistent with recent dialogue and glossary.",
    "Use concise subtitle phrasing. Prefer one or two short lines; preserve sentence boundaries and meaningful punctuation. Do not add speaker labels unless spoken.",
    "Return only the translated subtitle, with no labels, notes or commentary.",
    "RECENT CONTEXT: "+JSON.stringify(context),
    "GLOSSARY: "+JSON.stringify(glossary),
    "NEW DIALOGUE: "+text
  ].join("\n");
  let response;
  try {
    response=await fetch("https://vaaya.ai/api/llm/v1/chat/completions",{
      method:"POST",
      headers:{"content-type":"application/json","authorization":"Bearer "+key},
      body:JSON.stringify({
        model:process.env.VAAYA_TRANSLATION_MODEL||"google/gemma-4-26b-a4b-it:free",
        messages:[{role:"user",content:prompt}],
        temperature:0.1,
        max_tokens:384
      }),
      signal:AbortSignal.timeout(Math.max(5000, Math.min(40000, Number(input.timeout_ms)||25000)))
    });
  } catch(error) {
    return {ok:false,status:504,data:{detail:error?.name==="TimeoutError"?"Vaaya translation timed out":"Could not connect to Vaaya translation API"}};
  }
  const data=await response.json().catch(()=>({}));
  if(!response.ok) return {ok:false,status:response.status,data:{detail:data?.error?.message||data?.detail||"Vaaya translation API rejected the request"}};
  const translated=String(data?.choices?.[0]?.message?.content||"").trim();
  if(!translated) return {ok:false,status:502,data:{detail:"Vaaya returned an empty translation"}};
  return {ok:true,status:200,data:{translated_text:translated,model:data?.model||process.env.VAAYA_TRANSLATION_MODEL||"google/gemma-4-26b-a4b-it:free",target_language:target,context_used:context.length>0}};
}
export async function translate(input) {
  const result=await vaayaChat(input);
  return json(result.data,result.status);
}
