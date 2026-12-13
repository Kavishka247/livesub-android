import { authorized, json, translateWithGemini } from "./_shared.mjs";

export default async function handler(request) {
  if (request.method !== "POST") return json({ detail: "Method not allowed" }, 405);
  if (!authorized(request)) return json({ detail: "Invalid LiveSub server key" }, 401);
  let input;
  try {
    input = await request.json();
  } catch {
    return json({ detail: "Invalid JSON body" }, 400);
  }
  return await translateWithGemini(input || {});
}
