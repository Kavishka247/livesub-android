import {authorized,json} from "./_shared.mjs";

function backendConfig() {
  const base=String(process.env.LIVESUB_AI_SERVER_URL||"").trim().replace(/\/+$/,"");
  const key=String(process.env.LIVESUB_API_KEY||"").trim();
  return {base,key};
}

export default async function handler(req,res) {
  if(req.method!=="POST") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub client key"});

  const {base,key}=backendConfig();
  if(!base||!key) return res.status(503).json({
    detail:"Self-hosted Whisper + MADLAD server is not connected. Configure LIVESUB_AI_SERVER_URL in Vercel. LIVESUB_API_KEY is already used for backend authentication.",
    translation_mode:"self_hosted_whisper_plus_madlad",
    ready:false
  });

  let input;
  try { input=typeof req.body==="object"&&req.body!==null?req.body:JSON.parse(req.body||"{}"); }
  catch { return res.status(400).json({detail:"Invalid JSON body"}); }

  try {
    const upstream=await fetch(base+"/audio-translate",{
      method:"POST",
      headers:{"content-type":"application/json","x-api-key":key},
      body:JSON.stringify(input||{}),
      signal:AbortSignal.timeout(55000)
    });
    const payload=await upstream.json().catch(()=>({detail:"Self-hosted AI server returned invalid JSON"}));
    return res.status(upstream.status).json(payload);
  } catch(error) {
    return res.status(504).json({
      detail:"Could not reach the self-hosted Whisper + MADLAD server before timeout.",
      reason:error?.name==="TimeoutError"?"upstream_timeout":"upstream_connection_failed"
    });
  }
}
