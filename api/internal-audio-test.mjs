import { timingSafeEqual } from "node:crypto";

export default async function handler(req, res) {
  if (req.method !== "POST") {
    res.setHeader("Allow", "POST");
    return res.status(405).json({ detail: "Method not allowed" });
  }

  const expected = process.env.LIVESUB_TEST_TOKEN || "";
  const supplied = req.headers?.["x-livesub-test-token"] || "";
  const a = Buffer.from(expected);
  const b = Buffer.from(String(supplied));
  if (!expected || !supplied || a.length !== b.length || !timingSafeEqual(a, b)) {
    return res.status(401).json({ detail: "Unauthorized test request" });
  }

  // Never accept caller-supplied provider keys. Reuse the existing authenticated
  // production handler with server-side credentials only.
  const headers = { ...(req.headers || {}), "x-api-key": process.env.LIVESUB_API_KEY || "" };
  const audioHandler = (await import("./audio-translate.mjs")).default;
  return audioHandler({ ...req, headers }, res);
}
