import { mkdtemp, readFile, writeFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { spawnSync } from "node:child_process";
import { performance } from "node:perf_hooks";

const audioUrl = process.env.AUDIO_TEST_URL;
const syntheticMode = process.env.SYNTHETIC_TEST === "true";
const target = process.env.TARGET_LANGUAGE || "Sinhala";
const server = (process.env.LIVESUB_SERVER_URL || "https://livesub-translation.kavishkaakalanka274.workers.dev").replace(/\/$/, "");
const apiKey = process.env.LIVESUB_API_KEY;
if (!syntheticMode && (!audioUrl || !audioUrl.startsWith("https://"))) throw new Error("A public HTTPS AUDIO_TEST_URL is required unless SYNTHETIC_TEST=true.");
if (!apiKey) throw new Error("Missing LIVESUB_API_KEY GitHub Actions secret.");
if (!server.startsWith("https://")) throw new Error("LIVESUB_SERVER_URL must use HTTPS.");

const work = await mkdtemp(join(tmpdir(), "livesub-cloudflare-audio-test-"));
const run = (args) => {
  const p = spawnSync("ffmpeg", args, { encoding: "utf8", maxBuffer: 10 * 1024 * 1024 });
  if (p.status !== 0) throw new Error((p.stderr || "ffmpeg failed").slice(-2500));
};
const safeText = (s) => String(s || "").replace(/\r/g, "").trim();
const results = [];
async function post(path, body) {
  const response = await fetch(`${server}${path}`, {
    method: "POST",
    headers: { "content-type": "application/json", "accept": "application/json", "X-API-Key": apiKey },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(55000)
  });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(`HTTP ${response.status}: ${safeText(data.detail || "LiveSub request failed").slice(0, 300)}`);
  return data;
}
try {
  const input = join(work, "source-media.wav");
  const pcmPath = join(work, "audio.pcm");
  if (syntheticMode) {
    const sentence = process.env.SYNTHETIC_TEST_TEXT || "Hello, this is a LiveSub automatic test. The train leaves in five minutes. Please wait here and do not open the door.";
    const tts = spawnSync("espeak-ng", ["-v", "en-us", "-s", "145", "-w", input, sentence], { encoding: "utf8" });
    if (tts.status !== 0) throw new Error("Could not create synthetic speech audio: " + (tts.stderr || ""));
  } else {
    const response = await fetch(audioUrl, { signal: AbortSignal.timeout(120000), redirect: "follow" });
    if (!response.ok) throw new Error(`Audio download failed: HTTP ${response.status}`);
    const bytes = Buffer.from(await response.arrayBuffer());
    if (!bytes.length || bytes.length > 100 * 1024 * 1024) throw new Error("Audio must be non-empty and no larger than 100 MB.");
    await writeFile(input, bytes);
  }
  const probe = spawnSync("ffprobe", ["-v","error","-show_entries","format=duration","-of","default=noprint_wrappers=1:nokey=1",input], { encoding: "utf8" });
  if (probe.status !== 0) throw new Error("Could not read media duration. Supply a direct MP4/MP3/WAV/M4A download URL.");
  const duration = Number(probe.stdout.trim());
  if (!Number.isFinite(duration) || duration < 1) throw new Error("Media duration could not be determined.");
  run(["-y","-i",input,"-vn","-ac","1","-ar","16000","-f","s16le",pcmPath]);
  const pcm = await readFile(pcmPath);
  const bytesPerSecond = 16000 * 2;
  const windowBytes = Math.round(4.0 * bytesPerSecond);
  const overlapBytes = Math.round(0.5 * bytesPerSecond);
  let offset = 0;
  let recentContext = [];
  let index = 0;
  while (offset < pcm.length) {
    const end = Math.min(offset + windowBytes, pcm.length);
    const chunk = pcm.subarray(offset, end);
    const chunkSeconds = chunk.length / bytesPerSecond;
    if (chunkSeconds < 1) break;
    index++;
    const started = performance.now();
    const item = { segment: index, start_seconds: Number((offset / bytesPerSecond).toFixed(2)), audio_seconds: Number(chunkSeconds.toFixed(2)) };
    try {
      const asr = await post("/transcribe", {
        audio_base64: chunk.toString("base64"),
        source_language: "auto",
        recent_context: recentContext.slice(-3)
      });
      item.transcript = safeText(asr.recognized_text);
      item.source_language = asr.source_language || "unknown";
      if (!item.transcript) {
        item.status = "NO_SPEECH";
      } else if (!item.source_language || item.source_language === "und") {
        item.status = "FAILED";
        item.error = "Whisper returned text without a detected source language.";
      } else {
        const translated = await post("/translate", {
          text: item.transcript.slice(0, 1200),
          source_language: item.source_language,
          target_language: target,
          recent_context: recentContext.slice(-3)
        });
        item.translation = safeText(translated.translated_text);
        item.translation_model = translated.model || "unknown";
        item.context_supported = translated.context_supported_by_model === true;
        item.status = item.translation ? "TRANSLATED" : "FAILED";
        if (item.transcript && item.translation) {
          recentContext.push(`Source: ${item.transcript}\nTranslation: ${item.translation}`);
          recentContext = recentContext.slice(-3);
        }
      }
      item.latency_ms = Math.round(performance.now() - started);
    } catch (error) {
      item.latency_ms = Math.round(performance.now() - started);
      item.status = "FAILED";
      item.error = safeText(error?.message || error).slice(0, 400);
    }
    results.push(item);
    if (end >= pcm.length) break;
    offset = end - overlapBytes;
  }

  const latencies = results.map(x => x.latency_ms).filter(Number.isFinite).sort((a,b) => a-b);
  const percentile = (p) => latencies.length ? latencies[Math.min(latencies.length - 1, Math.ceil(p * latencies.length) - 1)] : 0;
  const normalized = results.filter(x => x.translation).map(x => x.translation.toLocaleLowerCase().replace(/[^\p{L}\p{N}]+/gu," ").trim());
  const duplicates = normalized.filter((v,i,a) => v && a.indexOf(v) !== i).length;
  const report = {
    created_at: new Date().toISOString(),
    pipeline: "Cloudflare Whisper -> context-aware GLM-4.7-Flash",
    test_mode: syntheticMode ? "synthetic English TTS speech" : "supplied media audio",
    server, target_language: target, media_duration_seconds: Number(duration.toFixed(2)),
    tested_segments: results.length,
    translated_segments: results.filter(x => x.status === "TRANSLATED").length,
    no_speech_segments: results.filter(x => x.status === "NO_SPEECH").length,
    failed_segments: results.filter(x => x.status === "FAILED").length,
    average_latency_ms: latencies.length ? Math.round(latencies.reduce((a,b)=>a+b,0)/latencies.length) : 0,
    p95_latency_ms: percentile(0.95), exact_repeated_translation_count: duplicates,
    limitations: [
      "This tests the Cloudflare server endpoints using the same 4-second overlapping windows as the app.",
      ...(syntheticMode ? ["Synthetic TTS validates connectivity and basic recognition only; it does not validate movie-dialogue accuracy."] : []),
      "It does not run Android internal-audio capture or render the floating overlay.",
      "Missed-speech accuracy and translation quality require a trusted reference transcript and human review; latency alone cannot prove film-level quality."
    ],
    results
  };
  await writeFile("livesub-audio-test-report.json", JSON.stringify(report, null, 2));
  const md = [
    "# LiveSub Cloudflare audio pipeline test",
    `- Pipeline: ${report.pipeline}`,
    `- Target language: ${target}`,
    `- Test mode: ${report.test_mode}`,
    `- Media duration: ${duration.toFixed(1)} seconds`,
    `- Segments: ${report.tested_segments} | translated: ${report.translated_segments} | no speech: ${report.no_speech_segments} | failed: ${report.failed_segments}`,
    `- Average API latency: ${report.average_latency_ms} ms | p95: ${report.p95_latency_ms} ms`,
    `- Exact repeated translations: ${duplicates}`, "",
    ...results.map(x => [
      `## Segment ${x.segment} — ${x.status}`,
      `- Start: ${x.start_seconds}s | Audio: ${x.audio_seconds}s | API latency: ${x.latency_ms ?? "n/a"} ms | Source: ${x.source_language || "n/a"}`,
      x.transcript ? `- Transcript: ${x.transcript}` : "",
      x.translation ? `- Translation: ${x.translation}` : "",
      x.error ? `- Error: ${x.error}` : "", ""
    ].filter(Boolean).join("\n")),
    "", "## Test limits", ...report.limitations.map(x => `- ${x}`)
  ].join("\n");
  await writeFile("livesub-audio-test-report.md", md);
  console.log(md);
  if (report.translated_segments === 0 || report.failed_segments === report.tested_segments) {
    throw new Error("Audio pipeline produced no usable translations; failing the workflow instead of reporting a false success.");
  }
} finally {
  await rm(work, { recursive: true, force: true });
}
