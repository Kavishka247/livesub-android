// TranslateGemma adapters: OpenAI-compatible vLLM/SGLang or HF Gradio ZeroGPU.
const LANGUAGE_CODES = {
  Afrikaans:"af", Arabic:"ar", Bengali:"bn", Chinese:"zh", Czech:"cs", Danish:"da",
  Dutch:"nl", English:"en", Finnish:"fi", French:"fr", German:"de", Greek:"el",
  Gujarati:"gu", Hebrew:"he", Hindi:"hi", Hungarian:"hu", Indonesian:"id", Italian:"it",
  Japanese:"ja", Kannada:"kn", Korean:"ko", Malay:"ms", Malayalam:"ml", Marathi:"mr",
  Nepali:"ne", Norwegian:"no", Persian:"fa", Polish:"pl", Portuguese:"pt", Punjabi:"pa",
  Romanian:"ro", Russian:"ru", Sinhala:"si", Spanish:"es", Swahili:"sw", Swedish:"sv",
  Tamil:"ta", Telugu:"te", Thai:"th", Turkish:"tr", Ukrainian:"uk", Urdu:"ur",
  Vietnamese:"vi"
};

function languageCode(value) {
  const raw=String(value||"").trim();
  const short=raw.toLowerCase().split("-")[0];
  if (/^[a-z]{2,3}$/.test(short)) return short;
  const found=Object.entries(LANGUAGE_CODES).find(([name])=>name.toLowerCase()===raw.toLowerCase());
  return found?.[1] || short || "en";
}

function result(ok,status,data) { return {ok,status,data}; }

async function translateViaOpenAI(input) {
  const base=String(process.env.TRANSLATEGEMMA_BASE_URL||"").trim().replace(/\\/$/,"");
  if(!base) return result(false,503,{detail:"TRANSLATEGEMMA_BASE_URL is not configured."});
  const target=String(input.target_language||"").trim();
  const text=String(input.text||"").trim();
  if(!target||!text) return result(false,422,{detail:"Translation text and target_language are required."});
  const content=[{type:"text",source_lang_code:languageCode(input.source_language),target_lang_code:languageCode(target),text}];
  const headers={"content-type":"application/json"};
  const key=String(process.env.TRANSLATEGEMMA_API_KEY||"").trim();
  if(key) headers.authorization="Bearer "+key;
  const response=await fetch(base+"/v1/chat/completions",{
    method:"POST",headers,
    body:JSON.stringify({model:process.env.TRANSLATEGEMMA_MODEL||"google/translategemma-4b-it",messages:[{role:"user",content}],temperature:0,max_tokens:512}),
    signal:AbortSignal.timeout(Math.max(5000,Math.min(40000,Number(input.timeout_ms)||25000)))
  });
  const data=await response.json().catch(()=>({}));
  if(!response.ok) return result(false,response.status,{detail:data?.error?.message||data?.detail||"TranslateGemma server rejected the request."});
  const translated=String(data?.choices?.[0]?.message?.content||"").trim();
  if(!translated) return result(false,502,{detail:"TranslateGemma returned an empty translation."});
  return result(true,200,{translated_text:translated,model:data?.model||process.env.TRANSLATEGEMMA_MODEL||"google/translategemma-4b-it",target_language:target,translation_provider:"translategemma"});
}

async function translateViaGradio(input) {
  const base=String(process.env.TRANSLATEGEMMA_GRADIO_URL||"").trim().replace(/\\/$/,"");
  if(!base) return result(false,503,{detail:"TRANSLATEGEMMA_GRADIO_URL is not configured."});
  const text=String(input.text||"").trim(), target=String(input.target_language||"").trim();
  if(!text||!target) return result(false,422,{detail:"Translation text and target_language are required."});
  const headers={"content-type":"application/json"};
  const token=String(process.env.TRANSLATEGEMMA_HF_TOKEN||"").trim();
  if(token) headers.authorization="Bearer "+token;
  const timeout=Math.max(5000,Math.min(40000,Number(input.timeout_ms)||30000));
  const controller=AbortSignal.timeout(timeout);
  const submitted=await fetch(base+"/gradio_api/call/translate",{
    method:"POST",headers,
    body:JSON.stringify({data:[text,languageCode(input.source_language),languageCode(target)]}),
    signal:controller
  });
  const submission=await submitted.json().catch(()=>({}));
  if(!submitted.ok||!submission.event_id) return result(false,submitted.status||502,{detail:submission?.detail||"TranslateGemma Gradio Space did not accept the request."});
  const completed=await fetch(base+"/gradio_api/call/translate/"+encodeURIComponent(submission.event_id),{headers,signal:controller});
  const stream=await completed.text();
  if(!completed.ok) return result(false,completed.status,{detail:"Could not retrieve TranslateGemma Gradio result."});
  const match=stream.match(/event:\s*complete\\s*data:\s*(.+)/s);
  if(!match) return result(false,504,{detail:"TranslateGemma Gradio request did not complete. Check the Space queue and ZeroGPU quota."});
  let values;
  try { values=JSON.parse(match[1].trim()); } catch { return result(false,502,{detail:"TranslateGemma Gradio returned an invalid response."}); }
  const translated=String(Array.isArray(values)?values[0]||"":values||"").trim();
  if(!translated) return result(false,502,{detail:"TranslateGemma returned an empty translation."});
  return result(true,200,{translated_text:translated,model:"google/translategemma-4b-it",target_language:target,translation_provider:"translategemma_gradio"});
}

export async function translateWithTranslateGemma(input) {
  try {
    return String(process.env.TRANSLATION_PROVIDER||"").toLowerCase()==="translategemma_gradio"
      ? await translateViaGradio(input)
      : await translateViaOpenAI(input);
  } catch(error) {
    return result(false,504,{detail:error?.name==="TimeoutError"?"TranslateGemma inference timed out":"Could not reach the configured TranslateGemma server."});
  }
}
