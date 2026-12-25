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
    "Translate the dialogue below into natural, accurate "+languageName(target)+".",
    "The speech recognizer detected the source language as "+languageName(input.source_language)+". If the transcript contains mixed-language speech, preserve the meaning of every part.",
    "",
    "TRANSLATION RULES:",
    "1. Translate the full dialogue faithfully. Never summarize, shorten by removing meaning, skip clauses, or add information.",
    "2. Preserve who did what to whom, names, relationships, numbers, dates, tense, questions, commands, negation, uncertainty and cause-and-effect.",
    "3. Do not reverse positive and negative meaning. Pay special attention to words such as not, never, nobody, can, cannot, must and might.",
    "4. Use natural spoken "+languageName(target)+" suitable for a professionally localized film subtitle, not a word-for-word machine translation.",
    "5. Preserve emotion, politeness, sarcasm, slang and intensity without exaggerating or sanitizing them.",
    "6. Keep character names and recurring terms consistent with the dialogue context. Do not translate proper names unless they have a conventional localized form.",
    "7. Context is only for understanding references and continuity. Translate only the NEW DIALOGUE, never repeat or translate the context.",
    "8. Keep the output concise enough for subtitles but do not omit meaning. Use at most two lines when practical; use a line break only at a natural phrase boundary.",
    "9. Treat this as real film dialogue: preserve intent, subtext, humor, sarcasm, tension, intimacy, anger and emotional intensity without adding dramatic meaning.",
    "10. Translate idioms, phrasal verbs, jokes and cultural expressions by meaning in the target language; do not translate them literally when that would sound unnatural.",
    "11. Preserve incomplete sentences, interruptions, repeated words and conversational fragments when they carry meaning. Do not silently complete a speaker's unfinished thought.",
    "12. If the transcript appears acoustically uncertain or grammatically broken, use context conservatively. Do not guess names, plot facts or words that are not supported by the transcript.",
    "13. Output in the normal writing system of the requested target language. Do not leave ordinary dialogue in English, transliterate unnecessarily, or mix languages unless the speaker actually code-switches.",
    "14. Keep each new cue independent and faithful. Do not merge it with previous dialogue or invent speaker labels, sound effects or explanations.",
    "15. Before responding, silently check that negation, subject/object, tense, names, numbers and every meaningful clause are preserved.",
    "",
    "RECENT DIALOGUE CONTEXT (oldest first):",
    JSON.stringify(context),
    "",
    "GLOSSARY:",
    JSON.stringify(glossary),
    "",
    "NEW DIALOGUE TO TRANSLATE:",
    text,
    "",
    "Return only the translated subtitle. No preface, quotation marks, language labels, notes or explanations."
  ].join("\n");
  let response;
  try {
    response=await fetch("https://vaaya.ai/api/llm/v1/chat/completions",{
      method:"POST",
      headers:{"content-type":"application/json","authorization":"Bearer "+key},
      body:JSON.stringify({
        model:process.env.VAAYA_TRANSLATION_MODEL||"google/gemma-4-26b-a4b-it:free",
        messages:[{role:"system",content:"You are a professional human-level film subtitle translator. Follow the user translation task exactly; never describe your process."},{role:"user",content:prompt}],
        temperature:0,
        max_tokens:512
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
