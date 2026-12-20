import {authorized,json} from "./_shared.mjs";

export default async function handler(req,res) {
  if(req.method!=="GET") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub client key"});

  const base=String(process.env.LIVESUB_AI_SERVER_URL||"").trim().replace(/\/+$/,"");
  const key=String(process.env.LIVESUB_API_KEY||"").trim();
  if(!base||!key) return res.status(503).json({
    status:"disconnected",ready:false,
    translation_mode:"self_hosted_whisper_plus_madlad",
    detail:"Configure LIVESUB_AI_SERVER_URL in Vercel. LIVESUB_API_KEY is already used for backend authentication."
  });

  try {
    const upstream=await fetch(base+"/health",{
      method:"GET",
      headers:{"x-api-key":key},
      signal:AbortSignal.timeout(12000)
    });
    const payload=await upstream.json().catch(()=>({}));
    return res.status(upstream.status).json({
      ...payload,
      translation_mode:"self_hosted_whisper_plus_madlad",
      backend_url_configured:true
    });
  } catch(error) {
    return res.status(504).json({
      status:"unreachable",ready:false,
      translation_mode:"self_hosted_whisper_plus_madlad",
      detail:"Self-hosted AI server health check failed."
    });
  }
}
