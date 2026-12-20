import {authorized} from "./_shared.mjs";
const clean=(v)=>String(v||"").trim().replace(/\/+$/,"");
async function check(base,key){
  if(!base) return {configured:false,ready:false,status:"not_configured"};
  try{
    const r=await fetch(base+"/health",{headers:{"x-api-key":key},signal:AbortSignal.timeout(12000)});
    const data=await r.json().catch(()=>({}));
    return {configured:true,http_status:r.status,...data,ready:r.ok&&data.ready===true};
  }catch(error){return {configured:true,ready:false,status:"unreachable",reason:error?.name==="TimeoutError"?"timeout":"connection_failed"};}
}
export default async function handler(req,res){
  if(req.method!=="GET") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub client key"});
  const key=String(process.env.LIVESUB_API_KEY||"").trim();
  if(!key) return res.status(503).json({ready:false,detail:"LIVESUB_API_KEY is not configured in Vercel"});
  const [whisper,translation]=await Promise.all([
    check(clean(process.env.LIVESUB_WHISPER_SERVER_URL),key),
    check(clean(process.env.LIVESUB_TRANSLATION_SERVER_URL),key)
  ]);
  const ready=whisper.ready&&translation.ready;
  return res.status(ready?200:503).json({status:ready?"ok":"disconnected",ready,translation_mode:"whisper_plus_hymt3",services:{whisper,translation},detail:ready?"Whisper and Hy-MT3 hosts are ready":"One or both AI hosts are not configured or ready"});
}
