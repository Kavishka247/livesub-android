import { mkdtemp, readFile, writeFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { spawnSync } from "node:child_process";
import { performance } from "node:perf_hooks";

const apiKey = process.env.GEMINI_API_KEY;
const audioUrl = process.env.AUDIO_TEST_URL;
const target = process.env.TARGET_LANGUAGE || "Sinhala";
if (!apiKey) throw new Error("Missing GitHub Actions secret GEMINI_API_KEY.");
if (!audioUrl || !audioUrl.startsWith("https://")) throw new Error("A public HTTPS AUDIO_TEST_URL is required.");
const work = await mkdtemp(join(tmpdir(), "livesub-audio-"));
const run = (args) => {
  const p = spawnSync("ffmpeg", args, { encoding: "utf8", maxBuffer: 10 * 1024 * 1024 });
  if (p.status !== 0) throw new Error((p.stderr || "ffmpeg failed").slice(-3000));
};
const safeText = (s) => String(s || "").replace(/\r/g, "").trim();
const results = [];
try {
  const response = await fetch(audioUrl, { signal: AbortSignal.timeout(120000) });
  if (!response.ok) throw new Error(`Audio download failed: HTTP ${response.status}`);
  const bytes = Buffer.from(await response.arrayBuffer());
  if (!bytes.length || bytes.length > 100 * 1024 * 1024) throw new Error("Audio must be non-empty and no larger than 100 MB.");
  const input = join(work, "source-audio");
  await writeFile(input, bytes);
  const probe = spawnSync("ffprobe", ["-v","error","-show_entries","format=duration","-of","default=noprint_wrappers=1:nokey=1",input], {encoding:"utf8"});
  if (probe.status !== 0) throw new Error("Could not read audio duration/format.");
  const duration = Number(probe.stdout.trim());
  if (!Number.isFinite(duration) || duration < 1) throw new Error("Audio duration could not be determined.");
  const starts = [];
  for (let t=0; t<duration; t+=19.5) starts.push(Number(t.toFixed(1)));
  let recentContext = [];
  for (let i=0;i<starts.length;i++) {
    const wavPath = join(work, `segment-${i+1}.wav`);
    run(["-y","-ss",String(starts[i]),"-i",input,"-t","20","-vn","-ac","1","-ar","16000","-c:a","pcm_s16le",wavPath]);
    const wav = await readFile(wavPath);
    const prompt = `Act as a professional film subtitle translator. Listen to the entire audio segment, automatically identify the spoken source language, and translate every intelligible spoken line into ${target}. Detect the source language automatically. Do not omit short replies. Do not invent words. Preserve meaning, tone, names and order. Write natural concise film subtitles, with sensible punctuation and at most two short lines per cue. The first half-second may overlap the previous segment: do not repeat already translated words, but do not omit new speech. Recent subtitle context: ${JSON.stringify(recentContext)}. Return only subtitle lines. If no intelligible speech, return exactly [NO_SPEECH].`;
    const models = ["gemini-3.8-flash","gemini-3.5-flash-lite"];
    let result = {segment:i+1,start_seconds:starts[i],duration_seconds:Math.min(20,Math.max(0,duration-starts[i]))};
    let completed = false;
    for (const model of models) {
      const t0 = performance.now();
      try {
        const r = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent`, {
          method:"POST", headers:{"content-type":"application/json","x-goog-api-key":apiKey},
          body:JSON.stringify({contents:[{role:"user",parts:[{text:prompt},{inlineData:{mimeType:"audio/wav",data:wav.toString("base64")}}]}],generationConfig:{temperature:0.1,maxOutputTokens:512}}),
          signal:AbortSignal.timeout(60000)
        });
        const elapsed = Math.round(performance.now()-t0);
        const body = await r.json().catch(()=>({}));
        if (!r.ok) {
          result.last_error = `HTTP ${r.status}: ${JSON.stringify(body).slice(0,500)}`;
          result.latency_ms = elapsed;
          if ([404,429,503].includes(r.status)) continue;
          break;
        }
        const text = safeText(body?.candidates?.[0]?.content?.parts?.map(p=>p.text||"").join(""));
        if (!text) { result.last_error = `Gemini model ${model} returned an empty result`; result.latency_ms = elapsed; continue; }
        result.model = model; result.latency_ms = elapsed; result.translation = text;
        result.speech_detected = text !== "[NO_SPEECH]";
        completed = true; break;
      } catch (e) {
        result.last_error = String(e).slice(0,500);
        result.latency_ms = Math.round(performance.now()-t0);
      }
    }
    if (!completed && !result.translation) result.status = "FAILED";
    else result.status = result.speech_detected ? "TRANSLATED" : "NO_SPEECH";
    results.push(result);
    if (result.translation && result.translation !== "[NO_SPEECH]") recentContext = [...recentContext, result.translation].slice(-3);
    await new Promise(resolve => setTimeout(resolve, 4200));
  }
  const report = {
    created_at:new Date().toISOString(), target_language:target, audio_duration_seconds:duration,
    tested_segments:results.length, translated_segments:results.filter(x=>x.status==="TRANSLATED").length,
    no_speech_segments:results.filter(x=>x.status==="NO_SPEECH").length,
    failed_segments:results.filter(x=>x.status==="FAILED").length,
    average_latency_ms:Math.round(results.filter(x=>x.latency_ms).reduce((a,x)=>a+x.latency_ms,0)/(results.filter(x=>x.latency_ms).length||1)),
    results
  };
  await writeFile("livesub-audio-test-report.json", JSON.stringify(report,null,2));
  const md = [
    "# LiveSub audio translation test",
    `- Target: ${target}`,
    `- Audio duration: ${duration.toFixed(1)} seconds`,
    `- Segments: ${report.tested_segments}`,
    `- Translated: ${report.translated_segments}; no speech: ${report.no_speech_segments}; failed: ${report.failed_segments}`,
    `- Average response time: ${report.average_latency_ms} ms`,
    "",
    ...results.map(x=>[
      `## Segment ${x.segment} — ${x.status}`,
      `- Start: ${x.start_seconds}s | Latency: ${x.latency_ms ?? "n/a"} ms | Model: ${x.model ?? "n/a"}`,
      x.translation ? x.translation : `Error: ${x.last_error || "No output"}`,
      ""
    ].join("\n"))
  ].join("\n");
  await writeFile("livesub-audio-test-report.md", md);
  console.log(md);
} finally {
  await rm(work,{recursive:true,force:true});
}
