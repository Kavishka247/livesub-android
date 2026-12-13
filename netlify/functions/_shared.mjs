import { timingSafeEqual } from "node:crypto";

const LANGUAGES = {
  af:"Afrikaans", am:"Amharic", ar:"Arabic", az:"Azerbaijani", bn:"Bengali",
  bs:"Bosnian", bg:"Bulgarian", my:"Burmese", ca:"Catalan", zh:"Chinese",
  hr:"Croatian", cs:"Czech", da:"Danish", nl:"Dutch", en:"English",
  fi:"Finnish", fr:"French", de:"German", el:"Greek", gu:"Gujarati",
  he:"Hebrew", hi:"Hindi", hu:"Hungarian", id:"Indonesian", it:"Italian",
  ja:"Japanese", jv:"Javanese", kn:"Kannada", kk:"Kazakh", km:"Khmer",
  ko:"Korean", lo:"Lao", lv:"Latvian", lt:"Lithuanian", ms:"Malay",
  ml:"Malayalam", mr:"Marathi", ne:"Nepali", no:"Norwegian", fa:"Persian",
  pl:"Polish", pt:"Portuguese", pa:"Punjabi", ro:"Romanian", ru:"Russian",
  si:"Sinhala", sk:"Slovak", sl:"Slovenian", es:"Spanish", su:"Sundanese",
  sw:"Swahili", sv:"Swedish", tl:"Filipino", ta:"Tamil", te:"Telugu",
  th:"Thai", tr:"Turkish", uk:"Ukrainian", ur:"Urdu", uz:"Uzbek",
  vi:"Vietnamese", cy:"Welsh", yo:"Yoruba", zu:"Zulu", am:"Amharic"
};

export function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" }
  });
}

export function authorized(request) {
  const expected = process.env.LIVESUB_API_KEY || "";
  const supplied = request.headers.get("x-api-key") || "";
  if (!expected || !supplied) return false;
  const a = Buffer.from(expected);
  const b = Buffer.from(supplied);
  return a.length === b.length && timingSafeEqual(a, b);
}

export function languageName(code) {
  const short = String(code || "").trim().toLowerCase().replaceAll("_", "-").split("-", 1)[0];
  return LANGUAGES[short] || short || "the detected source language";
}

export async function translateWithGemini(input) {
  const apiKey = process.env.GEMINI_API_KEY || "";
  if (!apiKey) return json({ detail: "Gemini API key is not configured in Netlify environment variables" }, 503);

  const text = String(input.text || "").trim();
  const targetCode = String(input.target_language || "").trim();
  const sourceCode = String(input.source_language || "").trim();
  if (!text || text.length > 1800) return json({ detail: "text must contain 1 to 1800 characters" }, 422);
  if (!targetCode || targetCode.length > 32) return json({ detail: "target_language is required" }, 422);

  const context = Array.isArray(input.recent_context)
    ? input.recent_context.slice(-4).map(x => String(x).slice(0, 300))
    : [];
  const glossary = input.glossary && typeof input.glossary === "object" ? input.glossary : {};
  const target = languageName(targetCode);
  const source = languageName(sourceCode);
  const prompt =
    "You are a professional real-time subtitle translator. Translate the NEW subtitle below " +
    "into " + target + ". The spoken source language is " + source +
    " if known; otherwise detect it automatically. Preserve meaning, tone, names and punctuation. " +
    "Use natural, concise spoken language. Do not explain, add notes, or repeat the source. Return only the translation.\n" +
    "Recent dialogue context (for meaning only): " + JSON.stringify(context) + "\n" +
    "Glossary: " + JSON.stringify(glossary) + "\n" +
    "NEW SUBTITLE: " + text;

  const model = process.env.GEMINI_MODEL || "gemini-2.5-flash-lite";
  let response;
  try {
    response = await fetch(
      "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent",
      {
        method: "POST",
        headers: { "content-type": "application/json", "x-goog-api-key": apiKey },
        body: JSON.stringify({
          contents: [{ role: "user", parts: [{ text: prompt }] }],
          generationConfig: { temperature: 0.1, maxOutputTokens: 256 }
        }),
        signal: AbortSignal.timeout(16000)
      }
    );
  } catch {
    return json({ detail: "Gemini request timed out or could not connect. Try again." }, 504);
  }

  if (!response.ok) {
    if (response.status === 429) return json({ detail: "Gemini free-tier quota or rate limit reached. Try again later." }, 429);
    return json({ detail: "Gemini API rejected the request or key (HTTP " + response.status + "). Check server settings." }, 502);
  }

  const data = await response.json().catch(() => ({}));
  const translated = (data?.candidates?.[0]?.content?.parts || [])
    .map(part => part.text || "").join("").trim();
  if (!translated) return json({ detail: "Gemini returned no translation text" }, 502);

  return json({
    translated_text: translated,
    model,
    target_language: targetCode,
    context_used: context.length > 0
  });
}
