import {authorized,json} from "./_shared.mjs";

const LANGUAGES = {
  af:"Afrikaans", am:"Amharic", ar:"Arabic", az:"Azerbaijani", bn:"Bengali", bs:"Bosnian", bg:"Bulgarian", my:"Burmese", ca:"Catalan", zh:"Chinese", hr:"Croatian", cs:"Czech", da:"Danish", nl:"Dutch", en:"English", fi:"Finnish",
  fr:"French", de:"German", el:"Greek", gu:"Gujarati", he:"Hebrew", hi:"Hindi", hu:"Hungarian", id:"Indonesian", it:"Italian", ja:"Japanese",
  jv:"Javanese", kn:"Kannada", kk:"Kazakh", km:"Khmer", ko:"Korean", lo:"Lao", lv:"Latvian", lt:"Lithuanian", ms:"Malay", ml:"Malayalam", mr:"Marathi", ne:"Nepali", no:"Norwegian",
  fa:"Persian", pl:"Polish", pt:"Portuguese", pa:"Punjabi", ro:"Romanian", ru:"Russian", si:"Sinhala", sk:"Slovak", sl:"Slovenian", es:"Spanish", su:"Sundanese", sv:"Swedish", tl:"Filipino",
  sw:"Swahili", ta:"Tamil", te:"Telugu", th:"Thai", tr:"Turkish", uk:"Ukrainian", ur:"Urdu",
  uz:"Uzbek", vi:"Vietnamese", cy:"Welsh", yo:"Yoruba", zu:"Zulu"
};
function languageName(code) {
  const short=String(code||"").trim().toLowerCase().replaceAll("_","-").split("-",1)[0];
  return LANGUAGES[short]||short||"the selected language";
}

