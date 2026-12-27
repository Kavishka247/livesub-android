export interface Env {
  AI: Ai;
  LIVESUB_API_KEY: string;
}

type AudioRequest = {
  audio_base64?: string;
  target_language?: string;
  source_language?: string;
  recent_context?: string[];
};

type TranslateRequest = {
  text?: string;
  source_language?: string;
  target_language?: string;
  recent_context?: string[];
  glossary?: Record<string, string>;
};

type WhisperResult = {
  text?: string;
  vtt?: string;
  language?: string;
  detected_language?: string;
  transcription_info?: { language?: string; language_code?: string };
};

const TRANSLATION_MODEL = "@cf/meta/m2m100-1.2b";
const ASR_MODEL = "@cf/openai/whisper-large-v3-turbo";
const MAX_TEXT = 1200;
const MAX_AUDIO_BASE64 = 1_250_000;

// M2M100 accepts language names in the Workers AI API examples.
// Codes not listed here are rejected instead of silently translating incorrectly.
const LANGUAGES: Record<string, string> = {
  af:"afrikaans", am:"amharic", ar:"arabic", az:"azerbaijani", bn:"bengali",
  bg:"bulgarian", ca:"catalan", ceb:"cebuano", zh:"chinese", hr:"croatian",
  cs:"czech", da:"danish", nl:"dutch", en:"english", et:"estonian",
  fi:"finnish", fr:"french", gl:"galician", ka:"georgian", de:"german",
  el:"greek", gu:"gujarati", ha:"hausa", he:"hebrew", hi:"hindi",
  hu:"hungarian", is:"icelandic", id:"indonesian", ga:"irish", it:"italian",
  ja:"japanese", jv:"javanese", kn:"kannada", kk:"kazakh", ko:"korean",
  lo:"lao", lv:"latvian", lt:"lithuanian", lb:"luxembourgish", mk:"macedonian",
  mg:"malagasy", ms:"malay", ml:"malayalam", mr:"marathi", mn:"mongolian",
  mi:"maori", my:"burmese", ne:"nepali", no:"norwegian", or:"oriya",
  pa:"punjabi", fa:"persian", pl:"polish", pt:"portuguese", ro:"romanian",
  ru:"russian", gd:"scottish_gaelic", sr:"serbian", sd:"sindhi", si:"sinhala",
  sk:"slovak", sl:"slovenian", so:"somali", es:"spanish", su:"sundanese",
  sw:"swahili", sv:"swedish", tl:"tagalog", ta:"tamil", th:"thai",
  tr:"turkish", uk:"ukrainian", ur:"urdu", uz:"uzbek", vi:"vietnamese",
  cy:"welsh", yi:"yiddish"
};

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
}

function authorized(request: Request, env: Env): boolean {
  const supplied = (request.headers.get("X-API-Key") || "").trim();
  const expected = (env.LIVESUB_API_KEY || "").trim();
  return !!expected && !!supplied && supplied === expected;
}

function code(value: string | undefined): string {
  return (value || "").trim().toLowerCase().replaceAll("_", "-").split("-")[0];
}

function languageName(value: string | undefined): string | null {
  const normalized = code(value);
  return LANGUAGES[normalized] || null;
}

function pcmBase64ToWavBase64(encoded: string): string {
  const raw = atob(encoded);
  if (raw.length < 16_000 || raw.length > 900_000 || raw.length % 2 !== 0) {
    throw new Error("Audio must be 0.5 to 28 seconds of 16 kHz mono PCM");
  }
  const wav = new Uint8Array(44 + raw.length);
  const view = new DataView(wav.buffer);
  const write = (value: string, offset: number) => {
    for (let i = 0; i < value.length; i++) wav[offset + i] = value.charCodeAt(i);
  };
  write("RIFF", 0);
  view.setUint32(4, 36 + raw.length, true);
  write("WAVE", 8);
  write("fmt ", 12);
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true);
  view.setUint16(22, 1, true);
  view.setUint32(24, 16000, true);
  view.setUint32(28, 32000, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  write("data", 36);
  view.setUint32(40, raw.length, true);
  for (let i = 0; i < raw.length; i++) wav[44 + i] = raw.charCodeAt(i);
  let binary = "";
  const step = 0x8000;
  for (let i = 0; i < wav.length; i += step) {
    binary += String.fromCharCode(...wav.subarray(i, Math.min(i + step, wav.length)));
  }
  return btoa(binary);
}

async function transcribeAudio(env: Env, encoded: string, requestedSource: string, context: string[]) {
  if (!encoded || encoded.length > MAX_AUDIO_BASE64) {
    throw new Error("Audio chunk is missing or too large");
  }
  const audio = pcmBase64ToWavBase64(encoded);
  const options: Record<string, unknown> = {
    audio,
    task: "transcribe",
    vad_filter: true,
    beam_size: 5,
    condition_on_previous_text: true,
  };
  const source = code(requestedSource);
  if (source && source !== "auto" && source !== "und") options.language = source;
  if (context.length) options.initial_prompt = context.join(" ").slice(-400);
  const result = await env.AI.run(ASR_MODEL, options) as WhisperResult;
  const detected = code(
    result?.language ||
    result?.detected_language ||
    result?.transcription_info?.language_code ||
    result?.transcription_info?.language
  );
  const transcript = (result?.text || "").trim();
  return { transcript, detected, vtt: result?.vtt || "" };
}

