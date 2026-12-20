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
  const prompt="Act as an expert audiovisual subtitle translator. First carefully listen to the ENTIRE supplied audio, identify every intelligible spoken line and its language, then translate those lines into "+languageName(target)+". Detect the source language automatically"+(source!=="auto"?" (the expected source language is "+languageName(source)+")":"")+". ACCURACY RULES: translate the meaning of every audible dialogue turn, including brief replies, interruptions and quiet speech; never skip a line merely because it is short. Do not guess words masked by noise and do not invent speech. Preserve names, relationships, facts, intent, humor, idioms, emotion and character voice. SUBTITLE RULES: write fluent, natural, concise dialogue as a professional human film subtitler would; avoid literal word-for-word phrasing, awkward grammar and unnecessary repetition. Keep the original order of dialogue. Use sensible punctuation and separate distinct speaker turns with a new line. Format subtitles for comfortable film viewing: use no more than two short lines for a single subtitle cue where possible, aim for about 42 characters per line when the target writing system permits, and prefer concise natural phrasing. Never cut essential meaning or omit a dialogue turn just to meet a line-length target. Do not add speaker labels, timestamps, explanations, summaries, sound descriptions or quotation marks unless spoken. If a sentence clearly continues across the segment, translate the audible part naturally without pretending the missing audio was heard. OVERLAP HANDLING: this audio window may begin with up to half a second already heard in the previous window. Compare the opening audio/dialogue with Recent subtitle context. If the opening words are clearly the same dialogue already translated, do not output those words again; output only the genuinely new continuation. If the repeated portion is needed to understand grammar, use it internally but do not print it again. Do not remove a genuinely new short reply just because it resembles earlier wording. CONTEXT is only for names and continuity; never repeat previous subtitles. Return ONLY the translated subtitle lines. If the segment contains no intelligible speech, return exactly [NO_SPEECH]. Recent subtitle context: "+JSON.stringify(context);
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
          generationConfig:{temperature:0.1,maxOutputTokens:512}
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
      // Quota errors are unlikely to improve by switching models, but try one
      // alternative because free-tier model availability can differ.
      if([404,429,503].includes(response.status)) continue;
      return res.status(502).json({detail:lastDetail});
    }
    const data=await response.json().catch(()=>({}));
    const candidate=data?.candidates?.[0];
    const translated=(candidate?.content?.parts||[]).map(p=>p.text||"").join("").trim();
    if(translated==="[NO_SPEECH]") {
      // A short/quiet speech segment can be misclassified by the first model.
      // Ask the fallback model before deciding that the audio contains no speech.
      noSpeechModels.push(model);
      lastDetail="Gemini model "+model+" classified this audio as no speech";
      continue;
    }
    if(translated)
      return res.status(200).json({translated_text:translated,speech_detected:true,model,target_language:target});
    // Empty output is NOT treated as silence. Try the next model so spoken
    // dialogue is not silently dropped by the Android subtitle pipeline.
    lastStatus=502;
    lastDetail="Gemini model "+model+" returned an empty result"+(candidate?.finishReason?" ("+candidate.finishReason+")":"");
  }
  if(noSpeechModels.length===models.length)
    return res.status(200).json({translated_text:"",speech_detected:false,model:noSpeechModels[noSpeechModels.length-1]});
  return res.status(lastStatus===504?504:502).json({detail:lastDetail+"; all configured audio models were tried"});
}
