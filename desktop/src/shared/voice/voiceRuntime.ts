import type { VoiceProfile } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { Provider } from "@/api/types";

function voiceProfileToProvider(profile: VoiceProfile): Provider {
  return {
    id: profile.id,
    name: profile.name || profile.protocol,
    // 专用语音渠道的 Provider 均按标准 OpenAI 载体封装（实际协议由 protocol 字段路由，避免 Gemini 被后端误判为普通 Google 聊天源）
    type: "OpenAI",
    baseUrl: profile.baseUrl || "",
    apiKey: profile.apiKey || "",
    path: profile.path || "",
    enabled: true,
    kind: "VOICE",
    thinkingPassback: false,
    protocolConfig: "",
  };
}

function bytesToBase64(bytes: Uint8Array): string {
  let bin = "";
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    bin += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(bin);
}

/** 将浏览器录制的音频 Blob 统一解码并重封装为标准 16-bit mono WAV Base64，兼容全部 ASR 协议。 */
export async function encodeAudioBlobToWavBase64(blob: Blob): Promise<string> {
  const buf = await blob.arrayBuffer();
  const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
  if (!AudioCtx) {
    return bytesToBase64(new Uint8Array(buf));
  }
  const ctx = new AudioCtx();
  try {
    const decoded = await ctx.decodeAudioData(buf.slice(0));
    const sampleRate = decoded.sampleRate;
    const pcm = decoded.getChannelData(0);
    const dataBytes = pcm.length * 2;
    const out = new ArrayBuffer(44 + dataBytes);
    const view = new DataView(out);
    const writeAscii = (off: number, s: string) => {
      for (let i = 0; i < s.length; i++) view.setUint8(off + i, s.charCodeAt(i));
    };
    writeAscii(0, "RIFF");
    view.setUint32(4, 36 + dataBytes, true);
    writeAscii(8, "WAVE");
    writeAscii(12, "fmt ");
    view.setUint32(16, 16, true);
    view.setUint16(20, 1, true);
    view.setUint16(22, 1, true);
    view.setUint32(24, sampleRate, true);
    view.setUint32(28, sampleRate * 2, true);
    view.setUint16(32, 2, true);
    view.setUint16(34, 16, true);
    writeAscii(36, "data");
    view.setUint32(40, dataBytes, true);
    let offset = 44;
    for (let i = 0; i < pcm.length; i++) {
      const clamped = Math.max(-1, Math.min(1, pcm[i]));
      view.setInt16(offset, clamped < 0 ? clamped * 0x8000 : clamped * 0x7fff, true);
      offset += 2;
    }
    return bytesToBase64(new Uint8Array(out));
  } catch {
    return bytesToBase64(new Uint8Array(buf));
  } finally {
    await ctx.close().catch(() => { /* audio context teardown */ });
  }
}

export interface ActiveVoiceRecorder {
  stopAndTranscribe: () => Promise<string>;
  cancel: () => void;
}

