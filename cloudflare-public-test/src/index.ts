export interface Env {
  AI: Ai;
  DAILY_QUOTA: DurableObjectNamespace;
}

type Input = {
  audio_base64?: string;
  target_language?: string;
  source_language?: string;
  recent_context?: string[];
};

const ASR_MODEL = "@cf/openai/whisper-large-v3-turbo";
const TRANSLATION_MODEL = "@cf/google/gemma-4-26b-a4b-it";
const MAX_AUDIO_BYTES = 900_000;
const MAX_DEVICE_ID = 128;

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store", "access-control-allow-origin": "*" },
  });
}

function pcmToWavBase64(encoded: string): { wav: string; seconds: number } {
  const raw = atob(encoded);
  if (raw.length < 16_000 || raw.length > MAX_AUDIO_BYTES || raw.length % 2 !== 0) {
    throw new Error("Audio must be 0.5–28 seconds of 16 kHz mono PCM16");
  }
  const wav = new Uint8Array(44 + raw.length);
  const view = new DataView(wav.buffer);
  const write = (s: string, at: number) => { for (let i = 0; i < s.length; i++) wav[at + i] = s.charCodeAt(i); };
  write("RIFF", 0); view.setUint32(4, 36 + raw.length, true); write("WAVE", 8);
  write("fmt ", 12); view.setUint32(16, 16, true); view.setUint16(20, 1, true);
  view.setUint16(22, 1, true); view.setUint32(24, 16000, true); view.setUint32(28, 32000, true);
  view.setUint16(32, 2, true); view.setUint16(34, 16, true); write("data", 36);
  view.setUint32(40, raw.length, true); wav.set(new Uint8Array([...raw].map(c => c.charCodeAt(0))), 44);
  let binary = "";
  for (let i = 0; i < wav.length; i += 0x4000) binary += String.fromCharCode(...wav.subarray(i, Math.min(i + 0x4000, wav.length)));
  return { wav: btoa(binary), seconds: raw.length / 32000 };
}

function getText(result: any): string {
  return String(result?.response ?? result?.choices?.[0]?.message?.content ?? "").trim();
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") return new Response(null, {
      status: 204,
      headers: { "access-control-allow-origin": "*", "access-control-allow-methods": "GET, POST, OPTIONS", "access-control-allow-headers": "Content-Type, X-Device-ID" },
    });
    if (url.pathname === "/health" && request.method === "GET") {
      return json({ status: "prototype", ready: true, production: false, asr_model: ASR_MODEL, translation_model: TRANSLATION_MODEL, quota: "2 minutes/device/day; 15 minutes total/day" });
    }
    if (url.pathname !== "/audio-translate" || request.method !== "POST") return json({ detail: "Not found" }, 404);

    const deviceId = (request.headers.get("X-Device-ID") || "").trim();
    if (deviceId.length < 16 || deviceId.length > MAX_DEVICE_ID || !/^[a-zA-Z0-9._:-]+$/.test(deviceId)) {
      return json({ detail: "A stable random X-Device-ID (16–128 characters) is required" }, 400);
    }

    let input: Input;
    try { input = await request.json() as Input; } catch { return json({ detail: "Invalid JSON body" }, 400); }
    const target = String(input.target_language || "").trim().toLowerCase().split("-")[0];
    if (!/^[a-z]{2,12}$/.test(target)) return json({ detail: "target_language is required" }, 422);
    if (typeof input.audio_base64 !== "string" || !input.audio_base64.trim()) return json({ detail: "audio_base64 is required" }, 422);

    let audio: { wav: string; seconds: number };
    try { audio = pcmToWavBase64(input.audio_base64); } catch (error) {
      return json({ detail: error instanceof Error ? error.message : "Invalid audio" }, 422);
    }

    // Reserve quota BEFORE inference. Failed requests still consume quota so retries
    // cannot bypass the daily ceiling or create surprise provider usage.
    const quotaId = env.DAILY_QUOTA.idFromName("global-daily-quota");
    const quota = env.DAILY_QUOTA.get(quotaId);
    const reservation = await quota.fetch("https://quota/reserve", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ deviceId, audioSeconds: audio.seconds }),
    });
    const quotaResult = await reservation.json() as any;
    if (!reservation.ok) return json(quotaResult, reservation.status);

    try {
      const source = String(input.source_language || "auto").trim().toLowerCase().split("-")[0];
      const asrOptions: Ai_Cf_Openai_Whisper_Large_V3_Turbo_Input = {
        audio: audio.wav,
        task: "transcribe",
        vad_filter: true,
        beam_size: 5,
        ...(source && source !== "auto" && source !== "und" ? { language: source } : {}),
      };
      const asr = await env.AI.run(ASR_MODEL, asrOptions) as any;
      const transcript = String(asr?.text || "").trim();
      if (!transcript) return json({ translated_text: "", transcript: "", speech_detected: false, source_language: asr?.language || "und", quota: quotaResult });
      const context = Array.isArray(input.recent_context) ? input.recent_context.slice(-4).map(x => String(x).slice(0, 160)) : [];
      const translation = await env.AI.run(TRANSLATION_MODEL, {
        messages: [
          { role: "system", content: "You are a precise multilingual film-subtitle translator. Translate dialogue faithfully and naturally. Preserve names, negation, tense, relationships, tone, idioms and every meaningful clause. Do not summarize, omit, add explanations, or invent words. Output only the translated subtitle in the target language's normal writing system." },
          { role: "user", content: "Translate this dialogue into " + target + ". Source language: " + (source === "auto" ? "detect from the text" : source) + ". Recent context (for reference only): " + JSON.stringify(context) + "\nNEW DIALOGUE: " + transcript },
        ],
        temperature: 0,
        max_completion_tokens: 220,
      }) as any;
      const translated = getText(translation);
      if (!translated) return json({ detail: "Translation model returned an empty result", transcript, quota: quotaResult }, 502);
      return json({
        translated_text: translated,
        transcript,
        raw_transcript: transcript,
        source_language: source !== "auto" && source !== "und" ? source : "und",
        speech_detected: true,
        translation_mode: "public_test_whisper_gemma4",
        asr_model: ASR_MODEL,
        translation_model: TRANSLATION_MODEL,
        quota: quotaResult,
      });
    } catch {
      return json({ detail: "Inference unavailable. The provider may be at capacity or the account quota may be exhausted.", quota: quotaResult }, 503);
    }
  },
};

