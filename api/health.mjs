import {authorized} from "./_shared.mjs";

export default async function handler(req,res){
  if(req.method!=="GET") return res.status(405).json({detail:"Method not allowed"});
  // Public, read-only health status: exposes configuration state only, never secrets.
  const selfHosted=Boolean(String(process.env.LIVESUB_TRANSLATION_SERVER_URL||"").trim());
  const selfHosted=Boolean(String(process.env.LIVESUB_TRANSLATION_SERVER_URL||"").trim());
  const selfHosted=Boolean(String(process.env.LIVESUB_TRANSLATION_SERVER_URL||"").trim());
  const selfHosted=Boolean(String(process.env.LIVESUB_TRANSLATION_SERVER_URL||"").trim());
  const selfHosted=Boolean(String(process.env.LIVESUB_TRANSLATION_SERVER_URL||"").trim());
  const selfHosted=Boolean(String(process.env.LIVESUB_TRANSLATION_SERVER_URL||"").trim());
  const vaaya=Boolean(String(process.env.VAAYA_API_KEY||"").trim());
  return res.status(selfHosted||vaaya?200:503).json({
    status:selfHosted?"self_hosted_configured":(vaaya?"configured":"needs_api_key"),
    ready:selfHosted||vaaya,
    client_key_valid:authorized(req),
    translation_mode:selfHosted?"self_hosted_whisper_plus_madlad400":"vaaya_whisper_plus_gemma",
    services:{
      whisper:{provider:selfHosted?"Self-hosted faster-whisper":"Vaaya Whisper Large v3 Turbo",configured:selfHosted||vaaya},
      translation:{provider:selfHosted?"MADLAD-400":"Vaaya "+(process.env.VAAYA_TRANSLATION_MODEL||"google/gemma-4-26b-a4b-it:free"),configured:selfHosted||vaaya}
    },
    detail:selfHosted?"Self-hosted Whisper + MADLAD endpoint is configured; server readiness is checked by the upstream API.":(vaaya?"Vaaya API key is configured; run a live audio test to verify inference.":"Configure LIVESUB_TRANSLATION_SERVER_URL and LIVESUB_API_KEY for self-hosted Whisper + MADLAD.")
  });
}
