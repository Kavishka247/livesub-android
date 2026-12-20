import {authorized, translate as translateWithGemini} from "./_shared.mjs";

const clean=(v)=>String(v||"").trim().replace(/\/+$/, "");
async function post(base,path,key,body,timeout){
  const r=await fetch(base+path,{method:"POST",headers:{"content-type":"application/json","x-api-key":key},body:JSON.stringify(body),signal:AbortSignal.timeout(timeout)});
  const data=await r.json().catch(()=>({detail:"AI host returned invalid JSON"}));
  return {status:r.status,data};
}
export default async function handler(req,res){
  if(req.method!=="POST") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub client key"});
  const whisper=clean(process.env.LIVESUB_WHISPER_SERVER_URL);
  const translator=clean(process.env.LIVESUB_TRANSLATION_SERVER_URL);
  const key=String(process.env.LIVESUB_API_KEY||"").trim();
  const useGemini=Boolean(String(process.env.GEMINI_API_KEY||"").trim());
  if(!whisper||!key||(!translator&&!useGemini)) return res.status(503).json({
    ready:false,
    translation_mode:useGemini?"whisper_plus_gemini_film_subtitles":"split_whisper_madlad",
    detail:"Configure LIVESUB_WHISPER_SERVER_URL and LIVESUB_API_KEY. For Gemini film-style translation, configure GEMINI_API_KEY; otherwise configure LIVESUB_TRANSLATION_SERVER_URL."
  });
  let input;
  try{input=typeof req.body==="object"&&req.body!==null?req.body:JSON.parse(req.body||"{}");}
  catch{return res.status(400).json({detail:"Invalid JSON body"});}
  if(typeof input.audio_base64!=="string"||!input.audio_base64.trim()) return res.status(422).json({detail:"audio_base64 is required"});
  if(typeof input.target_language!=="string"||!input.target_language.trim()) return res.status(422).json({detail:"target_language is required"});
  try{
    const asr=await post(whisper,"/transcribe",key,{audio_base64:input.audio_base64,source_language:input.source_language||"auto"},50000);
    if(asr.status<200||asr.status>=300) return res.status(asr.status).json({detail:"Whisper host failed",stage:"whisper",upstream:asr.data});
    if(!asr.data.transcript) return res.status(200).json({translated_text:"",transcript:"",source_language:asr.data.source_language||"und",speech_detected:false,translation_mode:useGemini?"whisper_plus_gemini_film_subtitles":"split_whisper_madlad"});
    let translation;
    let mode;
    if(useGemini){
      const translatedResponse=await translateWithGemini({
        text:asr.data.transcript,
        target_language:input.target_language,
        source_language:asr.data.source_language,
        recent_context:Array.isArray(input.recent_context)?input.recent_context.slice(-4):[],
        glossary:input.glossary||{}
      });
      const payload=await translatedResponse.json().catch(()=>({detail:"Gemini returned invalid JSON"}));
      if(!translatedResponse.ok) return res.status(translatedResponse.status).json({detail:payload.detail||"Gemini translation failed",stage:"translation",transcript:asr.data.transcript,source_language:asr.data.source_language});
      translation=payload;
      mode="whisper_plus_gemini_film_subtitles";
    } else {
      const translated=await post(translator,"/translate",key,{text:asr.data.transcript,target_language:input.target_language,source_language:asr.data.source_language,recent_context:input.recent_context||[],glossary:input.glossary||{}},50000);
      if(translated.status<200||translated.status>=300) return res.status(translated.status).json({detail:"MADLAD host failed",stage:"translation",upstream:translated.data,transcript:asr.data.transcript,source_language:asr.data.source_language});
      translation=translated.data;
      mode="split_whisper_madlad";
    }
    return res.status(200).json({...translation,transcript:asr.data.transcript,source_language:asr.data.source_language,speech_detected:true,translation_mode:mode,asr_segments:asr.data.segments||[]});
  }catch(error){
    return res.status(504).json({detail:"Could not reach one of the AI hosts",reason:error?.name==="TimeoutError"?"upstream_timeout":"upstream_connection_failed"});
  }
}
