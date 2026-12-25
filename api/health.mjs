import {authorized} from "./_shared.mjs";

export default async function handler(req,res){
  if(req.method!=="GET") return res.status(405).json({detail:"Method not allowed"});
  // Public, read-only health status: exposes configuration state only, never secrets.
  const vaaya=Boolean(String(process.env.VAAYA_API_KEY||"").trim());
  return res.status(vaaya?200:503).json({
    status:vaaya?"configured":"needs_api_key",
    ready:vaaya,
    client_key_valid:authorized(req),
    translation_mode:"vaaya_whisper_plus_gemma",
    services:{
      whisper:{provider:"Vaaya Whisper Large v3 Turbo",configured:vaaya},
      translation:{provider:process.env.VAAYA_TRANSLATION_MODEL||"google/gemma-4-26b-a4b-it:free",configured:vaaya}
    },
    detail:vaaya?"Vaaya API key is configured; run a live audio test to verify inference.":"Add VAAYA_API_KEY in Vercel environment variables."
  });
}
