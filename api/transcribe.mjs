import {authorized,json} from "./_shared.mjs";

function wavFromPcm(pcm) {
  const header=Buffer.alloc(44);
  header.write("RIFF",0);
  header.writeUInt32LE(36+pcm.length,4);
  header.write("WAVE",8);
  header.write("fmt ",12);
  header.writeUInt32LE(16,16);
  header.writeUInt16LE(1,20);
  header.writeUInt16LE(1,22);
  header.writeUInt32LE(16000,24);
  header.writeUInt32LE(32000,28);
  header.writeUInt16LE(2,32);
  header.writeUInt16LE(16,34);
  header.write("data",36);
  header.writeUInt32LE(pcm.length,40);
  return Buffer.concat([header,pcm]);
}

export default async function handler(req,res) {
  if(req.method!=="POST") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub server key"});
  let input;
  try { input=typeof req.body==="object"&&req.body!==null?req.body:JSON.parse(req.body||"{}"); }
  catch { return res.status(400).json({detail:"Invalid JSON body"}); }

  const key=process.env.GEMINI_API_KEY||"";
  if(!key) return res.status(503).json({detail:"Gemini API key is not configured"});
  const encoded=String(input.audio_base64||"").trim();
  if(!encoded||encoded.length>1200000) return res.status(422).json({detail:"Audio chunk is missing or too large"});
  const pcm=Buffer.from(encoded,"base64");
  if(pcm.length<16000||pcm.length>900000||(pcm.length%2)!==0)
    return res.status(422).json({detail:"Audio must be 0.5 to 28 seconds of 16 kHz mono PCM"});

  const source=String(input.source_language||"auto").trim();
  const context=Array.isArray(input.recent_context)?input.recent_context.slice(-2).map(x=>String(x).slice(0,180)):[];
  const prompt="Transcribe the attached audio verbatim in its original spoken language. Do not translate, summarize, explain, or add words. Preserve names and the words actually spoken. Detect the language automatically"+(source!=="auto"?" (expected language: "+source+")":"")+". Return only the transcript. If there is no intelligible speech, return exactly [NO_SPEECH]. Recent context may help with names, but do not repeat it: "+JSON.stringify(context);
  const model=process.env.GEMINI_AUDIO_MODEL||process.env.GEMINI_MODEL||"gemini-2.5-flash-lite";
  let response;
  try {
    response=await fetch("https://generativelanguage.googleapis.com/v1beta/models/"+model+":generateContent",{
      method:"POST",
      headers:{"content-type":"application/json","x-goog-api-key":key},
      body:JSON.stringify({
        contents:[{role:"user",parts:[
          {text:prompt},
          {inline_data:{mime_type:"audio/wav",data:wavFromPcm(pcm).toString("base64")}}
        ]}],
        generationConfig:{temperature:0,maxOutputTokens:512}
      }),
      signal:AbortSignal.timeout(18000)
    });
  } catch {
    return res.status(504).json({detail:"Gemini speech recognition timed out or could not connect"});
  }
  if(!response.ok) {
    const detail=await response.text().catch(()=>"");
    return res.status(response.status===429?429:502).json({
      detail:response.status===429?"Gemini free-tier quota/rate limit reached":"Gemini speech recognition failed (HTTP "+response.status+"): "+detail.slice(0,160)
    });
  }
  const data=await response.json().catch(()=>({}));
  const recognized=(data?.candidates?.[0]?.content?.parts||[]).map(p=>p.text||"").join("").trim();
  if(!recognized||recognized==="[NO_SPEECH]") return res.status(200).json({recognized_text:"",speech_detected:false,model});
  return res.status(200).json({recognized_text:recognized,speech_detected:true,model});
}
