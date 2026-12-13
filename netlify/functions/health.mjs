import { authorized, json } from "./_shared.mjs";

export default async function handler(request) {
  if (request.method !== "GET") return json({ detail: "Method not allowed" }, 405);
  if (!authorized(request)) return json({ detail: "Invalid LiveSub server key" }, 401);
  const ready = Boolean(process.env.GEMINI_API_KEY);
  return json({
    status: "ok",
    ready,
    model: process.env.GEMINI_MODEL || "gemini-2.5-flash-lite",
    translation_mode: "gemini_multilingual"
  }, ready ? 200 : 503);
}
