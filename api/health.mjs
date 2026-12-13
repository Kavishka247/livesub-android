import {authorized,json} from "./_shared.mjs";
export default function handler(req,res) {
  if(req.method!=="GET") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub server key"});
  const ready=Boolean(process.env.GEMINI_API_KEY);
  return res.status(ready?200:503).json({status:"ok",ready,model:process.env.GEMINI_MODEL||"gemini-2.5-flash-lite",translation_mode:"gemini_multilingual"});
}
