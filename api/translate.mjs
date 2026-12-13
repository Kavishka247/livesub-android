import {authorized,json,translate} from "./_shared.mjs";
export default async function handler(req,res) {
  if(req.method!=="POST") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub server key"});
  let input;
  try { input=typeof req.body==="object"&&req.body!==null?req.body:JSON.parse(req.body||"{}"); }
  catch { return res.status(400).json({detail:"Invalid JSON body"}); }
  const response=await translate(input||{});
  const body=await response.json();
  return res.status(response.status).json(body);
}