/** 启动麦克风录音并返回一个可随时结束转写的句柄。 */
export async function startVoiceRecording(client: MioBackendClient): Promise<ActiveVoiceRecorder> {
  const profiles = await client.listVoiceProfiles();
  const asr = profiles.find((p) => p.kind === "ASR" && p.enabled);
  if (!asr) {
    throw new Error("尚未启用语音识别（ASR）渠道，请先在「设置 → 提供商 → 语音识别」中配置并启用。");
  }
  if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === "undefined") {
    throw new Error("当前运行环境不支持麦克风录音。");
  }
  const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
  const stopTracks = () => {
    for (const track of stream.getTracks()) track.stop();
  };

  let recorder: MediaRecorder;
  const chunks: Blob[] = [];
  try {
    recorder = new MediaRecorder(stream);
    recorder.ondataavailable = (ev) => {
      if (ev.data.size > 0) chunks.push(ev.data);
    };
    recorder.start();
  } catch (err) {
    stopTracks();
    throw err;
  }

  return {
    cancel() {
      try {
        if (recorder.state !== "inactive") recorder.stop();
      } catch {
        // 忽略已异常结束的录音器状态
      } finally {
        stopTracks();
      }
    },
    async stopAndTranscribe(): Promise<string> {
      try {
        const blob = await new Promise<Blob>((resolve, reject) => {
          if (recorder.state === "inactive") {
            resolve(new Blob(chunks, { type: recorder.mimeType || "audio/webm" }));
            return;
          }
          let settled = false;
          recorder.onstop = () => {
            if (settled) return;
            settled = true;
            resolve(new Blob(chunks, { type: recorder.mimeType || "audio/webm" }));
          };
          recorder.onerror = (ev) => {
            if (settled) return;
            settled = true;
            const recErr = (ev as { error?: unknown })?.error;
            reject(recErr instanceof Error ? recErr : new Error("麦克风录音异常中断"));
          };
          try {
            recorder.stop();
          } catch (err) {
            if (!settled) {
              settled = true;
              reject(err instanceof Error ? err : new Error(String(err)));
            }
          }
        });
        if (blob.size === 0) return "";
        const audioBase64 = await encodeAudioBlobToWavBase64(blob);
        return await client.transcribeAsr({
          provider: voiceProfileToProvider(asr),
          modelName: asr.model || (asr.protocol === "OpenAICompat" ? "whisper-1" : ""),
          audioBase64,
          fileName: "recording.wav",
          protocol: asr.protocol || "OpenAICompat",
        });
      } finally {
        stopTracks();
      }
    },
  };
}

interface ActiveSpeechHandle {
  stop: () => void;
  onEnd?: () => void;
}

let activeSpeech: ActiveSpeechHandle | null = null;
let speechGen = 0;

export function stopActiveSpeech() {
  speechGen += 1;
  if (!activeSpeech) return;
  const handle = activeSpeech;
  activeSpeech = null;
  handle.stop();
  handle.onEnd?.();
}

const STREAM_PCM_PROTOCOLS = new Set(["MiMo", "Gemini", "OpenAICompat"]);
const STREAM_PCM_RATE = 24_000;

function audioMimeForFormat(fmt: string): string {
  switch (fmt.trim().toLowerCase()) {
    case "wav":
      return "audio/wav";
    case "opus":
      return "audio/opus";
    case "flac":
      return "audio/flac";
    case "aac":
      return "audio/aac";
    case "ogg":
      return "audio/ogg";
    default:
      return "audio/mpeg";
  }
}

