import {authorized, vaayaChat} from "./_shared.mjs";

// Audio windows intentionally overlap so Whisper does not cut words at chunk
// boundaries. Remove a repeated leading phrase before translation to avoid
// showing the same dialogue twice in consecutive subtitle cues.
export function removeLeadingOverlap(transcript, recentContext) {
  const current = String(transcript || "");
  const contexts = Array.isArray(recentContext) ? recentContext : [];
  const last = contexts.slice(-1)[0];
  if (!last) return current;
  const sourceLine = String(last).match(/(?:^|\n)Source:\s*([^\n]+)/i)?.[1] || "";
  if (!sourceLine) return current;
  const tokenize = (value) => [...String(value).matchAll(/[\p{L}\p{N}]+(?:['’][\p{L}]+)?/gu)];
  const previousTokens = tokenize(sourceLine);
  const currentTokens = tokenize(current);
  const max = Math.min(14, previousTokens.length, currentTokens.length);
  let overlap = 0;
  for (let size = max; size >= 3; size--) {
    const a = previousTokens.slice(-size).map(m => m[0].toLocaleLowerCase());
    const b = currentTokens.slice(0, size).map(m => m[0].toLocaleLowerCase());
    if (a.every((word, index) => word === b[index])) {
      overlap = size;
      break;
    }
  }
  if (!overlap) return current;
  const end = currentTokens[overlap - 1].index + currentTokens[overlap - 1][0].length;
  const cleaned = current.slice(end).replace(/^[\s,.;:!?—-]+/, "").trim();
  return cleaned || "";
}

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
  // Lightweight warm-up endpoint: initializes this serverless function while
  // the phone is already capturing its first audio window.
  let warmupInput;
  try{warmupInput=typeof req.body==="object"&&req.body!==null?req.body:JSON.parse(req.body||"{}");}
  catch{return res.status(400).json({detail:"Invalid JSON body"});}
  if(warmupInput?.warmup===true) return res.status(200).json({ready:true,warmed:true});
  const selfHostedUrl=String(process.env.LIVESUB_TRANSLATION_SERVER_URL||"").trim().replace(/\\/+$/, "");
  const selfHostedKey=String(process.env.LIVESUB_API_KEY||"").trim();
  if(selfHostedUrl && selfHostedKey){
    try{
      const upstream=await fetch(selfHostedUrl+"/audio-translate",{
        method:"POST",
        headers:{"content-type":"application/json","x-api-key":selfHostedKey},
        body:JSON.stringify(input),
        signal:AbortSignal.timeout(65000)
      });
      const payload=await upstream.json().catch(()=>({detail:"Self-hosted LiveSub server returned invalid JSON"}));
      return res.status(upstream.status).json(payload);
    }catch(error){
      return res.status(504).json({detail:"Could not reach the self-hosted LiveSub Whisper + MADLAD server.",reason:error?.name==="TimeoutError"?"upstream_timeout":"upstream_connection_failed"});
    }
  }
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
    const requestedSource=String(input.source_language||"auto").trim().toLowerCase().split("-")[0];
    if(requestedSource && requestedSource!=="auto" && requestedSource!=="und") form.append("language",requestedSource);
    form.append("file",new Blob([wav],{type:"audio/wav"}),"livesub-chunk.wav");
    const asrResponse=await fetch("https://vaaya.ai/api/llm/v1/audio/transcriptions",{
      method:"POST",
      headers:{authorization:"Bearer "+key},
      body:form,
      signal:AbortSignal.timeout(35000)
    });
    const asr=await asrResponse.json().catch(()=>({}));
    if(!asrResponse.ok) return res.status(asrResponse.status).json({detail:asr?.error?.message||asr?.detail||"Vaaya Whisper transcription failed",stage:"whisper"});
    const rawTranscript=String(asr.text||"").trim();
    const source=(requestedSource && requestedSource!=="auto" && requestedSource!=="und" ? requestedSource : String(asr.language||"und").toLowerCase().slice(0,8));
    if(!rawTranscript) return res.status(200).json({translated_text:"",transcript:"",source_language:source,speech_detected:false,translation_mode:"vaaya_whisper_plus_gemma"});
    const recentContext=Array.isArray(input.recent_context)?input.recent_context.slice(-6):[];
    const transcript=removeLeadingOverlap(rawTranscript,recentContext);
    if(!transcript) return res.status(200).json({translated_text:"",transcript:"",raw_transcript:rawTranscript,source_language:source,speech_detected:false,duplicate_overlap:true,translation_mode:"vaaya_whisper_plus_gemma"});
    const translated=await vaayaChat({
      text:transcript,
      target_language:input.target_language,
      source_language:source,
      recent_context:recentContext,
      glossary:input.glossary||{},
      timeout_ms:20000
    });
    if(!translated.ok) return res.status(translated.status).json({...translated.data,stage:"translation",transcript,source_language:source});
    return res.status(200).json({...translated.data,transcript,raw_transcript:rawTranscript,source_language:source,speech_detected:true,translation_mode:"vaaya_whisper_plus_gemma",asr_segments:asr.segments||[]});
  }catch(error){
    return res.status(504).json({detail:error?.name==="TimeoutError"?"Vaaya audio request timed out":"Could not reach Vaaya audio/translation service"});
  }
}
