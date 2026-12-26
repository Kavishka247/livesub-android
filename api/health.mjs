import {authorized} from "./_shared.mjs";

export default async function handler(req,res){
  if(req.method!=="GET") return res.status(405).json({detail:"Method not allowed"});
  // Public, read-only health status: exposes configuration state only, never secrets.
  const provider=String(process.env.TRANSLATION_PROVIDER||"vaaya").toLowerCase();
  const vaaya=Boolean(String(process.env.VAAYA_API_KEY||"").trim());
  const tg=provider==="translategemma_gradio"?Boolean(String(process.env.TRANSLATEGEMMA_GRADIO_URL||"").trim()):Boolean(String(process.env.TRANSLATEGEMMA_BASE_URL||"").trim());
  const useTg=provider==="translategemma"||provider==="translategemma_gradio";
  const ready=vaaya&&(useTg?tg:true);
  return res.status(ready?200:503).json({
    status:ready?"configured":"needs_configuration",
    ready,
    client_key_valid:authorized(req),
    translation_mode:useTg?"whisper_plus_translategemma":"vaaya_whisper_plus_gemma",
    services:{
      whisper:{provider:"Vaaya Whisper Large v3 Turbo",configured:vaaya},
      translation:{provider:useTg?(provider==="translategemma_gradio"?"HF ZeroGPU TranslateGemma 4B":(process.env.TRANSLATEGEMMA_MODEL||"google/translategemma-4b-it")):(process.env.VAAYA_TRANSLATION_MODEL||"google/gemma-4-26b-a4b-it:free"),configured:useTg?tg:vaaya}
    },
    detail:!vaaya?"VAAYA_API_KEY is required for the existing Whisper audio transcription service.":(useTg?(tg?"TranslateGemma endpoint is configured; run a live inference test.":(provider==="translategemma_gradio"?"Set TRANSLATEGEMMA_GRADIO_URL to the Hugging Face Space URL.":"Set TRANSLATEGEMMA_BASE_URL to a running TranslateGemma server.")):"Vaaya API key is configured; run a live audio test to verify inference.")
  });
}