async function translateText(env: Env, text: string, sourceCode: string, targetCode: string) {
  const source = languageName(sourceCode);
  const target = languageName(targetCode);
  if (!source || !target) {
    throw new Error("This source or target language is not supported by the configured M2M100 language map.");
  }
  const result = await env.AI.run(TRANSLATION_MODEL, {
    text,
    source_lang: source,
    target_lang: target,
  }) as { translated_text?: string };
  const translated = (result?.translated_text || "").trim();
  if (!translated) throw new Error("Translation model returned an empty result");
  return translated;
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: {
          "access-control-allow-methods": "GET, POST, OPTIONS",
          "access-control-allow-headers": "Content-Type, X-API-Key",
          "access-control-allow-origin": "*",
        },
      });
    }

    if (url.pathname === "/health" && request.method === "GET") {
      if (!authorized(request, env)) return json({ detail: "Invalid API key. The app key must match the server's LIVESUB_API_KEY secret." }, 401);
      return json({
        status: "ok",
        ready: true,
        client_key_valid: true,
        asr_model: ASR_MODEL,
        translation_model: TRANSLATION_MODEL,
        device: "cloudflare-workers-ai",
        translation_mode: "audio_transcribe_then_translate",
      });
    }

    if (!authorized(request, env)) {
      return json({ detail: "Invalid API key. Set the same LIVESUB_API_KEY in Cloudflare and LiveSub." }, 401);
    }

    if (url.pathname === "/audio-translate" && request.method === "POST") {
      let input: AudioRequest;
      try { input = await request.json() as AudioRequest; }
      catch { return json({ detail: "Invalid JSON body" }, 400); }

      const context = Array.isArray(input.recent_context)
        ? input.recent_context.slice(-3).map((item) => String(item).slice(0, 180))
        : [];
      try {
        const asr = await transcribeAudio(env, (input.audio_base64 || "").trim(), input.source_language || "auto", context);
        if (!asr.transcript) {
          return json({ transcript: "", translated_text: "", source_language: asr.detected || "und", speech_detected: false });
        }
        const source = asr.detected || code(input.source_language);
        if (!source || source === "auto" || source === "und") {
          // Android has ML Kit Language ID; return the transcript so the app can
          // detect the language locally, then call this Worker's /translate route.
          return json({
            transcript: asr.transcript,
            translated_text: "",
            source_language: "und",
            target_language: code(input.target_language),
            asr_model: ASR_MODEL,
            translation_model: TRANSLATION_MODEL,
            needs_client_language_detection: true,
            speech_detected: true,
          });
        }
        const translated = await translateText(env, asr.transcript.slice(0, MAX_TEXT), source, code(input.target_language));
        return json({
          transcript: asr.transcript,
          translated_text: translated,
          source_language: source,
          target_language: code(input.target_language),
          asr_model: ASR_MODEL,
          translation_model: TRANSLATION_MODEL,
          speech_detected: true,
        });
      } catch (error) {
        const message = error instanceof Error ? error.message : "Audio translation failed";
        const status = /Audio must|missing or too large/.test(message) ? 422 :
          /language map|Select the source language/.test(message) ? 422 : 503;
        return json({ detail: message }, status);
      }
    }

    if (url.pathname === "/transcribe" && request.method === "POST") {
      let input: AudioRequest;
      try { input = await request.json() as AudioRequest; }
      catch { return json({ detail: "Invalid JSON body" }, 400); }
      const context = Array.isArray(input.recent_context)
        ? input.recent_context.slice(-3).map((item) => String(item).slice(0, 180))
        : [];
      try {
        const result = await transcribeAudio(env, (input.audio_base64 || "").trim(), input.source_language || "auto", context);
        return json({
          recognized_text: result.transcript,
          speech_detected: result.transcript.length > 0,
          source_language: result.detected || code(input.source_language) || "und",
          model: ASR_MODEL,
          segments_vtt: result.vtt,
        });
      } catch (error) {
        return json({ detail: error instanceof Error ? error.message : "Speech recognition failed" }, 503);
      }
    }

    if (url.pathname === "/translate" && request.method === "POST") {
      let input: TranslateRequest;
      try { input = await request.json() as TranslateRequest; }
      catch { return json({ detail: "Invalid JSON body" }, 400); }
      const text = (input.text || "").trim();
      if (!text || text.length > MAX_TEXT) return json({ detail: `text must contain 1 to ${MAX_TEXT} characters` }, 422);
      const source = code(input.source_language);
      const target = code(input.target_language);
      try {
        const translated = await translateText(env, text, source, target);
        return json({
          translated_text: translated,
          model: TRANSLATION_MODEL,
          target_language: target,
          context_used: Array.isArray(input.recent_context) && input.recent_context.length > 0,
        });
      } catch (error) {
        const message = error instanceof Error ? error.message : "Translation failed";
        return json({ detail: message }, 422);
      }
    }

    return json({ detail: "Not found" }, 404);
  },
};
