import {authorized, translate as translateWithGemini} from "./_shared.mjs";
export default async function handler(req,res){
  if(req.method!=="POST") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub client key"});
  let input;
  try{input=typeof req.body==="object"&&req.body!==null?req.body:JSON.parse(req.body||"{}");}
  catch{return res.status(400).json({detail:"Invalid JSON body"});}
  const base=String(process.env.LIVESUB_TRANSLATION_SERVER_URL||"").trim().replace(/\/+$/,"");
  const key=String(process.env.LIVESUB_API_KEY||"").trim();
  if(base&&key){
    try{
      const upstream=await fetch(base+"/translate",{method:"POST",headers:{"content-type":"application/json","x-api-key":key},body:JSON.stringify(input||{}),signal:AbortSignal.timeout(65000)});
      const payload=await upstream.json().catch(()=>({detail:"Hy-MT3 host returned invalid JSON"}));
      return res.status(upstream.status).json(payload);
    }catch(error){return res.status(504).json({detail:"Could not reach the self-hosted LiveSub translation server.",reason:error?.name==="TimeoutError"?"upstream_timeout":"upstream_connection_failed"});}
  }
  if(String(process.env.GEMINI_API_KEY||"").trim()){
    const result=await translateWithGemini(input||{});
    const payload=await result.json().catch(()=>({detail:"Gemini returned invalid JSON"}));
    return res.status(result.status).json({...payload,fallback_engine:"Gemini"});
  }
  return res.status(503).json({ready:false,translation_mode:"hy_mt3_primary",detail:"Configure LIVESUB_TRANSLATION_SERVER_URL and LIVESUB_API_KEY for the self-hosted Hy-MT3 translation engine."});
}
