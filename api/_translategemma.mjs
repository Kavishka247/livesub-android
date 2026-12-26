// Optional TranslateGemma adapter for an OpenAI-compatible SGLang/vLLM endpoint.
// The model weights must be served separately; Vercel serverless functions cannot host this 4B model.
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

export async function translateWithTranslateGemma(input) {
  const base=String(process.env.TRANSLATEGEMMA_BASE_URL||"").trim().replace(/\\/$/,"");
  if(!base) return {ok:false,status:503,data:{detail:"TRANSLATEGEMMA_BASE_URL is not configured; the TranslateGemma model server is not connected."}};
  const target=String(input.target_language||"").trim();
  const text=String(input.text||"").trim();
  if(!target||!text) return {ok:false,status:422,data:{detail:"Translation text and target_language are required."}};
  const source=String(input.source_language||"auto").trim();
  const content=[{
    type:"text",
    source_lang_code:languageCode(source),
    target_lang_code:languageCode(target),
    text
  }];
  const headers={"content-type":"application/json"};
  const key=String(process.env.TRANSLATEGEMMA_API_KEY||"").trim();
  if(key) headers.authorization="Bearer "+key;
  let response;
  try {
    response=await fetch(base+"/v1/chat/completions",{
      method:"POST",
      headers,
      body:JSON.stringify({
        model:process.env.TRANSLATEGEMMA_MODEL||"google/translategemma-4b-it",
        messages:[{role:"user",content}],
        temperature:0,
        max_tokens:512
      }),
      signal:AbortSignal.timeout(Math.max(5000,Math.min(40000,Number(input.timeout_ms)||25000)))
    });
  } catch(error) {
    return {ok:false,status:504,data:{detail:error?.name==="TimeoutError"?"TranslateGemma inference timed out":"Could not reach the configured TranslateGemma server."}};
  }
  const data=await response.json().catch(()=>({}));
  if(!response.ok) return {ok:false,status:response.status,data:{detail:data?.error?.message||data?.detail||"TranslateGemma server rejected the request."}};
  const translated=String(data?.choices?.[0]?.message?.content||"").trim();
  if(!translated) return {ok:false,status:502,data:{detail:"TranslateGemma returned an empty translation."}};
  return {ok:true,status:200,data:{
    translated_text:translated,
    model:data?.model||process.env.TRANSLATEGEMMA_MODEL||"google/translategemma-4b-it",
    target_language:target,
    translation_provider:"translategemma"
  }};
}
