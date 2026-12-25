import {authorized, json, translate} from "./_shared.mjs";

function pcm16ToWav(pcm) {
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
  if(!authorized(req)) return res.status(401).json({detail:"Invalid LiveSub client key"});
  const key=String(process.env.GROQ_API_KEY||"").trim();
  if(!key) return res.status(503).json({ready:false,detail:"Groq API key is not configured on the Vercel server",stage:"configuration"});

  let input;
  try { input=typeof req.body==="object"&&req.body!==null?req.body:JSON.parse(req.body||"{}"); }
  catch { return res.status(400).json({detail:"Invalid JSON body"}); }
  if(typeof input.audio_base64!=="string"||!input.audio_base64.trim())
    return res.status(422).json({detail:"audio_base64 is required"});
  if(typeof input.target_language!=="string"||!input.target_language.trim())
    return res.status(422).json({detail:"target_language is required"});

  let pcm;
  try { pcm=Buffer.from(input.audio_base64,"base64"); }
  catch { return res.status(400).json({detail:"Invalid base64 audio"}); }
  // Android sends 16 kHz mono PCM16 audio windows.
  if(pcm.length<3200||pcm.length>900000||(pcm.length%2)!==0)
    return res.status(422).json({detail:"Audio must be 0.1 to 28 seconds of 16 kHz mono PCM16"});

  const wav=pcm16ToWav(pcm);
  const form=new FormData();
  form.append("file",new Blob([wav],{type:"audio/wav"}),"livesub-audio.wav");
  form.append("model",String(process.env.GROQ_ASR_MODEL||"whisper-large-v3").trim());
  form.append("response_format","verbose_json");
  form.append("temperature","0");
  const source=String(input.source_language||"auto").trim().toLowerCase().split("-",1)[0];
  if(source&&source!=="auto"&&source!=="und") form.append("language",source);

  let asrResponse;
  try {
    asrResponse=await fetch("https://api.groq.com/openai/v1/audio/transcriptions",{
      method:"POST",
      headers:{"authorization":"Bearer "+key},
      body:form,
      signal:AbortSignal.timeout(30000)
    });
  } catch(error) {
    return res.status(504).json({detail:"Groq Whisper request timed out or could not connect",reason:error?.name==="TimeoutError"?"timeout":"connection_failed",stage:"speech_recognition"});
  }
  const asr=await asrResponse.json().catch(()=>({}));
  if(!asrResponse.ok) {
    const detail=asrResponse.status===429
      ? "Groq Whisper rate limit or free-tier quota reached. Try again later."
      : asrResponse.status===401 ? "Groq rejected the server API key."
      : "Groq Whisper transcription failed (HTTP "+asrResponse.status+").";
    return res.status(asrResponse.status===429?429:502).json({detail,stage:"speech_recognition"});
  }

  const transcript=String(asr.text||"").trim();
  const detected=String(asr.language||source||"und").toLowerCase();
  if(!transcript) return res.status(200).json({
    translated_text:"",transcript:"",source_language:detected,speech_detected:false,
    model:String(process.env.GROQ_ASR_MODEL||"whisper-large-v3"),translation_mode:"groq_whisper_plus_groq_llm"
  });

  const translationResponse=await translate({
    text:transcript,
    target_language:input.target_language,
    source_language:detected,
    recent_context:Array.isArray(input.recent_context)?input.recent_context.slice(-5):[],
    glossary:input.glossary||{}
  });
  const translated=await translationResponse.json().catch(()=>({detail:"Groq translation returned invalid JSON"}));
  if(!translationResponse.ok) return res.status(translationResponse.status).json({
    ...translated,stage:"translation",transcript,source_language:detected
  });

  return res.status(200).json({
    ...translated,
    transcript,
    source_language:detected,
    speech_detected:true,
    asr_segments:Array.isArray(asr.segments)?asr.segments:[],
    asr_model:String(process.env.GROQ_ASR_MODEL||"whisper-large-v3"),
    translation_mode:"groq_whisper_plus_groq_llm"
  });
}