async function playStreamingPcm(
  stream: ReadableStream<Uint8Array>,
  controller: AbortController,
  gen: number,
  onEnd?: () => void,
  prewarmedCtx?: AudioContext | null,
): Promise<boolean> {
  const abortStream = () => {
    controller.abort();
    void stream.cancel().catch(() => { /* audio stream teardown */ });
  };
  const AudioCtx =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
  if (!prewarmedCtx && !AudioCtx) {
    abortStream();
    return false;
  }
  let ctx: AudioContext;
  try {
    ctx = prewarmedCtx ?? new AudioCtx({ sampleRate: STREAM_PCM_RATE });
  } catch {
    abortStream();
    return false;
  }
  const closeCtx = () => {
    void ctx.close().catch(() => { /* audio context teardown */ });
  };
  if (gen !== speechGen) {
    closeCtx();
    abortStream();
    return false;
  }
  const sources = new Set<AudioBufferSourceNode>();
  let reader: ReadableStreamDefaultReader<Uint8Array> | null = null;
  let stopped = false;
  let scheduledAny = false;
  let streamFinished = false;
  let nextStart = 0;
  let leftoverByte: number | null = null;

  activeSpeech = {
    onEnd,
    stop: () => {
      stopped = true;
      controller.abort();
      if (reader) {
        void reader.cancel().catch(() => { /* audio reader teardown */ });
      } else {
        void stream.cancel().catch(() => { /* audio stream teardown */ });
      }
      for (const s of sources) {
        try {
          s.stop();
        } catch {
          // ignore already stopped source
        }
      }
      sources.clear();
      closeCtx();
    },
  };

  if (ctx.state === "suspended") {
    await ctx.resume().catch(() => { /* autoplay policy best-effort resume */ });
  }
  if (stopped || gen !== speechGen) {
    closeCtx();
    abortStream();
    return false;
  }
  try {
    reader = stream.getReader();
  } catch {
    closeCtx();
    abortStream();
    if (gen === speechGen) activeSpeech = null;
    return false;
  }

  try {
    while (!stopped && gen === speechGen) {
      const { done, value } = await reader.read();
      if (done || stopped || gen !== speechGen) break;
      if (!value || value.byteLength === 0) continue;
      let bytes = value;
      if (leftoverByte !== null) {
        const merged = new Uint8Array(value.byteLength + 1);
        merged[0] = leftoverByte;
        merged.set(value, 1);
        bytes = merged;
        leftoverByte = null;
      }
      if (bytes.byteLength % 2 === 1) {
        leftoverByte = bytes[bytes.byteLength - 1];
        bytes = bytes.subarray(0, bytes.byteLength - 1);
      }
      const sampleCount = bytes.byteLength / 2;
      if (sampleCount === 0) continue;
      const buf = ctx.createBuffer(1, sampleCount, STREAM_PCM_RATE);
      const ch = buf.getChannelData(0);
      const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
      for (let i = 0; i < sampleCount; i++) {
        ch[i] = view.getInt16(i * 2, true) / 32768;
      }
      const src = ctx.createBufferSource();
      src.buffer = buf;
      src.connect(ctx.destination);
      const startAt = Math.max(ctx.currentTime + 0.02, nextStart);
      sources.add(src);
      src.onended = () => {
        sources.delete(src);
        if (streamFinished && sources.size === 0 && !stopped && gen === speechGen) {
          stopActiveSpeech();
        }
      };
      src.start(startAt);
      nextStart = startAt + buf.duration;
      scheduledAny = true;
    }
    if (!scheduledAny) {
      controller.abort();
      void reader.cancel().catch(() => { /* audio reader teardown */ });
      closeCtx();
      if (gen === speechGen) {
        activeSpeech = null;
      }
      return false;
    }
    streamFinished = true;
    if (sources.size === 0 && !stopped && gen === speechGen) {
      stopActiveSpeech();
    }
    return true;
  } catch {
    controller.abort();
    void reader.cancel().catch(() => { /* audio reader teardown */ });
    if (!scheduledAny) {
      closeCtx();
      if (gen === speechGen) {
        activeSpeech = null;
      }
      return false;
    }
    if (gen === speechGen) stopActiveSpeech();
    else closeCtx();
    return scheduledAny;
  }
}

