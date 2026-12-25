import {authorized, vaayaChat} from "./_shared.mjs";

function wavFromPcm16(pcm, sampleRate=16000) {
  const header=Buffer.alloc(44);
  header.write("RIFF",0); header.writeUInt32LE(36+pcm.length,4); header.write("WAVE",8);
  header.write("fmt ",12); header.writeUInt32LE(16,16); header.writeUInt16LE(1,20);
  header.writeUInt16LE(1,22); header.writeUInt32LE(sampleRate,24);
  header.writeUInt32LE(sampleRate*2,28); header.writeUInt16LE(2,32);
  header.writeUInt16LE(16,34); header.write("data",36); header.writeUInt32LE(pcm.length,40);
  return Buffer.concat([header,pcm]);
}
export default async function handler(req,res){
  if(req.method!=="POST") return res.status(405).json({detail:"Method not allowed"});
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub client key"});
  const key=String(process.env.VAAYA_API_KEY||"").trim();
  if(!key) return res.status(503).json({ready:false,detail:"Add VAAYA_API_KEY to Vercel environment variables"});
  let input;
  try{input=typeof req.body==="object"&&req.body!==null?req.body:JSON.parse(req.body||"{}");}
  catch{return res.status(400).json({detail:"Invalid JSON body"});}
  if(typeof input.audio_base64!=="string"||!input.audio_base64.trim()) return res.status(422).json({detail:"audio_base64 is required"});
  if(typeof input.target_language!=="string"||!input.target_language.trim()) return res.status(422).json({detail:"target_language is required"});
  let pcm;
  try{pcm=Buffer.from(input.audio_base64,"base64");}catch{return res.status(400).json({detail:"Invalid audio_base64"});}
  if(pcm.length<16000||pcm.length>900000||(pcm.length%2)!==0) return res.status(422).json({detail:"Audio must be 0.5 to 28 seconds of 16 kHz mono PCM16"});
  try{
    const wav=wavFromPcm16(pcm);
    const form=new FormData();
    form.append("model","whisper-1");
    form.append("response_format","verbose_json");
    form.append("file",new Blob([wav],{type:"audio/wav"}),"livesub-chunk.wav");
    const asrResponse=await fetch("https://vaaya.ai/api/llm/v1/audio/transcriptions",{
      method:"POST",
      headers:{authorization:"Bearer "+key},
      body:form,
      signal:AbortSignal.timeout(50000)
    });
    const asr=await asrResponse.json().catch(()=>({}));
    if(!asrResponse.ok) return res.status(asrResponse.status).json({detail:asr?.error?.message||asr?.detail||"Vaaya Whisper transcription failed",stage:"whisper"});
    const transcript=String(asr.text||"").trim();
    const source=(String(asr.language||input.source_language||"und").toLowerCase().slice(0,8));
    if(!transcript) return res.status(200).json({translated_text:"",transcript:"",source_language:source,speech_detected:false,translation_mode:"vaaya_whisper_plus_gemma"});
    const translated=await vaayaChat({
      text:transcript,
      target_language:input.target_language,
      source_language:source,
      recent_context:Array.isArray(input.recent_context)?input.recent_context.slice(-6):[],
      glossary:input.glossary||{}
    });
    if(!translated.ok) return res.status(translated.status).json({...translated.data,stage:"translation",transcript,source_language:source});
    return res.status(200).json({...translated.data,transcript,source_language:source,speech_detected:true,translation_mode:"vaaya_whisper_plus_gemma",asr_segments:asr.segments||[]});
  }catch(error){
    return res.status(504).json({detail:error?.name==="TimeoutError"?"Vaaya audio request timed out":"Could not reach Vaaya audio/translation service"});
  }
}