function normalizePcm16(pcm) {
  // Quiet playback sources can be missed by speech recognition. Apply a
  // conservative level lift while preserving silence and preventing clipping.
  const samples=pcm.length>>1;
  if(samples===0) return pcm;
  let sumSquares=0;
  let peak=0;
  for(let i=0;i<pcm.length;i+=2) {
    const value=pcm.readInt16LE(i);
    const magnitude=Math.abs(value);
    sumSquares+=value*value;
    if(magnitude>peak) peak=magnitude;
  }
  const rms=Math.sqrt(sumSquares/samples)/32768;
  if(rms<0.0015 || peak===0) return pcm;
  const gain=Math.min(4,0.12/Math.max(rms,0.0001),0.95/(peak/32768));
  if(gain<=1.05) return pcm;
  const normalized=Buffer.allocUnsafe(pcm.length);
  for(let i=0;i<pcm.length;i+=2) {
    const value=Math.max(-32768,Math.min(32767,Math.round(pcm.readInt16LE(i)*gain)));
    normalized.writeInt16LE(value,i);
  }
  return normalized;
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
  const wav=wavFromPcm(normalizePcm16(pcm));
  const context=Array.isArray(input.recent_context)?input.recent_context.slice(-3).map(x=>String(x).slice(0,240)):[];
  const sourceHint = source && source.toLowerCase() !== "auto"
    ? "The caller's source-language hint is " + languageName(source) + "; verify it against the audio and correct it if the speech clearly differs."
    : "Detect the spoken source language from the audio; do not assume English.";
  const prompt = [
    "ROLE: You are a senior audio linguist, dialogue adapter and subtitle editor at a top-tier international film localization studio.",
    "Listen to the entire supplied audio window before writing. The task is faithful dialogue recognition and translation, never a summary.",
    "SOURCE-LANGUAGE CONTROL: " + sourceHint + " Return the actual detected language in source_language.",
    "RECOGNITION: transcribe every intelligible spoken phrase in the window in its original order, including brief replies, names, numbers and quiet words when genuinely audible. Separate speech from music and environmental noise. Do not guess, complete clipped words from imagination, or invent dialogue. If a phrase is partly unclear, retain the intelligible portion without fabricating the rest.",
    "LOCALIZATION: translate into " + languageName(target) + ". Write as a skilled native-language subtitle adapter, not as a literal machine translator. Preserve the full meaning, intent, facts, tense, negation, point of view, names, numbers, relationships, level of formality, humor and emotional tone. Make each line sound like something a real person would naturally say in that exact situation; prefer native phrasing over source-language word order, avoid calques and stiff textbook language, and preserve each speaker's distinct level of formality. Adapt idioms and cultural expressions naturally while preserving their intent. Do not add explanations, exaggerate emotion, censor, soften, or omit meaningful content.",
    "DIALOGUE CONTINUITY: use recent context only to keep names, terminology, pronouns and style consistent and to identify the half-second audio overlap. Do not repeat dialogue already delivered in the previous chunk when it is clearly the same overlapping phrase. Do not remove a genuinely repeated line, and never treat context as proof that unheard words occurred.",
    "SUBTITLE EDITING: create concise, instantly readable subtitles while preserving all essential meaning. Keep the speaker's original sequence. Break at natural grammatical and breath-group boundaries. Prefer one or two balanced lines, with roughly 42 characters per line for scripts where that is appropriate; adapt line length for CJK and other scripts rather than forcing English character counts. Avoid awkward orphan words, excessive punctuation, unnecessary fillers, and overly formal wording when the speaker is conversational. Use the target language's natural punctuation and orthography.",
    "OUTPUT DISCIPLINE: translated_text must contain only the final target-language subtitle wording, with a newline only where a two-line subtitle break improves readability. transcript must contain the recognized source-language words. Do not include timestamps, speaker labels, markdown, quotation marks, notes, alternatives or commentary.",
    "SILENCE: if there is no intelligible speech, set speech_detected false and leave transcript and translated_text empty. If speech is present, set speech_detected true.",
    "Return exactly one JSON object matching the response schema. Do not include extra keys or prose.",
    "Recent dialogue context (oldest to newest; each entry may contain a source line and its delivered target subtitle): " + JSON.stringify(context)
  ].join("\n");
  // Prefer the current multimodal Flash model for audio understanding. Keep
  // Flash-Lite as a lower-latency fallback if the primary model is unavailable,
  // rate-limited, or returns no usable subtitle text. An explicit deployment
  // override remains first in the order.
  const models=[...new Set([process.env.GEMINI_AUDIO_MODEL||"gemini-3.8-flash","gemini-3.5-flash-lite"])];
  let lastStatus=502;
  let lastDetail="Gemini returned an empty audio translation";
  const noSpeechModels=[];
  for(const model of models) {
    let response;
    try {
      response=await fetch("https://generativelanguage.googleapis.com/v1beta/models/"+model+":generateContent",{
        method:"POST",
        headers:{"content-type":"application/json","x-goog-api-key":key},
        body:JSON.stringify({
          contents:[{role:"user",parts:[
            {text:prompt},
            {inlineData:{mimeType:"audio/wav",data:wav.toString("base64")}}
          ]}],
          generationConfig:{
            temperature:0.1,
            maxOutputTokens:768,
            responseMimeType:"application/json",
            responseSchema:{
              type:"OBJECT",
              properties:{
                source_language:{type:"STRING"},
                transcript:{type:"STRING"},
                translated_text:{type:"STRING"},
                speech_detected:{type:"BOOLEAN"}
              },
              required:["source_language","transcript","translated_text","speech_detected"]
            }
          }
        }),
        signal:AbortSignal.timeout(18000)
      });
    } catch {
      lastStatus=504;
      lastDetail="Gemini audio request timed out or could not connect";
      continue;
    }
    if(!response.ok) {
      lastStatus=response.status;
      const detail=await response.text().catch(()=>"");
      lastDetail="Gemini audio request failed (HTTP "+response.status+"): "+detail.slice(0,160);
      // A 429 quota response is usually project/account-wide. Trying a
      // second model immediately only adds another long wait without fixing it.
      if(response.status===429)
        return res.status(429).json({detail:lastDetail});
      // Model availability and temporary capacity errors may differ by model.
      if([404,503].includes(response.status)) continue;
      return res.status(502).json({detail:lastDetail});
    }
    const data=await response.json().catch(()=>({}));
    const candidate=data?.candidates?.[0];
    const raw=(candidate?.content?.parts||[]).map(p=>p.text||"").join("").trim();
    let result;
    try {
      result=JSON.parse(raw);
    } catch {
      lastStatus=502;
      lastDetail="Gemini model "+model+" returned invalid structured subtitle data";
      continue;
    }
    const translated=String(result?.translated_text||"").trim();
    const transcript=String(result?.transcript||"").trim();
    const sourceLanguage=String(result?.source_language||"").trim();
    if(result?.speech_detected===false && !translated && !transcript) {
      // Confirm silence with the fallback model before suppressing a subtitle.
      noSpeechModels.push(model);
      lastDetail="Gemini model "+model+" classified this audio as no speech";
      continue;
    }
    if(translated && transcript) {
      return res.status(200).json({
        translated_text:translated,
        transcript,
        source_language:sourceLanguage||"und",
        speech_detected:true,
        model,
        target_language:target
      });
    }
    // Never silently drop speech because the model returned a partial object.
    lastStatus=502;
    lastDetail="Gemini model "+model+" returned incomplete subtitle data"+(candidate?.finishReason?" ("+candidate.finishReason+")":"");
  }
  if(noSpeechModels.length===models.length)
    return res.status(200).json({translated_text:"",speech_detected:false,model:noSpeechModels[noSpeechModels.length-1]});
  return res.status(lastStatus===504?504:502).json({detail:lastDetail+"; all configured audio models were tried"});
}