/** 朗读文本（使用当前启用的 TTS 渠道合成音频并在本机播放；支持流式 PCM 低延迟播报）。 */
export async function speakMessageText(
  client: MioBackendClient,
  text: string,
  onEnd?: () => void,
): Promise<void> {
  let endNotified = false;
  const notifyEndOnce = () => {
    if (endNotified) return;
    endNotified = true;
    onEnd?.();
  };

  const cleaned = text.trim();
  if (!cleaned) {
    notifyEndOnce();
    return;
  }

  stopActiveSpeech();
  const gen = speechGen;
  const prepController = new AbortController();

  // 同步在用户点击手势栈内预热 AudioContext 与 Audio 实例，防止 iOS Safari 跨 await 自动播放拦截
  let prewarmedCtx: AudioContext | null = null;
  let prewarmedAudio: HTMLAudioElement | null = null;
  if (typeof window !== "undefined") {
    const AudioCtx =
      window.AudioContext ||
      (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (AudioCtx) {
      try {
        prewarmedCtx = new AudioCtx({ sampleRate: STREAM_PCM_RATE });
        if (prewarmedCtx.state === "suspended") {
          void prewarmedCtx.resume().catch(() => { /* autoplay prewarm best-effort */ });
        }
      } catch {
        prewarmedCtx = null;
      }
    }
    if (typeof Audio !== "undefined") {
      try {
        prewarmedAudio = new Audio();
        prewarmedAudio.preload = "auto";
      } catch {
        prewarmedAudio = null;
      }
    }
  }
  const disposeUnusedPrewarm = () => {
    if (prewarmedCtx) {
      const ctx = prewarmedCtx;
      prewarmedCtx = null;
      void ctx.close().catch(() => { /* audio context teardown */ });
    }
  };
  const registerPrepHandle = () => {
    activeSpeech = {
      onEnd: notifyEndOnce,
      stop: () => {
        prepController.abort();
        disposeUnusedPrewarm();
      },
    };
  };
  registerPrepHandle();

  let handedOffToPlayback = false;
  let playStartFailed = false;
  try {
    const profiles = await client.listVoiceProfiles();
    if (gen !== speechGen) {
      disposeUnusedPrewarm();
      notifyEndOnce();
      return;
    }
    const tts = profiles.find((p) => p.kind === "TTS" && p.enabled);
    if (!tts) {
      disposeUnusedPrewarm();
      throw new Error("尚未启用语音合成（TTS）渠道，请先在「设置 → 提供商 → 语音合成」中配置并启用。");
    }
    const protocol = tts.protocol || "OpenAICompat";
    const fmt = tts.format || "mp3";
    const req = {
      provider: voiceProfileToProvider(tts),
      modelName: tts.model || (protocol === "OpenAICompat" ? "tts-1" : ""),
      voice: tts.voice || (protocol === "OpenAICompat" ? "alloy" : ""),
      text: cleaned.slice(0, tts.maxCharsPerSegment || 3000),
      responseFormat: fmt,
      protocol,
      instruction: tts.instruction || "",
    };

    if (tts.ttsPlaybackMode === "Streaming" && STREAM_PCM_PROTOCOLS.has(protocol)) {
      const controller = new AbortController();
      activeSpeech = {
        onEnd: notifyEndOnce,
        stop: () => {
          prepController.abort();
          controller.abort();
          disposeUnusedPrewarm();
        },
      };
      try {
        const stream = await client.streamTtsPcm(req, controller.signal);
        if (gen !== speechGen) {
          controller.abort();
          disposeUnusedPrewarm();
          if (stream) void stream.cancel().catch(() => { /* audio stream teardown */ });
          notifyEndOnce();
          return;
        }
        if (stream) {
          const ctxToUse = prewarmedCtx;
          prewarmedCtx = null;
          const played = await playStreamingPcm(stream, controller, gen, notifyEndOnce, ctxToUse);
          if (played) {
            handedOffToPlayback = true;
            return;
          }
          if (gen !== speechGen) {
            notifyEndOnce();
            return;
          }
          registerPrepHandle();
        }
      } catch {
        if (gen !== speechGen) {
          disposeUnusedPrewarm();
          notifyEndOnce();
          return;
        }
        registerPrepHandle();
        // 回退至整段合成播报
      }
    }

    disposeUnusedPrewarm();
    const blob = await client.synthesizeTts(req);
    if (gen !== speechGen) {
      notifyEndOnce();
      return;
    }
    const mime = audioMimeForFormat(fmt);
    const typedBlob =
      blob.type && blob.type !== "application/octet-stream" ? blob : new Blob([blob], { type: mime });
    const url = URL.createObjectURL(typedBlob);
    const audio = prewarmedAudio ?? new Audio();
    audio.src = url;
    activeSpeech = {
      onEnd: notifyEndOnce,
      stop: () => {
        audio.pause();
        URL.revokeObjectURL(url);
      },
    };
    handedOffToPlayback = true;
    audio.onended = () => {
      if (gen === speechGen) stopActiveSpeech();
    };
    audio.onerror = () => {
      if (gen === speechGen) stopActiveSpeech();
    };
    try {
      await audio.play();
    } catch (err) {
      if (gen === speechGen) {
        playStartFailed = true;
        stopActiveSpeech();
      }
      notifyEndOnce();
      throw err;
    }
  } catch (err) {
    disposeUnusedPrewarm();
    if (!playStartFailed && gen !== speechGen) {
      notifyEndOnce();
      return;
    }
    if (!handedOffToPlayback) {
      if (activeSpeech?.onEnd === notifyEndOnce) {
        activeSpeech = null;
      }
      notifyEndOnce();
    }
    throw err;
  }
}
