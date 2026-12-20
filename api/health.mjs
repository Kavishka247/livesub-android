import {authorized,json} from "./_shared.mjs";
export default function handler(req,res) {
  if(req.method!=="GET") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub server key"});
  const ready=Boolean(process.env.GEMINI_API_KEY);
  return res.status(ready?200:503).json({status:"ok",ready,audio_model:process.env.GEMINI_AUDIO_MODEL||"gemini-3.8-flash",audio_fallback_model:"gemini-3.5-flash-lite",translation_mode:"gemini_multilingual_audio"});
}
