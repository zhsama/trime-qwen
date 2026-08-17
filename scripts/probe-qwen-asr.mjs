#!/usr/bin/env node
/**
 * Tight loop for the 1007 "Model not found (qwen-omni-turbo-realtime-...)" failure.
 *
 * Usage:
 *   DASHSCOPE_API_KEY=sk-... node scripts/probe-qwen-asr.mjs
 *   DASHSCOPE_API_KEY=sk-... node scripts/probe-qwen-asr.mjs --with-model
 *
 * Exit 2 = reproduced the Omni 1007 (red).
 * Exit 0 = got session.created / session.updated (green).
 */
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";

const key = (process.env.DASHSCOPE_API_KEY || "").trim();
if (!key) {
  console.error("DASHSCOPE_API_KEY is required");
  process.exit(1);
}

const withModel = process.argv.includes("--with-model");
const modelInBody = process.argv.includes("--model-in-body");
const waitUpdated = process.argv.includes("--wait-updated");
const transcribeIdx = process.argv.indexOf("--transcribe");
const transcribePath = transcribeIdx >= 0 ? process.argv[transcribeIdx + 1] : null;
const model = "qwen3-asr-flash-realtime";
const base = "wss://dashscope.aliyuncs.com/api-ws/v1/realtime";
const url = withModel ? `${base}?model=${encodeURIComponent(model)}` : base;

const evt = (type, extra = {}) =>
  JSON.stringify({
    event_id: `evt_${randomUUID().replaceAll("-", "").slice(0, 16)}`,
    type,
    ...extra,
  });

const wavToPcm16 = (path) => {
  const buf = readFileSync(path);
  if (buf.toString("ascii", 0, 4) !== "RIFF") return buf;
  let offset = 12;
  while (offset + 8 <= buf.length) {
    const id = buf.toString("ascii", offset, offset + 4);
    const size = buf.readUInt32LE(offset + 4);
    if (id === "data") return buf.subarray(offset + 8, offset + 8 + size);
    offset += 8 + size;
  }
  throw new Error(`no data chunk in ${path}`);
};

const session = {
  modalities: ["text"],
  input_audio_format: "pcm",
  sample_rate: 16000,
  input_audio_transcription: { language: "zh" },
  turn_detection: null,
};
if (modelInBody) session.model = model;

const sessionUpdate = evt("session.update", { session });

console.log(`CONNECT ${url}`);

const ws = new WebSocket(url, {
  headers: {
    Authorization: `Bearer ${key}`,
    "OpenAI-Beta": "realtime=v1",
  },
});

let verdict = "timeout";
let closeCode = null;
let closeReason = "";
const events = [];

const finish = (code) => {
  try {
    ws.close();
  } catch {
    /* ignore */
  }
  process.exit(code);
};

ws.addEventListener("open", () => {
  console.log("OPEN");
  ws.send(sessionUpdate);
});

ws.addEventListener("message", (ev) => {
  const text = String(ev.data);
  let parsed = {};
  let type = "raw";
  try {
    parsed = JSON.parse(text);
    type = parsed.type || "raw";
  } catch {
    /* keep raw */
  }
  events.push(type);
  const sessionModel = parsed.session?.model;
  const preview = parsed.text || parsed.transcript || parsed.message || "";
  console.log(
    `EVENT ${type}${sessionModel ? ` model=${sessionModel}` : ""}${preview ? ` ${JSON.stringify(preview)}` : ""}`,
  );
  if (type === "error") {
    console.log(`ERROR_BODY ${text.slice(0, 800)}`);
  }
  if (transcribePath && type === "session.updated") {
    const pcm = wavToPcm16(transcribePath);
    console.log(`SEND pcm ${pcm.length} bytes`);
    const frame = 640;
    for (let i = 0; i < pcm.length; i += frame) {
      ws.send(evt("input_audio_buffer.append", { audio: pcm.subarray(i, i + frame).toString("base64") }));
    }
    ws.send(evt("input_audio_buffer.commit"));
    ws.send(evt("session.finish"));
    return;
  }
  if (transcribePath && type === "conversation.item.input_audio_transcription.completed") {
    const transcript = String(parsed.transcript || "").trim();
    if (transcript) {
      verdict = "ok";
      console.log(`VERDICT green: transcript=${JSON.stringify(transcript)}`);
      finish(0);
    } else {
      console.log("empty transcript, keep waiting");
    }
    return;
  }
  if (waitUpdated && !transcribePath) {
    if (type === "session.updated") {
      verdict = "ok";
      console.log("VERDICT green: session.updated");
      finish(0);
    }
    return;
  }
  if (!transcribePath && !waitUpdated && (type === "session.created" || type === "session.updated")) {
    verdict = "ok";
    console.log("VERDICT green: session handshake ok");
    finish(0);
  }
});

ws.addEventListener("close", (ev) => {
  closeCode = ev.code;
  closeReason = ev.reason || "";
  console.log(`CLOSE ${closeCode} ${closeReason}`);
  if (/qwen-omni-turbo-realtime/i.test(closeReason) || closeCode === 1007) {
    verdict = "omni-1007";
    console.log("VERDICT red: Omni default model (1007)");
    finish(2);
  }
  if (verdict !== "ok") {
    console.log(`VERDICT fail: closed before session ready events=${events.join(",")}`);
    finish(3);
  }
});

ws.addEventListener("error", (ev) => {
  console.log(`WS_ERROR ${ev.message || ev.error || ev}`);
});

setTimeout(() => {
  console.log(`VERDICT timeout events=${events.join(",")} close=${closeCode} ${closeReason}`);
  finish(4);
}, transcribePath ? 20000 : 8000);
