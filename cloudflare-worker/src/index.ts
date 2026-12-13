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

const MODEL = "@cf/meta/m2m100-1.2b";
const MAX_TEXT = 1200;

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

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: { "access-control-allow-methods": "GET, POST, OPTIONS", "access-control-allow-headers": "Content-Type, X-API-Key" } });
    }
    // Health checks use the same key as translation so the app can verify
    // both deployment reachability and that its saved credential matches.
    if (url.pathname === "/health" && request.method === "GET") {
      if (!authorized(request, env)) return json({ detail: "Invalid API key. The app key must match the server's LIVESUB_API_KEY secret." }, 401);
      return json({ status: "ok", ready: true, model: MODEL, device: "cloudflare-workers-ai", translation_mode: "m2m100_multilingual_baseline" });
    }

    if (url.pathname !== "/translate" || request.method !== "POST") {
      return json({ detail: "Not found" }, 404);
    }

    // Only translation requests consume AI resources and therefore require a key.
    if (!authorized(request, env)) return json({ detail: "Invalid API key. Set the same LIVESUB_API_KEY in Cloudflare and LiveSub." }, 401);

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
    if (!source || !target) return json({ detail: "source_language and target_language are required" }, 422);

    try {
      const result = await env.AI.run(MODEL, {
        text,
        source_lang: source,
        target_lang: target,
      }) as { translated_text?: string };

      const translated = (result?.translated_text || "").trim();
      if (!translated) return json({ detail: "Translation model returned an empty result" }, 502);

      return json({
        translated_text: translated,
        model: MODEL,
        target_language: target,
        context_used: false,
      });
    } catch {
      // Avoid returning provider internals or request text to the app.
      return json({ detail: "Cloud translation is temporarily unavailable or its free daily quota is exhausted" }, 503);
    }
  },
};
