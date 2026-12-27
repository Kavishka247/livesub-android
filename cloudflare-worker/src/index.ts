export interface Env {
  AI: Ai;
  LIVESUB_API_KEY: string;
}

type TranslateRequest = {
  text?: string;
  source_language?: string;
  target_language?: string;
  recent_context?: string[];
  glossary?: Record<string, string>;
};

type TranscribeRequest = {
  audio_base64?: string;
  source_language?: string;
  recent_context?: string[];
};

const TRANSLATION_MODEL = "@cf/meta/m2m100-1.2b";
const ASR_MODEL = "@cf/openai/whisper-large-v3-turbo";
const MAX_TEXT = 1200;
const MAX_AUDIO_BASE64 = 1_250_000;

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

function languageCode(value: string | undefined): string {
  return (value || "").trim().toLowerCase().replaceAll("_", "-").split("-")[0];
}

function pcmBase64ToWavBase64(encoded: string): string {
  const raw = atob(encoded);
  if (raw.length < 16_000 || raw.length > 900_000 || raw.length % 2 !== 0) {
    throw new Error("Audio must be 0.5 to 28 seconds of 16 kHz mono PCM");
  }
  const wav = new Uint8Array(44 + raw.length);
  const view = new DataView(wav.buffer);
  const write = (text: string, offset: number) => {
    for (let i = 0; i < text.length; i++) wav[offset + i] = text.charCodeAt(i);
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

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: {
          "access-control-allow-methods": "GET, POST, OPTIONS",
          "access-control-allow-headers": "Content-Type, X-API-Key",
        },
      });
    }

    if (url.pathname === "/health" && request.method === "GET") {
      if (!authorized(request, env)) {
        return json({ detail: "Invalid API key. The app key must match the server's LIVESUB_API_KEY secret." }, 401);
      }
      return json({
        status: "ok",
        ready: true,
        client_key_valid: true,
        asr_model: ASR_MODEL,
        translation_model: TRANSLATION_MODEL,
        device: "cloudflare-workers-ai",
        translation_mode: "two_stage_whisper_then_m2m100",
      });
    }

    if (!authorized(request, env)) {
      return json({ detail: "Invalid API key. Set the same LIVESUB_API_KEY in Cloudflare and LiveSub." }, 401);
    }

    if (url.pathname === "/transcribe" && request.method === "POST") {
      let input: TranscribeRequest;
      try {
        input = await request.json() as TranscribeRequest;
      } catch {
        return json({ detail: "Invalid JSON body" }, 400);
      }

      const encoded = (input.audio_base64 || "").trim();
      if (!encoded || encoded.length > MAX_AUDIO_BASE64) {
        return json({ detail: "Audio chunk is missing or too large" }, 422);
      }
      let audio: string;
      try {
        audio = pcmBase64ToWavBase64(encoded);
      } catch (error) {
        return json({ detail: error instanceof Error ? error.message : "Invalid PCM audio" }, 422);
      }

      const source = languageCode(input.source_language);
      const context = Array.isArray(input.recent_context)
        ? input.recent_context.slice(-3).map((item) => String(item).slice(0, 180))
        : [];
      try {
        const options: Record<string, unknown> = {
          audio,
          task: "transcribe",
          vad_filter: true,
          beam_size: 5,
          condition_on_previous_text: true,
        };
        if (source && source !== "auto") options.language = source;
        if (context.length) options.initial_prompt = context.join(" ").slice(-400);
        // Workers AI documents transcription text inside transcription_info.
        // Keep top-level fields as fallbacks for older response variants.
        const result = await env.AI.run(ASR_MODEL, options) as {
          text?: string;
          vtt?: string;
          language?: string;
          transcription_info?: { text?: string; language?: string };
          segments?: Array<{ text?: string }>;
        };
        const recognized = (
          result?.transcription_info?.text ||
          result?.text ||
          result?.segments?.map((segment) => segment.text || "").join(" ") ||
          ""
        ).trim();
        const detectedLanguage =
          languageCode(result?.transcription_info?.language) ||
          languageCode(result?.language) ||
          source ||
          "und";
        return json({
          recognized_text: recognized,
          speech_detected: recognized.length > 0,
          source_language: detectedLanguage,
          model: ASR_MODEL,
          segments_vtt: result?.vtt || "",
        });
      } catch {
        return json({ detail: "Speech recognition is temporarily unavailable or the free daily AI quota is exhausted" }, 503);
      }
    }

    if (url.pathname !== "/translate" || request.method !== "POST") {
      return json({ detail: "Not found" }, 404);
    }

    let input: TranslateRequest;
    try {
      input = await request.json() as TranslateRequest;
    } catch {
      return json({ detail: "Invalid JSON body" }, 400);
    }

    const text = (input.text || "").trim();
    const source = languageCode(input.source_language);
    const target = languageCode(input.target_language);
    if (!text || text.length > MAX_TEXT) return json({ detail: `text must contain 1 to ${MAX_TEXT} characters` }, 422);
    if (!source || source === "auto" || !target) return json({ detail: "A detected source_language and target_language are required" }, 422);

    try {
      const result = await env.AI.run(TRANSLATION_MODEL, {
        text,
        source_lang: source,
        target_lang: target,
      }) as { translated_text?: string };

      const translated = (result?.translated_text || "").trim();
      if (!translated) return json({ detail: "Translation model returned an empty result" }, 502);

      return json({
        translated_text: translated,
        model: TRANSLATION_MODEL,
        target_language: target,
        // M2M100 accepts only text/source_lang/target_lang. Context and
        // glossary are received by this Worker but are not consumed by the model.
        context_received: Array.isArray(input.recent_context) && input.recent_context.length > 0,
        context_supported_by_model: false,
        glossary_received: !!input.glossary && Object.keys(input.glossary).length > 0,
        glossary_supported_by_model: false,
      });
    } catch {
      return json({ detail: "Cloud translation is temporarily unavailable or its free daily AI quota is exhausted" }, 503);
    }
  },
};
