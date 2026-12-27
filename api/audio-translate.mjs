import {authorized} from "./_shared.mjs";

export default async function handler(req,res){
  if(req.method!=="POST") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub client key"});
  let input;
  try{input=typeof req.body==="object"&&req.body!==null?req.body:JSON.parse(req.body||"{}");}
  catch{return res.status(400).json({detail:"Invalid JSON body"});}
  if(input?.warmup===true) return res.status(200).json({ready:true,warmed:true});
  if(typeof input?.audio_base64!=="string"||!input.audio_base64.trim()) return res.status(422).json({detail:"audio_base64 is required"});
  if(typeof input?.target_language!=="string"||!input.target_language.trim()) return res.status(422).json({detail:"target_language is required"});
  const base=String(process.env.LIVESUB_TRANSLATION_SERVER_URL||"").trim().replace(/\/+$/,"");
  const key=String(process.env.LIVESUB_API_KEY||"").trim();
  if(!base||!key) return res.status(503).json({ready:false,translation_mode:"self_hosted_whisper_madlad400",detail:"The self-hosted LiveSub server is not connected yet. Configure LIVESUB_TRANSLATION_SERVER_URL and LIVESUB_API_KEY after a compatible server is deployed."});
  try{
    const upstream=await fetch(base+"/audio-translate",{
      method:"POST",
      headers:{"content-type":"application/json","x-api-key":key},
      body:JSON.stringify(input),
      signal:AbortSignal.timeout(65000)
    });
    const payload=await upstream.json().catch(()=>({detail:"Self-hosted LiveSub server returned invalid JSON"}));
    return res.status(upstream.status).json(payload);
  }catch(error){
    return res.status(504).json({detail:"Could not reach the self-hosted LiveSub Whisper + MADLAD server.",reason:error?.name==="TimeoutError"?"upstream_timeout":"upstream_connection_failed"});
  }
}