export class DailyQuota {
  state: DurableObjectState;
  constructor(state: DurableObjectState) { this.state = state; }

  async fetch(request: Request): Promise<Response> {
    if (request.method !== "POST" || new URL(request.url).pathname !== "/reserve") return json({ detail: "Not found" }, 404);
    const body = await request.json() as { deviceId?: string; audioSeconds?: number };
    const deviceId = String(body.deviceId || "");
    const seconds = Number(body.audioSeconds || 0);
    if (!deviceId || !Number.isFinite(seconds) || seconds <= 0 || seconds > 28) return json({ detail: "Invalid quota reservation" }, 400);
    const now = new Date();
    const day = now.toISOString().slice(0, 10);
    const resetAt = new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() + 1)).toISOString();
    return this.state.storage.transaction(async tx => {
      const current = await tx.get<any>("usage");
      const usage = current?.day === day ? current : { day, totalSeconds: 0, devices: {} as Record<string, number> };
      const deviceSeconds = Number(usage.devices[deviceId] || 0);
      const deviceLimit = 120;
      const globalLimit = 900;
      if (deviceSeconds + seconds > deviceLimit) return json({ error: "daily_device_limit", detail: "Free daily limit reached for this device. Try again after the UTC daily reset.", used_seconds: Math.floor(deviceSeconds), limit_seconds: deviceLimit, reset_utc: resetAt }, 429);
      if (usage.totalSeconds + seconds > globalLimit) return json({ error: "daily_public_limit", detail: "LiveSub public free quota is used up for today. Please try again after the UTC daily reset.", limit_seconds: globalLimit, reset_utc: day + "T24:00:00Z" }, 429);
      usage.devices[deviceId] = deviceSeconds + seconds;
      usage.totalSeconds += seconds;
      await tx.put("usage", usage);
      return json({ device_used_seconds: Math.ceil(usage.devices[deviceId]), device_limit_seconds: deviceLimit, public_used_seconds: Math.ceil(usage.totalSeconds), public_limit_seconds: globalLimit, reset_utc: day + "T24:00:00Z" });
    });
  }
}
