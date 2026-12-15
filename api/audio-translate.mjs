import {authorized,json} from "./_shared.mjs";

const LANGUAGES = {
  af:"Afrikaans", ar:"Arabic", bn:"Bengali", my:"Burmese", zh:"Chinese", nl:"Dutch", en:"English",
  fr:"French", de:"German", gu:"Gujarati", hi:"Hindi", id:"Indonesian", it:"Italian", ja:"Japanese",
  jv:"Javanese", kn:"Kannada", ko:"Korean", ms:"Malay", ml:"Malayalam", mr:"Marathi", ne:"Nepali",
  fa:"Persian", pl:"Polish", pt:"Portuguese", pa:"Punjabi", ru:"Russian", si:"Sinhala", es:"Spanish",
  sw:"Swahili", ta:"Tamil", te:"Telugu", th:"Thai", tr:"Turkish", uk:"Ukrainian", ur:"Urdu",
  vi:"Vietnamese", yo:"Yoruba", zu:"Zulu"
};
function languageName(code) {
  const short=String(code||"").trim().toLowerCase().replaceAll("_","-").split("-",1)[0];
  return LANGUAGES[short]||short||"the selected language";
}

function wavFromPcm(pcm) {
  const header=Buffer.alloc(44);
  const byteRate=16000*1*2;
  header.write("RIFF",0); header.writeUInt32LE(36+pcm.length,4);
  header.write("WAVE",8); header.write("fmt ",12);
  header.writeUInt32LE(16,16); header.writeUInt16LE(1,20);
  header.writeUInt16LE(1,22); header.writeUInt32LE(16000,24);
  header.writeUInt32LE(byteRate,28); header.writeUInt16LE(2,32);
  header.writeUInt16LE(16,34); header.write("data",36);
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
  const target=String(input.target_language||"").trim();
  const source=String(input.source_language||"auto").trim();
  const encoded=String(input.audio_base64||"").trim();
  if(!target) return res.status(422).json({detail:"target_language is required"});
  if(!encoded||encoded.length>1200000) return res.status(422).json({detail:"Audio chunk must contain valid PCM audio under 900 KB"});
  let pcm;
  try { pcm=Buffer.from(encoded,"base64"); } catch { return res.status(400).json({detail:"Invalid audio data"}); }
  if(pcm.length<16000||pcm.length>900000||(pcm.length%2)!==0)
    return res.status(422).json({detail:"Audio chunk must be 0.5 to 28 seconds of 16 kHz mono PCM"});
  const wav=wavFromPcm(pcm);
  const context=Array.isArray(input.recent_context)?input.recent_context.slice(-3).map(x=>String(x).slice(0,240)):[];
  const prompt="You are the speech recognition and subtitle translation engine for LiveSub. Listen to the attached audio. Detect the spoken language automatically"+(source!=="auto"?" (expected source language: "+languageName(source)+")":"")+". Translate every clearly audible spoken phrase into "+languageName(target)+". Return only the translated subtitle text, preserving meaning, names, and tone. Do not summarize, explain, add speaker labels, or invent words. If there is no intelligible speech, return exactly [NO_SPEECH]. If a phrase is cut off at the end, translate only the audible part naturally. Recent subtitle context (for continuity, do not repeat it): "+JSON.stringify(context);
  const models=[...new Set([process.env.GEMINI_AUDIO_MODEL||"gemini-3.5-flash-lite","gemini-3.1-flash-lite"])];
  let response;
  let model=models[0];
  for(let i=0;i<models.length;i++) {
    model=models[i];
    try {
      response=await fetch("https://generativelanguage.googleapis.com/v1beta/models/"+model+":generateContent",{
        method:"POST",
        headers:{"content-type":"application/json","x-goog-api-key":key},
        body:JSON.stringify({
          contents:[{role:"user",parts:[
            {text:prompt},
            {inline_data:{mime_type:"audio/wav",data:wav.toString("base64")}}
          ]}],
          generationConfig:{temperature:0.1,maxOutputTokens:512}
        }),
        signal:AbortSignal.timeout(18000)
      });
    } catch {
      if(i<models.length-1) continue;
      return res.status(504).json({detail:"Gemini audio request timed out or could not connect"});
    }
    if(response.ok || (response.status!==429 && response.status!==503) || i===models.length-1) break;
  }
  if(!response || !response.ok) {
    const status=response?.status||502;
    const detail=await response?.text().catch(()=>"")||"";
    return res.status(status===429?429:502).json({detail:status===429?"Gemini audio quota/rate limit reached on available models":status===503?"Gemini audio models are temporarily overloaded":"Gemini audio request failed (HTTP "+status+"): "+detail.slice(0,180)});
  }
  const data=await response.json().catch(()=>({}));
  const translated=(data?.candidates?.[0]?.content?.parts||[]).map(p=>p.text||"").join("").trim();
  if(!translated||translated==="[NO_SPEECH]") return res.status(200).json({translated_text:"",speech_detected:false,model});
  return res.status(200).json({translated_text:translated,speech_detected:true,model,target_language:target});
}
