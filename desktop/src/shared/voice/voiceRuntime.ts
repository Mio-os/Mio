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
    await ctx.close().catch(() => {});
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
  const recorder = new MediaRecorder(stream);
  const chunks: Blob[] = [];
  recorder.ondataavailable = (ev) => {
    if (ev.data.size > 0) chunks.push(ev.data);
  };
  recorder.start();

  const stopTracks = () => {
    for (const track of stream.getTracks()) track.stop();
  };

  return {
    cancel() {
      if (recorder.state !== "inactive") recorder.stop();
      stopTracks();
    },
    async stopAndTranscribe(): Promise<string> {
      const blob = await new Promise<Blob>((resolve) => {
        if (recorder.state === "inactive") {
          resolve(new Blob(chunks, { type: recorder.mimeType || "audio/webm" }));
          return;
        }
        recorder.onstop = () => {
          resolve(new Blob(chunks, { type: recorder.mimeType || "audio/webm" }));
        };
        recorder.stop();
      });
      stopTracks();
      if (blob.size === 0) return "";
      const audioBase64 = await encodeAudioBlobToWavBase64(blob);
      return await client.transcribeAsr({
        provider: voiceProfileToProvider(asr),
        modelName: asr.model || "whisper-1",
        audioBase64,
        fileName: "recording.wav",
        protocol: asr.protocol || "OpenAICompat",
      });
    },
  };
}

let activeAudio: { audio: HTMLAudioElement; url: string; onEnd?: () => void } | null = null;
let speechGen = 0;

export function stopActiveSpeech() {
  speechGen += 1;
  if (!activeAudio) return;
  activeAudio.audio.pause();
  URL.revokeObjectURL(activeAudio.url);
  const cb = activeAudio.onEnd;
  activeAudio = null;
  cb?.();
}

/** 朗读文本（使用当前启用的 TTS 渠道合成音频并在本机播放）。 */
export async function speakMessageText(
  client: MioBackendClient,
  text: string,
  onEnd?: () => void,
): Promise<void> {
  const cleaned = text.trim();
  if (!cleaned) return;
  stopActiveSpeech();
  const gen = speechGen;
  const profiles = await client.listVoiceProfiles();
  if (gen !== speechGen) return;
  const tts = profiles.find((p) => p.kind === "TTS" && p.enabled);
  if (!tts) {
    throw new Error("尚未启用语音合成（TTS）渠道，请先在「设置 → 提供商 → 语音合成」中配置并启用。");
  }
  const fmt = tts.format || "mp3";
  const blob = await client.synthesizeTts({
    provider: voiceProfileToProvider(tts),
    modelName: tts.model || "tts-1",
    voice: tts.voice || "alloy",
    text: cleaned.slice(0, tts.maxCharsPerSegment || 3000),
    responseFormat: fmt,
    protocol: tts.protocol || "OpenAICompat",
    instruction: tts.instruction || "",
  });
  if (gen !== speechGen) return;
  const mime = fmt === "wav" ? "audio/wav" : fmt === "ogg" ? "audio/ogg" : "audio/mpeg";
  const typedBlob = blob.type && blob.type !== "application/octet-stream" ? blob : new Blob([blob], { type: mime });
  const url = URL.createObjectURL(typedBlob);
  const audio = new Audio(url);
  activeAudio = { audio, url, onEnd };
  audio.onended = () => {
    if (gen === speechGen) stopActiveSpeech();
  };
  audio.onerror = () => {
    if (gen === speechGen) stopActiveSpeech();
  };
  try {
    await audio.play();
  } catch (err) {
    if (gen === speechGen) stopActiveSpeech();
    throw err;
  }
}
