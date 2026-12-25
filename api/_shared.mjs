import {timingSafeEqual} from "node:crypto";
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
  const supplied=req?.headers?.get?.("x-api-key")||"";
  if(!expected||!supplied) return false;
  const a=Buffer.from(expected), b=Buffer.from(supplied);
  return a.length===b.length && a.length>0 && timingSafeEqual(a,b);
}

function languageName(code) {
  const short=String(code||"").trim().toLowerCase().replaceAll("_","-").split("-",1)[0];
  return LANGUAGES[short]||short||"the detected source language";
}

export async function translate(input) {
  const key=String(process.env.GROQ_API_KEY||"").trim();
  if(!key) return json({detail:"Groq API key is not configured on the Vercel server",stage:"configuration"},503);
  const text=String(input?.text||"").trim();
  const targetCode=String(input?.target_language||"").trim();
  const sourceCode=String(input?.source_language||"").trim();
  if(!text||text.length>1800) return json({detail:"text must contain 1 to 1800 characters"},422);
  if(!targetCode||targetCode.length>32) return json({detail:"target_language is required"},422);

  const context=Array.isArray(input?.recent_context)
    ? input.recent_context.slice(-5).map(x=>String(x).slice(0,300)) : [];
  const glossary=input?.glossary && typeof input.glossary==="object" && !Array.isArray(input.glossary)
    ? Object.fromEntries(Object.entries(input.glossary).slice(0,35).map(([k,v])=>[String(k).slice(0,80),String(v).slice(0,120)]))
    : {};
  const sourceHint=sourceCode && sourceCode.toLowerCase()!=="auto"
    ? "Source language hint: "+languageName(sourceCode)+". Verify it from the dialogue."
    : "Identify the source language from the dialogue.";
  const system=[
    "You are an expert multilingual film subtitle translator and dialogue adapter.",
    "Translate each new subtitle into "+languageName(targetCode)+". "+sourceHint,
    "Preserve the complete meaning, intent, facts, names, numbers, tense, negation, relationships, politeness and emotional tone.",
    "Use natural spoken dialogue, not word-for-word translation. Adapt idioms naturally without changing their intent.",
    "Do not invent, summarize, censor, explain or omit information. Keep names and recurring terms consistent with context and glossary.",
    "Make the result concise and easy to read as a film subtitle. Preserve the original line breaks when useful.",
    "Recent dialogue is context only. Translate only the NEW SUBTITLE.",
    "Return only the translated subtitle, with no labels, quotation marks, markdown or commentary."
  ].join(" ");
  const prompt=[
    "RECENT SOURCE DIALOGUE (oldest to newest): "+JSON.stringify(context),
    "GLOSSARY: "+JSON.stringify(glossary),
    "NEW SUBTITLE: "+text
  ].join("\n");
  const model=String(process.env.GROQ_TRANSLATION_MODEL||"openai/gpt-oss-20b").trim();
  let response;
  try {
    response=await fetch("https://api.groq.com/openai/v1/chat/completions",{
      method:"POST",
      headers:{"content-type":"application/json","authorization":"Bearer "+key},
      body:JSON.stringify({
        model,
        messages:[{role:"system",content:system},{role:"user",content:prompt}],
        temperature:0.1,
        max_completion_tokens:256,
        stream:false
      }),
      signal:AbortSignal.timeout(22000)
    });
  } catch(error) {
    return json({detail:"Groq translation request timed out or could not connect",reason:error?.name==="TimeoutError"?"timeout":"connection_failed"},504);
  }
  const data=await response.json().catch(()=>({}));
  if(!response.ok) {
    const detail=response.status===429
      ? "Groq rate limit or free-tier quota reached. Try again later."
      : response.status===401 ? "Groq rejected the server API key."
      : "Groq translation request failed (HTTP "+response.status+").";
    return json({detail,upstream_status:response.status,stage:"translation"},response.status===429?429:502);
  }
  const translated=String(data?.choices?.[0]?.message?.content||"").trim();
  if(!translated) return json({detail:"Groq returned an empty translation"},502);
  return json({translated_text:translated,model,target_language:targetCode,context_used:context.length>0});
}
