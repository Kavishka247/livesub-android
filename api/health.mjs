import {authorized} from "./_shared.mjs";

export default async function handler(req,res) {
  if(req.method!=="GET") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub client key"});
  const clientKeyConfigured=Boolean(String(process.env.LIVESUB_API_KEY||"").trim());
  const groqKeyConfigured=Boolean(String(process.env.GROQ_API_KEY||"").trim());
  const ready=clientKeyConfigured&&groqKeyConfigured;
  return res.status(ready?200:503).json({
    status:ready?"configured":"missing_configuration",
    ready,
    translation_mode:"groq_whisper_plus_groq_llm",
    services:{
      groq:{configured:groqKeyConfigured,asr_model:String(process.env.GROQ_ASR_MODEL||"whisper-large-v3"),translation_model:String(process.env.GROQ_TRANSLATION_MODEL||"openai/gpt-oss-20b")}
    },
    detail:ready?"Groq API credentials are configured. Live requests still need an API test.":"Set GROQ_API_KEY in Vercel server environment."
  });
}
