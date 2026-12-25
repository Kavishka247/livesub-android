import { mkdtemp, readFile, writeFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { spawnSync } from "node:child_process";
import { performance } from "node:perf_hooks";

const audioUrl = process.env.AUDIO_TEST_URL;
const syntheticMode = process.env.SYNTHETIC_TEST === "true";
const target = process.env.TARGET_LANGUAGE || "Sinhala";
const server = (process.env.LIVESUB_SERVER_URL || "https://livesub-translation.vercel.app/api").replace(/\/$/, "");
const apiKey = process.env.LIVESUB_API_KEY;
if (!syntheticMode && (!audioUrl || !audioUrl.startsWith("https://"))) throw new Error("A public HTTPS AUDIO_TEST_URL is required unless SYNTHETIC_TEST=true.");
if (!apiKey) throw new Error("Missing LIVESUB_API_KEY GitHub Actions secret.");
if (!server.startsWith("https://")) throw new Error("LIVESUB_SERVER_URL must use HTTPS.");

const work = await mkdtemp(join(tmpdir(), "livesub-real-pipeline-"));
const run = (args) => {
  const p = spawnSync("ffmpeg", args, { encoding: "utf8", maxBuffer: 10 * 1024 * 1024 });
  if (p.status !== 0) throw new Error((p.stderr || "ffmpeg failed").slice(-2500));
};
const safeText = (s) => String(s || "").replace(/\r/g, "").trim();
const results = [];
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
  const windowBytes = Math.round(1.8 * bytesPerSecond);
  const overlapBytes = Math.round(0.25 * bytesPerSecond);
  let offset = 0;
  let recentContext = [];
  let index = 0;
  while (offset < pcm.length) {
    const end = Math.min(offset + windowBytes, pcm.length);
    const chunk = pcm.subarray(offset, end);
    const chunkSeconds = chunk.length / bytesPerSecond;
    if (chunkSeconds < 1) break; // Match the app's final-window minimum.
    index++;
    const started = performance.now();
    const item = {
      segment: index,
      start_seconds: Number((offset / bytesPerSecond).toFixed(2)),
      audio_seconds: Number(chunkSeconds.toFixed(2))
    };
    try {
      const r = await fetch(`${server}/audio-translate`, {
        method: "POST",
        headers: {
          "content-type": "application/json",
          "accept": "application/json",
          "X-API-Key": apiKey
        },
        body: JSON.stringify({
          audio_base64: chunk.toString("base64"),
          target_language: target,
          source_language: "auto",
          recent_context: recentContext.slice(-3)
        }),
        signal: AbortSignal.timeout(55000)
      });
      item.latency_ms = Math.round(performance.now() - started);
      const body = await r.json().catch(() => ({}));
      if (!r.ok) {
        item.status = "FAILED";
        item.http_status = r.status;
        item.error = safeText(body.detail || body.error || "Audio translation request failed").slice(0, 400);
      } else {
        item.status = body.speech_detected === false ? "NO_SPEECH" : "TRANSLATED";
        item.source_language = body.source_language || "unknown";
        item.transcript = safeText(body.transcript);
        item.translation = safeText(body.translated_text);
        if (item.transcript || item.translation) {
          recentContext.push(`Source: ${item.transcript}\nTranslation: ${item.translation}`);
          recentContext = recentContext.slice(-3);
        }
      }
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
    pipeline: "LiveSub production audio-translate endpoint (Vaaya Whisper + configured translation model)",
    test_mode: syntheticMode ? "synthetic English TTS speech" : "supplied media audio",
    server,
    target_language: target,
    media_duration_seconds: Number(duration.toFixed(2)),
    tested_segments: results.length,
    translated_segments: results.filter(x => x.status === "TRANSLATED").length,
    no_speech_segments: results.filter(x => x.status === "NO_SPEECH").length,
    failed_segments: results.filter(x => x.status === "FAILED").length,
    average_latency_ms: latencies.length ? Math.round(latencies.reduce((a,b)=>a+b,0)/latencies.length) : 0,
    p95_latency_ms: percentile(0.95),
    exact_repeated_translation_count: duplicates,
    limitations: [
      "This tests the same server API and 1.8-second overlapping audio windows used by LiveSub.",
    ...(syntheticMode ? ["Synthetic TTS speech tests connectivity and basic recognition only; it does not validate movie-dialogue accuracy."] : []),
      "It does not run the Android app, capture Android internal audio, or render the floating overlay.",
      "Missed-speech accuracy requires a trusted reference transcript; response timing alone cannot prove that no dialogue was missed."
    ],
    results
  };
  await writeFile("livesub-audio-test-report.json", JSON.stringify(report, null, 2));
  const md = [
    "# LiveSub real-pipeline audio test",
    `- Pipeline: ${report.pipeline}`,
    `- Target language: ${target}`,
    `- Test mode: ${report.test_mode}`,
    `- Media duration: ${duration.toFixed(1)} seconds`,
    `- Segments: ${report.tested_segments} | translated: ${report.translated_segments} | no speech: ${report.no_speech_segments} | failed: ${report.failed_segments}`,
    `- Average API latency: ${report.average_latency_ms} ms | p95: ${report.p95_latency_ms} ms`,
    `- Exact repeated translations: ${duplicates}`,
    "",
    ...results.map(x => [
      `## Segment ${x.segment} — ${x.status}`,
      `- Start: ${x.start_seconds}s | Audio: ${x.audio_seconds}s | API latency: ${x.latency_ms ?? "n/a"} ms | Source: ${x.source_language || "n/a"}`,
      x.transcript ? `- Transcript: ${x.transcript}` : "",
      x.translation ? `- Translation: ${x.translation}` : "",
      x.error ? `- Error: HTTP ${x.http_status || "n/a"} — ${x.error}` : "",
      ""
    ].filter(Boolean).join("\n")),
    "",
    "## Test limits",
    ...report.limitations.map(x => `- ${x}`)
  ].join("\n");
  await writeFile("livesub-audio-test-report.md", md);
  console.log(md);
} finally {
  await rm(work, { recursive: true, force: true });
}
