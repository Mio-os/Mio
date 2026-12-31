// Telegram Bot 插件 v4.0.0（统一信号灯驱动，基于 Mio 全量宿主 API）
// - on_start：自动获取 Bot 身份并向 Telegram 注册官方 / 命令菜单
// - 远程操控：/start /new /stop /compact /retry /model /status /assistant /id /sync /help + 运行中智能插话（mio.agent.steer）
// - 多模态入站：图片（photo/原图/静态贴纸）、多图相册合并、引用回复上下文、文本与二进制文件、内置 ASR 语音识别
// - 统一信号灯出站：output.ready 逐批回复与成品/文档回发、绑定会话自动化回复自动同步、turn.before/tool.before 刷新 typing 状态、可选 TTS 语音条与 AI 主动推送工具

const MAX_TEXT_LEN = 4000;
const GROUP_BUFFER_LIMIT = 30;
const NO_REPLY_MARKER = "NO_REPLY";
const TEXT_DOC_MAX_BYTES = 65536;
const TEXT_DOC_EXCERPT_LEN = 8000;
const MAX_AUDIO_BYTES = 10 * 1024 * 1024;
const MAX_RUN_RECEIPTS = 128;
const TYPING_THROTTLE_MS = 4000;
const TEXT_EXT_RE = /\.(txt|md|markdown|json|csv|tsv|log|py|js|ts|jsx|tsx|kt|kts|java|c|cpp|h|hpp|go|rs|xml|yaml|yml|toml|ini|conf|sh|sql|html|css)$/i;
const KV_OFFSET = "tg_offset";
const KV_BOT_USER = "tg_bot_username";
const KV_CMD_SIG = "tg_cmd_sig";
const KV_ROUTES = "tg_routes_v2";
const KV_GROUP_BUF = "tg_group_buf_v2";
const KV_DELIVERY = "tg_delivery_v1";
const KV_TYPING_TS = "tg_typing_ts_v1";

const PRIVATE_COMMANDS = [
  { command: "start", description: "连接并立即创建 Mio 会话" },
  { command: "new", description: "新建全新 Mio 会话" },
  { command: "stop", description: "停止当前正在生成的回复" },
  { command: "retry", description: "重新生成上一条回复" },
  { command: "compact", description: "压缩当前会话上下文" },
  { command: "model", description: "查看或切换当前会话模型" },
  { command: "assistant", description: "查看或切换默认绑定助手" },
  { command: "status", description: "查看当前会话与运行状态" },
  { command: "id", description: "查看当前会话 Chat ID" },
  { command: "sync", description: "重新同步官方命令菜单" },
  { command: "help", description: "查看可用指令说明" },
];

const GROUP_COMMANDS = [
  { command: "new", description: "重置本群/话题 Mio 会话" },
  { command: "stop", description: "停止当前正在生成的回复" },
  { command: "retry", description: "重新生成上一条回复" },
  { command: "compact", description: "压缩当前会话上下文" },
  { command: "model", description: "查看或切换当前会话模型" },
  { command: "status", description: "查看当前会话与运行状态" },
  { command: "id", description: "查看当前群组与话题 ID" },
  { command: "sync", description: "重新同步官方命令菜单" },
  { command: "help", description: "查看可用指令说明" },
];

const trimStr = (v) => (v === undefined || v === null ? "" : String(v).trim());

async function getConfig() {
  const all = await mio.config.all();
  const token = trimStr(all.bot_token);
  if (!token) throw new Error("未配置 Telegram Bot Token");
  const apiBase = (trimStr(all.api_base) || "https://api.telegram.org").replace(/\/+$/, "");
  const assistantId = trimStr(all.assistant_id);
  const allowed = trimStr(all.allowed_chat_ids)
    ? trimStr(all.allowed_chat_ids).split(/[\s,，]+/).map(trimStr).filter(Boolean)
    : [];
  const enabled = (key, fallback = true) =>
    all[key] === undefined || all[key] === null || all[key] === ""
      ? fallback
      : String(all[key]).toLowerCase() !== "false";
  return {
    token,
    apiBase,
    assistantId,
    allowed,
    syncExternalReplies: enabled("sync_external_replies", true),
    sendSimpleImages: enabled("send_simple_images", true),
    sendAdvancedImages: enabled("send_advanced_images", true),
    sendVideos: enabled("send_videos", true),
    sendVoiceReplies: enabled("send_voice_replies", false),
  };
}

async function tgCall(cfg, method, payload, timeoutMs) {
  const url = `${cfg.apiBase}/bot${cfg.token}/${method}`;
  const res = await mio.http.request({
    url,
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload || {}),
    timeoutMs: timeoutMs || 20000,
  });
  let parsed = null;
  try { parsed = JSON.parse(res.body); } catch (_) {}
  if (!res.ok || !parsed?.ok) {
    const desc = parsed?.description || `HTTP ${res.status}`;
    throw new Error(`Telegram ${method} 失败：${desc}`);
  }
  return parsed.result;
}

async function tgMultipartCall(cfg, method, parts, timeoutMs) {
  const url = `${cfg.apiBase}/bot${cfg.token}/${method}`;
  const res = await mio.http.request({
    url,
    method: "POST",
    multipart: parts,
    timeoutMs: timeoutMs || 45000,
  });
  let parsed = null;
  try { parsed = JSON.parse(res.body); } catch (_) {}
  if (!res.ok || !parsed?.ok) {
    const desc = parsed?.description || `HTTP ${res.status}`;
    throw new Error(`Telegram ${method} 上传失败：${desc}`);
  }
  return parsed.result;
}

async function resolveTelegramFile(cfg, fileId) {
  if (!fileId) return null;
  try {
    const info = await tgCall(cfg, "getFile", { file_id: String(fileId) }, 15000);
    if (!info?.file_path) return null;
    return {
      filePath: info.file_path,
      fileSize: info.file_size || 0,
      url: `${cfg.apiBase}/file/bot${cfg.token}/${info.file_path}`,
    };
  } catch (e) {
    await mio.log.warn(`getFile 失败：${e.message}`);
    return null;
  }
}

const isImageMime = (mime) => /^image\/(jpeg|jpg|png|webp|gif|bmp)$/i.test(String(mime || ""));

function isTextDocument(doc) {
  if (!doc) return false;
  if (doc.file_size && doc.file_size > TEXT_DOC_MAX_BYTES) return false;
  const mime = String(doc.mime_type || "").toLowerCase();
  if (
    mime.startsWith("text/") ||
    mime === "application/json" ||
    mime === "application/xml" ||
    mime === "application/javascript" ||
    mime === "application/x-yaml"
  ) {
    return true;
  }
  return TEXT_EXT_RE.test(String(doc.file_name || ""));
}

function sanitizeErrorReason(err) {
  const raw = trimStr(err?.message || err || "未知错误")
    .replace(/\/bot[^/\s]+/gi, "/bot***")
    .replace(/\s+/g, " ");
  return raw.length > 140 ? `${raw.slice(0, 140)}…` : raw;
}

function formatAudioLabel(kindLabel, title, duration) {
  const meta = [];
  if (title) meta.push(title);
  if (duration) meta.push(`${duration}s`);
  return meta.length > 0 ? `${kindLabel}（${meta.join(" · ")}）` : kindLabel;
}

function audioPlaceholder(kindLabel, title, duration, reason, parsed) {
  const tag = formatAudioLabel(kindLabel, title, duration);
  if (parsed) return `[${tag}·已解析占位：${reason}]`;
  return `[${tag}·未解析占位：这是一段未解析的音频内容，原因：${reason}]`;
}

function inferAudioFileName(preferredName, filePath, mime, fallbackName) {
  const pickExt = (s) => {
    const m = /\.([a-z0-9]{2,5})$/i.exec(trimStr(s).split(/[?#]/)[0]);
    return m ? m[1].toLowerCase() : "";
  };
  const cleanName = trimStr(preferredName);
  if (cleanName && pickExt(cleanName)) return cleanName;
  const pathBase = trimStr(filePath).split(/[?#]/)[0].split("/").pop();
  const pathExt = pickExt(pathBase);
  if (pathExt) return cleanName ? `${cleanName}.${pathExt}` : pathBase;
  const m = trimStr(mime).toLowerCase();
  let ext = "";
  if (m.includes("ogg") || m.includes("opus")) ext = "ogg";
  else if (m.includes("mpeg") || m.includes("mp3")) ext = "mp3";
  else if (m.includes("wav")) ext = "wav";
  else if (m.includes("mp4") || m.includes("m4a") || m.includes("aac")) ext = "m4a";
  else if (m.includes("flac")) ext = "flac";
  else if (m.includes("webm")) ext = "webm";
  else if (m.includes("amr")) ext = "amr";
  if (ext) return cleanName ? `${cleanName}.${ext}` : `audio.${ext}`;
  return cleanName || fallbackName || "voice.ogg";
}

async function checkAsrAvailability() {
  if (typeof mio.voice?.asr !== "function") {
    return { ready: false, reason: "插件未启用语音识别（voice）权限" };
  }
  if (typeof mio.voice?.profiles === "function") {
    try {
      const profiles = await mio.voice.profiles();
      const list = Array.isArray(profiles) ? profiles : [];
      const asrList = list.filter((p) => String(p?.kind || "").toLowerCase() === "asr");
      if (asrList.length === 0) {
        return { ready: false, reason: "当前未配置语音转文字（ASR）API" };
      }
      if (!asrList.some((p) => Boolean(p?.ready))) {
        return { ready: false, reason: "当前语音转文字（ASR）API 配置不完整或未就绪" };
      }
    } catch (e) {
      await mio.log.warn(`查询语音配置失败：${e.message}`);
    }
  }
  return { ready: true, reason: "" };
}

async function transcribeTelegramAudio(cfg, opts) {
  const { fileId, fileSize, fileName, mime, duration, kindLabel, title, fallbackName } = opts;
  const availability = await checkAsrAvailability();
  if (!availability.ready) {
    return audioPlaceholder(kindLabel, title, duration, availability.reason, false);
  }
  if (fileSize && fileSize > MAX_AUDIO_BYTES) {
    return audioPlaceholder(kindLabel, title, duration, "音频体积超过 10MB 限制", false);
  }
  const resolved = await resolveTelegramFile(cfg, fileId);
  if (!resolved?.url) {
    return audioPlaceholder(kindLabel, title, duration, "无法获取 Telegram 音频下载链接", false);
  }
  if (resolved.fileSize && resolved.fileSize > MAX_AUDIO_BYTES) {
    return audioPlaceholder(kindLabel, title, duration, "音频体积超过 10MB 限制", false);
  }
  try {
    const audioRes = await mio.http.request({
      url: resolved.url,
      method: "GET",
      responseType: "base64",
      timeoutMs: 30000,
    });
    if (!audioRes?.ok || !audioRes.body) {
      return audioPlaceholder(kindLabel, title, duration, `音频下载失败（HTTP ${audioRes?.status || "异常"}）`, false);
    }
    const asrFileName = inferAudioFileName(fileName, resolved.filePath, mime, fallbackName);
    const asrRes = await mio.voice.asr(audioRes.body, { fileName: asrFileName });
    const transcript = trimStr(asrRes?.text);
    if (!transcript) {
      return audioPlaceholder(kindLabel, title, duration, "已完成转写但未识别到有效人声", true);
    }
    const prefix = duration ? `[语音转文字（${duration}s）]` : "[语音转文字]";
    return `${prefix} ${transcript}`;
  } catch (e) {
    const reason = sanitizeErrorReason(e);
    await mio.log.warn(`Telegram 语音识别失败：${reason}`);
    return audioPlaceholder(kindLabel, title, duration, `语音转文字失败（${reason}）`, false);
  }
}

async function extractMediaFromMessage(cfg, msg) {
  const images = [];
  const notes = [];

  if (msg.photo?.length > 0) {
    const best = msg.photo[msg.photo.length - 1];
    const photoFile = await resolveTelegramFile(cfg, best?.file_id);
    if (photoFile?.url) {
      images.push(photoFile.url);
    } else {
      notes.push("[图片下载链接获取失败]");
    }
  }

  if (msg.document?.file_id) {
    const doc = msg.document;
    const docName = trimStr(doc.file_name) || "file";
    const docMime = trimStr(doc.mime_type);
    const docFile = await resolveTelegramFile(cfg, doc.file_id);
    if (isImageMime(docMime) && docFile?.url) {
      images.push(docFile.url);
    } else if (docFile?.url && isTextDocument(doc)) {
      try {
        const dl = await mio.http.get(docFile.url);
        if (dl?.ok && dl.body) {
          const content = dl.body.length > TEXT_DOC_EXCERPT_LEN
            ? `${dl.body.slice(0, TEXT_DOC_EXCERPT_LEN)}\n…（已截断）`
            : dl.body;
          notes.push(`[文件内容 · ${docName}]\n${content}`);
        } else {
          notes.push(`[文件 · ${docName}${docMime ? ` (${docMime})` : ""}] ${docFile.url}`);
        }
      } catch (e) {
        await mio.log.warn(`读取文本文件失败：${e.message}`);
        notes.push(`[文件 · ${docName}${docMime ? ` (${docMime})` : ""}] ${docFile.url}`);
      }
    } else {
      const meta = docMime ? ` (${docMime})` : "";
      const sizeText = doc.file_size ? `, ${doc.file_size}B` : "";
      notes.push(`[文件 · ${docName}${meta}${sizeText}]${docFile?.url ? ` ${docFile.url}` : ""}`);
    }
  }

  if (msg.voice?.file_id) {
    notes.push(await transcribeTelegramAudio(cfg, {
      fileId: msg.voice.file_id,
      fileSize: msg.voice.file_size || 0,
      fileName: "",
      mime: msg.voice.mime_type || "audio/ogg",
      duration: msg.voice.duration || 0,
      kindLabel: "语音消息",
      title: "",
      fallbackName: "voice.ogg",
    }));
  }

  if (msg.audio?.file_id) {
    const aName = trimStr(msg.audio.file_name || msg.audio.title);
    notes.push(await transcribeTelegramAudio(cfg, {
      fileId: msg.audio.file_id,
      fileSize: msg.audio.file_size || 0,
      fileName: trimStr(msg.audio.file_name),
      mime: msg.audio.mime_type || "",
      duration: msg.audio.duration || 0,
      kindLabel: "音频消息",
      title: aName,
      fallbackName: "audio.mp3",
    }));
  }

  if (msg.video?.file_id) {
    const videoFile = await resolveTelegramFile(cfg, msg.video.file_id);
    const vName = trimStr(msg.video.file_name);
    const vDur = msg.video.duration ? ` ${msg.video.duration}s` : "";
    notes.push(`[视频${vName ? ` · ${vName}` : ""}${vDur}]${videoFile?.url ? ` ${videoFile.url}` : ""}`);
  }

  if (msg.sticker?.file_id) {
    const emoji = trimStr(msg.sticker.emoji);
    if (msg.sticker.is_animated || msg.sticker.is_video) {
      notes.push(`[动态贴纸${emoji ? ` ${emoji}` : ""}]`);
    } else {
      const stFile = await resolveTelegramFile(cfg, msg.sticker.file_id);
      if (stFile?.url) {
        images.push(stFile.url);
        if (emoji) notes.push(`[贴纸 ${emoji}]`);
      } else {
        notes.push(`[贴纸${emoji ? ` ${emoji}` : ""}]`);
      }
    }
  }

  return { images, notes };
}

function extFromMime(mime) {
  const m = String(mime || "").toLowerCase();
  if (m.includes("jpeg") || m.includes("jpg")) return "jpg";
  if (m.includes("webp")) return "webp";
  if (m.includes("gif")) return "gif";
  return "png";
}

function artifactEnabled(cfg, artifact) {
  if (artifact.kind === "image") {
    if (artifact.sourceTool === "media_generate_image") return cfg.sendSimpleImages;
    if (["media_generate_image_advanced", "job_output"].includes(artifact.sourceTool)) return cfg.sendAdvancedImages;
  }
  return artifact.kind === "video" && ["media_generate_video", "job_output"].includes(artifact.sourceTool) && cfg.sendVideos;
}

async function sendTelegramPhoto(cfg, chatId, threadId, replyToId, imageRef) {
  const ref = trimStr(imageRef);
  if (!ref) throw new Error("图片成品缺少引用");
  let publicUrl = /^https?:\/\//i.test(ref) ? ref : null;
  let urlError = null;
  if (!publicUrl && typeof mio.media?.outboundUrl === "function") {
    try { publicUrl = await mio.media.outboundUrl(ref); } catch (e) { urlError = e; }
  }
  if (publicUrl) {
    const payload = { chat_id: chatId, photo: publicUrl };
    if (threadId) payload.message_thread_id = Number(threadId);
    if (replyToId) {
      payload.reply_parameters = { message_id: Number(replyToId), allow_sending_without_reply: true };
    }
    try {
      await tgCall(cfg, "sendPhoto", payload, 30000);
      return true;
    } catch (e) {
      urlError = e;
      if (/^https?:\/\//i.test(ref)) throw e;
    }
  }
  if (typeof mio.media?.toBase64 === "function") {
    try {
      const b64 = await mio.media.toBase64(ref);
      if (!b64?.base64) throw new Error("本地图片导出为空");
      const mime = b64.mime || "image/png";
      const parts = [{ name: "chat_id", value: String(chatId) }];
      if (threadId) parts.push({ name: "message_thread_id", value: String(threadId) });
      if (replyToId) {
        parts.push({
          name: "reply_parameters",
          value: JSON.stringify({ message_id: Number(replyToId), allow_sending_without_reply: true }),
        });
      }
      parts.push({
        name: "photo",
        filename: `mio_image.${extFromMime(mime)}`,
        contentType: mime,
        base64: b64.base64,
      });
      await tgMultipartCall(cfg, "sendPhoto", parts, 45000);
      return true;
    } catch (e) {
      throw new Error(urlError ? `${urlError.message}；本地图片上传失败：${e.message}` : e.message);
    }
  }
  throw new Error(urlError ? urlError.message : "无法读取图片成品");
}

async function sendTelegramVideo(cfg, chatId, threadId, replyToId, videoRef) {
  const ref = trimStr(videoRef);
  if (!ref) throw new Error("视频成品缺少引用");
  let urlError = null;
  if (/^https?:\/\//i.test(ref)) {
    const payload = { chat_id: chatId, video: ref };
    if (threadId) payload.message_thread_id = Number(threadId);
    if (replyToId) {
      payload.reply_parameters = { message_id: Number(replyToId), allow_sending_without_reply: true };
    }
    try {
      await tgCall(cfg, "sendVideo", payload, 45000);
      return true;
    } catch (e) {
      urlError = e;
      throw e;
    }
  }
  if (typeof mio.media?.videoToBase64 === "function") {
    try {
      const b64 = await mio.media.videoToBase64(ref);
      if (!b64?.base64) throw new Error("本地视频导出为空");
      const parts = [{ name: "chat_id", value: String(chatId) }];
      if (threadId) parts.push({ name: "message_thread_id", value: String(threadId) });
      if (replyToId) {
        parts.push({
          name: "reply_parameters",
          value: JSON.stringify({ message_id: Number(replyToId), allow_sending_without_reply: true }),
        });
      }
      parts.push({
        name: "video",
        filename: "mio_video.mp4",
        contentType: b64.mime || "video/mp4",
        base64: b64.base64,
      });
      await tgMultipartCall(cfg, "sendVideo", parts, 60000);
      return true;
    } catch (e) {
      throw new Error(urlError ? `${urlError.message}；本地视频上传失败：${e.message}` : e.message);
    }
  }
  throw new Error("无法读取视频成品");
}

async function ensureBotUsername(cfg) {
  const cached = trimStr(await mio.kv.get(KV_BOT_USER));
  if (cached) return cached;
  const me = await tgCall(cfg, "getMe", {}, 15000);
  const uname = trimStr(me?.username);
  if (uname) await mio.kv.set(KV_BOT_USER, uname);
  return uname;
}

async function syncCommands(cfg, force) {
  const sig = `${cfg.token.slice(-8)}:v2`;
  if (!force && (await mio.kv.get(KV_CMD_SIG)) === sig) return;
  await Promise.all([
    tgCall(cfg, "setMyCommands", { commands: PRIVATE_COMMANDS }, 15000),
    tgCall(cfg, "setMyCommands", { commands: PRIVATE_COMMANDS, scope: { type: "all_private_chats" } }, 15000),
    tgCall(cfg, "setMyCommands", { commands: GROUP_COMMANDS, scope: { type: "all_group_chats" } }, 15000),
  ]);
  try {
    await tgCall(cfg, "setChatMenuButton", { menu_button: { type: "commands" } }, 15000);
  } catch (e) {
    await mio.log.warn(`setChatMenuButton 跳过：${e.message}`);
  }
  await mio.kv.set(KV_CMD_SIG, sig);
}

function splitChunks(text, limit) {
  const content = String(text || "");
  if (content.length <= limit) return [content];
  const chunks = [];
  let pos = 0;
  while (pos < content.length) {
    let end = Math.min(pos + limit, content.length);
    if (end < content.length) {
      const cut = content.lastIndexOf("\n", end);
      if (cut > pos + Math.floor(limit / 2)) end = cut + 1;
    }
    chunks.push(content.slice(pos, end));
    pos = end;
  }
  return chunks;
}

async function sendTelegramText(cfg, chatId, threadId, replyToId, text) {
  const chunks = splitChunks(text, MAX_TEXT_LEN);
  for (let i = 0; i < chunks.length; i++) {
    const body = { chat_id: chatId, text: chunks[i] };
    if (threadId) body.message_thread_id = Number(threadId);
    if (i === 0 && replyToId) {
      body.reply_parameters = { message_id: Number(replyToId), allow_sending_without_reply: true };
    }
    await tgCall(cfg, "sendMessage", body, 20000);
  }
}

async function loadDeliveryStore() {
  const raw = await mio.kv.getJson(KV_DELIVERY, null);
  return raw && typeof raw === "object" && raw.runs ? raw : { runs: {} };
}

async function saveDeliveryStore(store) {
  const keys = Object.keys(store.runs);
  for (const key of keys.slice(0, Math.max(0, keys.length - MAX_RUN_RECEIPTS))) {
    delete store.runs[key];
  }
  await mio.kv.setJson(KV_DELIVERY, store);
}

async function rememberRunRoute(runId, route) {
  if (!runId) return;
  const store = await loadDeliveryStore();
  store.runs[runId] = {
    route: {
      chatId: route.chatId,
      threadId: route.threadId || null,
      lastMessageId: route.lastMessageId || null,
    },
    replied: false,
    deliveries: {},
  };
  await saveDeliveryStore(store);
}

async function sendTelegramVoice(cfg, chatId, threadId, replyToId, text, profileId) {
  if (typeof mio.voice?.tts !== "function") {
    throw new Error("当前宿主未启用语音合成（mio.voice.tts）");
  }
  const cleanText = trimStr(text);
  if (!cleanText) throw new Error("语音合成正文不能为空");
  const tts = await mio.voice.tts(cleanText, { profileId: trimStr(profileId) || null, format: "opus" });
  if (!tts?.base64) throw new Error("TTS 未返回音频数据");
  const ext = trimStr(tts.format) || "ogg";
  const mime = trimStr(tts.mime) || "audio/ogg";
  const parts = [{ name: "chat_id", value: String(chatId) }];
  if (threadId) parts.push({ name: "message_thread_id", value: String(threadId) });
  if (replyToId) {
    parts.push({
      name: "reply_parameters",
      value: JSON.stringify({ message_id: Number(replyToId), allow_sending_without_reply: true }),
    });
  }
  parts.push({
    name: "voice",
    filename: `voice.${ext}`,
    contentType: mime,
    base64: tts.base64,
  });
  return await tgMultipartCall(cfg, "sendVoice", parts, 45000);
}

async function sendTypingAction(cfg, sessionId) {
  if (!sessionId) return;
  try {
    const routeStore = await loadRouteStore();
    const rKey = routeStore.bySession[sessionId];
    const route = rKey ? routeStore.byRoute[rKey] : null;
    if (!route?.chatId) return;
    const now = Date.now();
    const map = (await mio.kv.getJson(KV_TYPING_TS, null)) || {};
    if (now - (Number(map[route.routeKey]) || 0) < TYPING_THROTTLE_MS) return;
    map[route.routeKey] = now;
    const mapKeys = Object.keys(map);
    if (mapKeys.length > 128) {
      for (const k of mapKeys) {
        if (now - (Number(map[k]) || 0) > 300_000) delete map[k];
      }
      const rem = Object.keys(map);
      if (rem.length > 128) {
        for (const k of rem.slice(0, rem.length - 128)) delete map[k];
      }
    }
    await mio.kv.setJson(KV_TYPING_TS, map);
    const body = { chat_id: route.chatId, action: "typing" };
    if (route.threadId) body.message_thread_id = Number(route.threadId);
    await tgCall(cfg, "sendChatAction", body, 8000);
  } catch (_) {}
}

async function resolveRunRecord(runId, sessionId, initiatedBySelf) {
  const store = await loadDeliveryStore();
  if (runId && store.runs[runId]) return { store, key: runId, record: store.runs[runId] };
  const routeStore = await loadRouteStore();
  const rKey = sessionId ? routeStore.bySession[sessionId] : null;
  const route = rKey ? routeStore.byRoute[rKey] : null;
  if (!route) return null;
  const fallbackKey = runId || `session:${sessionId}`;
  store.runs[fallbackKey] = {
    route: {
      chatId: route.chatId,
      threadId: route.threadId || null,
      // 自动化或 App 内发起的回复（initiatedBySelf === false）不挂旧消息 reply_parameters，直接发往对应聊天
      lastMessageId: initiatedBySelf ? (route.lastMessageId || null) : null,
    },
    replied: false,
    deliveries: {},
  };
  await saveDeliveryStore(store);
  return { store, key: fallbackKey, record: store.runs[fallbackKey] };
}

async function deliverText(cfg, runId, sessionId, outputId, text, initiatedBySelf) {
  const chunks = splitChunks(text, MAX_TEXT_LEN);
  let deliveredRoute = null;
  for (let index = 0; index < chunks.length; index++) {
    const resolved = await resolveRunRecord(runId, sessionId, initiatedBySelf);
    if (!resolved) throw new Error("找不到此运行的 Telegram 回复目标");
    deliveredRoute = resolved.record.route;
    const dKey = JSON.stringify(["text", outputId, index]);
    if (resolved.record.deliveries[dKey]) continue;
    const { chatId, threadId, lastMessageId } = resolved.record.route;
    const replyTo = resolved.record.replied ? null : lastMessageId;
    const body = { chat_id: chatId, text: chunks[index] };
    if (threadId) body.message_thread_id = Number(threadId);
    if (replyTo) {
      body.reply_parameters = { message_id: Number(replyTo), allow_sending_without_reply: true };
    }
    await tgCall(cfg, "sendMessage", body, 20000);
    resolved.record.deliveries[dKey] = true;
    resolved.record.replied = true;
    await saveDeliveryStore(resolved.store);
  }
  if (cfg.sendVoiceReplies && deliveredRoute && typeof mio.voice?.tts === "function") {
    try {
      const profiles = typeof mio.voice?.profiles === "function" ? await mio.voice.profiles() : [];
      const readyTts = Array.isArray(profiles) && profiles.some((p) => String(p?.kind || "").toLowerCase() === "tts" && p?.ready);
      if (readyTts) {
        const resolved = await resolveRunRecord(runId, sessionId, initiatedBySelf);
        const vKey = JSON.stringify(["voice", outputId]);
        if (resolved && !resolved.record.deliveries[vKey]) {
          await sendTelegramVoice(cfg, deliveredRoute.chatId, deliveredRoute.threadId, null, text.slice(0, 1000));
          resolved.record.deliveries[vKey] = true;
          await saveDeliveryStore(resolved.store);
        }
      }
    } catch (e) {
      await mio.log.warn(`Telegram 自动语音条发送跳过：${e.message}`);
    }
  }
}

async function deliverArtifact(cfg, runId, sessionId, artifact, initiatedBySelf) {
  const resolved = await resolveRunRecord(runId, sessionId, initiatedBySelf);
  if (!resolved) throw new Error("找不到此运行的 Telegram 回复目标");
  const dKey = JSON.stringify([artifact.kind, artifact.reference]);
  if (resolved.record.deliveries[dKey]) return;
  const { chatId, threadId, lastMessageId } = resolved.record.route;
  const replyTo = resolved.record.replied ? null : lastMessageId;
  if (artifact.kind === "video") {
    await sendTelegramVideo(cfg, chatId, threadId, replyTo, artifact.reference);
  } else {
    await sendTelegramPhoto(cfg, chatId, threadId, replyTo, artifact.reference);
  }
  resolved.record.deliveries[dKey] = true;
  resolved.record.replied = true;
  await saveDeliveryStore(resolved.store);
}

async function shouldDeliverEvent(cfg, ev) {
  if (ev.initiatedBySelf) return true;
  if (!cfg.syncExternalReplies) return false;
  if (!ev.sessionId) return false;
  const routeStore = await loadRouteStore();
  return Boolean(routeStore.bySession[ev.sessionId]);
}

async function handleOutput(cfg, ev) {
  if (!(await shouldDeliverEvent(cfg, ev))) return;
  const runId = trimStr(ev.originRunId || ev.runId);
  if (!runId || !ev.outputId) throw new Error("输出事件缺少运行或批次标识");
  const errors = [];
  const text = trimStr(ev.text);
  if (text && text !== NO_REPLY_MARKER) {
    try { await deliverText(cfg, runId, ev.sessionId, ev.outputId, text, Boolean(ev.initiatedBySelf)); } catch (e) { errors.push(e.message); }
  }
  for (const artifact of ev.artifacts || []) {
    if (!artifactEnabled(cfg, artifact)) continue;
    try { await deliverArtifact(cfg, runId, ev.sessionId, artifact, Boolean(ev.initiatedBySelf)); } catch (e) { errors.push(e.message); }
  }
  if (errors.length) throw new Error(`Telegram 回发失败：${errors.join("；")}`);
}

const isAllowed = (cfg, chatId) => cfg.allowed.length === 0 || cfg.allowed.includes(String(chatId));
const routeKeyOf = (chatId, threadId) => (threadId ? `tg:${chatId}:t:${threadId}` : `tg:${chatId}`);

async function loadRouteStore() {
  const raw = await mio.kv.getJson(KV_ROUTES, null);
  const store = raw && typeof raw === "object" ? raw : { byRoute: {}, bySession: {} };
  if (!store.byRoute) store.byRoute = {};
  if (!store.bySession) store.bySession = {};
  return store;
}

async function saveRouteStore(store) {
  await mio.kv.setJson(KV_ROUTES, store);
}

async function removeRouteBySession(sessionId) {
  const store = await loadRouteStore();
  const rKey = store.bySession[sessionId];
  if (rKey) {
    delete store.byRoute[rKey];
    delete store.bySession[sessionId];
    await saveRouteStore(store);
  }
}

async function ensureSession(cfg, chatId, threadId, displayName, forceNew) {
  const rKey = routeKeyOf(chatId, threadId);
  const store = await loadRouteStore();
  const existing = store.byRoute[rKey];
  if (!forceNew && existing?.sessionId) {
    const live = await mio.sessions.get(existing.sessionId);
    if (live) return { session: live, route: existing, created: false };
    delete store.bySession[existing.sessionId];
  }
  if (existing?.sessionId) delete store.bySession[existing.sessionId];
  const label = trimStr(displayName) || String(chatId);
  const title = `Telegram · ${label.slice(0, 24)}`;
  const overrideAssistant = trimStr(await mio.kv.get(`tg_assistant_override:${rKey}`));
  const created = await mio.sessions.create({ assistantId: overrideAssistant || cfg.assistantId || null, title });
  const record = {
    routeKey: rKey,
    sessionId: created.id,
    chatId: String(chatId),
    threadId: threadId ? String(threadId) : null,
    lastMessageId: null,
    title: created.title,
    updatedAt: Date.now(),
  };
  store.byRoute[rKey] = record;
  store.bySession[created.id] = rKey;
  await saveRouteStore(store);
  return { session: created, route: record, created: true };
}

async function updateLastMessageId(chatId, threadId, messageId) {
  const rKey = routeKeyOf(chatId, threadId);
  const store = await loadRouteStore();
  if (store.byRoute[rKey]) {
    store.byRoute[rKey].lastMessageId = messageId ? String(messageId) : null;
    store.byRoute[rKey].updatedAt = Date.now();
    await saveRouteStore(store);
    return store.byRoute[rKey];
  }
  return null;
}

async function loadGroupBuffers() {
  const data = await mio.kv.getJson(KV_GROUP_BUF, null);
  return data && typeof data === "object" ? data : {};
}

async function pushGroupBuffer(rKey, line) {
  const all = await loadGroupBuffers();
  let list = all[rKey] || [];
  list.push(line);
  if (list.length > GROUP_BUFFER_LIMIT) list = list.slice(list.length - GROUP_BUFFER_LIMIT);
  all[rKey] = list;
  await mio.kv.setJson(KV_GROUP_BUF, all);
}

async function drainGroupBuffer(rKey) {
  const all = await loadGroupBuffers();
  const list = all[rKey] || [];
  if (list.length > 0) {
    delete all[rKey];
    await mio.kv.setJson(KV_GROUP_BUF, all);
  }
  return list;
}

function parseCommand(text, botUsername) {
  const t = trimStr(text);
  if (!t.startsWith("/")) return null;
  const m = /^\/([a-zA-Z0-9_]+)(?:@([a-zA-Z0-9_]+))?(?:\s+([\s\S]*))?$/.exec(t);
  if (!m) return null;
  const targetBot = m[2] ? m[2].toLowerCase() : "";
  if (targetBot && botUsername && targetBot !== botUsername.toLowerCase()) return null;
  return { name: m[1].toLowerCase(), arg: trimStr(m[3] || "") };
}

function isMentioned(msg, text, botUsername) {
  if (!botUsername) return false;
  return String(text || "").toLowerCase().includes(`@${botUsername.toLowerCase()}`);
}

function isReplyToBot(msg, botUsername) {
  const reply = msg.reply_to_message;
  if (!reply?.from?.is_bot) return false;
  if (!botUsername) return true;
  return String(reply.from.username || "").toLowerCase() === botUsername.toLowerCase();
}

function senderDisplayName(msg) {
  const from = msg.from || {};
  const name = trimStr(`${from.first_name || ""} ${from.last_name || ""}`);
  return name || trimStr(from.username) || (from.id ? String(from.id) : "");
}

function chatDisplayTitle(msg) {
  const chat = msg.chat || {};
  if (chat.type === "private") return senderDisplayName(msg) || String(chat.id);
  return trimStr(chat.title) || String(chat.id);
}

async function handleCommand(cfg, cmd, msg, chatId, threadId, msgId) {
  const rKey = routeKeyOf(chatId, threadId);
  const titleLabel = chatDisplayTitle(msg);
  if (cmd.name === "start") {
    const bound = await ensureSession(cfg, chatId, threadId, titleLabel, false);
    const statusText = bound.created
      ? `已连接 Mio，并已为你创建新会话「${bound.session.title}」。`
      : `已连接 Mio，当前绑定会话「${bound.session.title}」。`;
    await sendTelegramText(
      cfg,
      chatId,
      threadId,
      msgId,
      `${statusText}\n直接发送文字、图片、文件或语音即可对话。\n\n常用指令：\n/new 新建会话 · /stop 停止 · /retry 重试\n/compact 压缩上下文 · /model 切换模型\n/assistant 切换助手 · /status 状态\n/id 查看 ID · /help 查看说明`,
    );
    return true;
  }
  if (cmd.name === "new") {
    await drainGroupBuffer(rKey);
    const fresh = await ensureSession(cfg, chatId, threadId, titleLabel, true);
    await sendTelegramText(cfg, chatId, threadId, msgId, `已为你创建全新 Mio 会话「${fresh.session.title}」。`);
    return true;
  }
  if (cmd.name === "stop") {
    const store = await loadRouteStore();
    const rec = store.byRoute[rKey];
    const stopped = rec?.sessionId ? await mio.agent.stop(rec.sessionId) : false;
    await sendTelegramText(cfg, chatId, threadId, msgId, stopped ? "已停止当前生成。" : "当前没有正在运行的回复。");
    return true;
  }
  if (cmd.name === "retry") {
    const store = await loadRouteStore();
    const rec = store.byRoute[rKey];
    if (!rec?.sessionId) {
      await sendTelegramText(cfg, chatId, threadId, msgId, "尚未绑定会话，请先发消息或使用 /start。");
      return true;
    }
    const res = await mio.agent.regenerate(rec.sessionId);
    if (res?.started && res.runId) {
      await rememberRunRoute(res.runId, { chatId: String(chatId), threadId, lastMessageId: msgId });
      await sendTelegramText(cfg, chatId, threadId, msgId, "正在重新生成上一条回复…");
    } else {
      await sendTelegramText(cfg, chatId, threadId, msgId, "当前会话忙或无可重新生成的助手回复。");
    }
    return true;
  }
  if (cmd.name === "compact") {
    const store = await loadRouteStore();
    const rec = store.byRoute[rKey];
    if (!rec?.sessionId) {
      await sendTelegramText(cfg, chatId, threadId, msgId, "尚未绑定会话，请先发消息或使用 /start。");
      return true;
    }
    const res = await mio.agent.compact(rec.sessionId);
    const reply = res?.compacted
      ? `上下文压缩完成，已折叠 ${res.foldedCount || 0} 条消息。`
      : `未执行压缩：${res?.reason || "当前上下文无需压缩或会话正忙"}。`;
    await sendTelegramText(cfg, chatId, threadId, msgId, reply);
    return true;
  }
  if (cmd.name === "model") {
    const bound = await ensureSession(cfg, chatId, threadId, titleLabel, false);
    const models = typeof mio.models?.list === "function" ? await mio.models.list() : [];
    const sessCfg = typeof mio.sessions?.getConfig === "function" ? await mio.sessions.getConfig(bound.session.id) : null;
    const currentId = trimStr(sessCfg?.chatModelId || bound.session.modelId);
    const query = trimStr(cmd.arg);
    if (!query) {
      const curModel = models.find((m) => m.id === currentId);
      const lines = [
        `当前模型：${curModel ? `${curModel.name} (${curModel.wireId || curModel.id})` : (currentId || "跟随默认")}`,
        "",
        "可用模型（发 /model 关键词 切换）：",
        ...models.slice(0, 20).map((m) => `· ${m.name} (${m.wireId || m.id})`),
      ];
      await sendTelegramText(cfg, chatId, threadId, msgId, lines.join("\n"));
      return true;
    }
    const q = query.toLowerCase();
    const matched = models.find((m) =>
      m.id.toLowerCase() === q ||
      String(m.wireId || "").toLowerCase() === q ||
      String(m.name || "").toLowerCase().includes(q) ||
      String(m.wireId || "").toLowerCase().includes(q),
    );
    if (!matched) {
      await sendTelegramText(cfg, chatId, threadId, msgId, `未找到匹配「${query}」的模型，可发 /model 查看完整列表。`);
      return true;
    }
    await mio.sessions.updateConfig(bound.session.id, { chatModelId: matched.id });
    await sendTelegramText(cfg, chatId, threadId, msgId, `已切换当前会话模型为：${matched.name} (${matched.wireId || matched.id})`);
    return true;
  }
  if (cmd.name === "assistant") {
    const list = typeof mio.assistants?.list === "function" ? await mio.assistants.list() : [];
    const query = trimStr(cmd.arg);
    if (!query) {
      const overrideId = trimStr(await mio.kv.get(`tg_assistant_override:${rKey}`)) || cfg.assistantId;
      const cur = list.find((a) => a.id === overrideId);
      const lines = [
        `当前默认助手：${cur ? cur.name : (overrideId || "未指定")}`,
        "",
        "可用助手（发 /assistant 名称 切换并新建会话）：",
        ...list.slice(0, 20).map((a) => `· ${a.name} (${a.id.slice(0, 8)})`),
      ];
      await sendTelegramText(cfg, chatId, threadId, msgId, lines.join("\n"));
      return true;
    }
    const q = query.toLowerCase();
    const matched = list.find((a) => a.id.toLowerCase() === q || String(a.name || "").toLowerCase().includes(q));
    if (!matched) {
      await sendTelegramText(cfg, chatId, threadId, msgId, `未找到匹配「${query}」的助手。`);
      return true;
    }
    await mio.kv.set(`tg_assistant_override:${rKey}`, matched.id);
    const fresh = await ensureSession(cfg, chatId, threadId, titleLabel, true);
    await sendTelegramText(cfg, chatId, threadId, msgId, `已切换默认助手为「${matched.name}」，并新建会话「${fresh.session.title}」。`);
    return true;
  }
  if (cmd.name === "status") {
    const store = await loadRouteStore();
    const rec = store.byRoute[rKey];
    if (!rec?.sessionId) {
      await sendTelegramText(cfg, chatId, threadId, msgId, "尚未绑定会话，请发 /start 或直接发消息开始。");
      return true;
    }
    const [session, status, sessCfg, models] = await Promise.all([
      mio.sessions.get(rec.sessionId),
      mio.agent.status(rec.sessionId),
      typeof mio.sessions?.getConfig === "function" ? mio.sessions.getConfig(rec.sessionId) : null,
      typeof mio.models?.list === "function" ? mio.models.list() : [],
    ]);
    const modelId = trimStr(sessCfg?.chatModelId || session?.modelId);
    const modelObj = Array.isArray(models) ? models.find((m) => m.id === modelId) : null;
    const lines = [
      `会话：${session?.title || rec.title || rec.sessionId}`,
      `状态：${status?.running ? "生成中" : "空闲"}`,
      `模型：${modelObj ? `${modelObj.name} (${modelObj.wireId || modelObj.id})` : (modelId || "跟随默认")}`,
      `预设：${trimStr(sessCfg?.presetId) || "builtin_default"}`,
      `自动化/外部同步：${cfg.syncExternalReplies ? "开启" : "关闭"}`,
    ];
    await sendTelegramText(cfg, chatId, threadId, msgId, lines.join("\n"));
    return true;
  }
  if (cmd.name === "id") {
    const info = `Chat ID: ${chatId}${threadId ? `\nThread ID: ${threadId}` : ""}`;
    await sendTelegramText(cfg, chatId, threadId, msgId, info);
    return true;
  }
  if (cmd.name === "sync") {
    await syncCommands(cfg, true);
    await sendTelegramText(cfg, chatId, threadId, msgId, "已重新向 Telegram 同步命令菜单（若未刷新请退出重进聊天）。");
    return true;
  }
  if (cmd.name === "help") {
    await sendTelegramText(
      cfg,
      chatId,
      threadId,
      msgId,
      "Telegram Bot × Mio 可用指令：\n" +
        "/start - 连接并立即创建 Mio 会话\n" +
        "/new - 创建全新 Mio 会话\n" +
        "/stop - 停止当前正在生成的回复\n" +
        "/retry - 重新生成上一条回复\n" +
        "/compact - 压缩当前会话上下文\n" +
        "/model [关键词] - 查看或切换会话模型\n" +
        "/assistant [名称] - 查看或切换绑定助手\n" +
        "/status - 查看当前会话与运行状态\n" +
        "/id - 查看当前 Chat ID 与话题 ID\n" +
        "/sync - 重新同步官方命令菜单\n" +
        "支持文字、引用消息、多图相册、文件与语音识别；生成中继续发消息将自动实时插话。",
    );
    return true;
  }
  return false;
}

async function extractReplyQuote(cfg, msg) {
  const quoted = msg?.reply_to_message;
  if (!quoted) return { quoteText: "", quoteImages: [] };
  const qSender = senderDisplayName(quoted);
  const qBody = trimStr(quoted.text || quoted.caption || "");
  const qImages = [];
  if (quoted.photo?.length > 0) {
    const best = quoted.photo[quoted.photo.length - 1];
    const f = await resolveTelegramFile(cfg, best?.file_id);
    if (f?.url) qImages.push(f.url);
  }
  const lines = [];
  if (qBody) lines.push(`[引用消息 · ${qSender}]\n${qBody}`);
  else if (qImages.length > 0) lines.push(`[引用了 ${qSender} 发送的图片]`);
  return { quoteText: lines.join("\n"), quoteImages: qImages };
}

function coalesceAlbumUpdates(updates) {
  const grouped = [];
  const albumIndex = new Map();
  for (const u of updates) {
    const uid = Number.isFinite(Number(u?.update_id)) ? Number(u.update_id) : -1;
    const msg = u?.message;
    const mgid = trimStr(msg?.media_group_id);
    if (msg?.chat && mgid) {
      const key = `${msg.chat.id}:${msg.message_thread_id || ""}:${mgid}`;
      const existing = albumIndex.get(key);
      if (existing) {
        existing.messages.push(msg);
        if (uid > existing.maxUpdateId) existing.maxUpdateId = uid;
        continue;
      }
      const item = { primary: msg, messages: [msg], maxUpdateId: uid };
      albumIndex.set(key, item);
      grouped.push(item);
    } else if (msg) {
      grouped.push({ primary: msg, messages: [msg], maxUpdateId: uid });
    }
  }
  return grouped;
}

async function on_start() {
  const cfg = await getConfig();
  await ensureBotUsername(cfg);
  await syncCommands(cfg, false);
}

async function on_poll() {
  const cfg = await getConfig();
  const botUsername = await ensureBotUsername(cfg);
  await syncCommands(cfg, false);

  const offsetRaw = trimStr(await mio.kv.get(KV_OFFSET));
  const parsedOffset = offsetRaw ? parseInt(offsetRaw, 10) : 0;
  const offset = Number.isFinite(parsedOffset) && parsedOffset > 0 ? parsedOffset : 0;
  const req = { timeout: 25, allowed_updates: ["message"] };
  if (offset > 0) req.offset = offset;

  const updates = await tgCall(cfg, "getUpdates", req, 35000);
  if (!updates?.length) return;

  let nextOffset = offset;
  for (const u of updates) {
    if (u.update_id >= nextOffset) nextOffset = u.update_id + 1;
  }

  let savedOffset = offset;
  const persistOffset = async (candidate) => {
    if (candidate > savedOffset) {
      await mio.kv.set(KV_OFFSET, String(candidate));
      savedOffset = candidate;
    }
  };

  const bundles = coalesceAlbumUpdates(updates);
  for (const bundle of bundles) {
    const bundleNextOffset = bundle.maxUpdateId >= 0 ? bundle.maxUpdateId + 1 : savedOffset;
    const msg = bundle.primary;
    if (!msg?.chat) {
      await persistOffset(bundleNextOffset);
      continue;
    }
    if (msg.from?.is_bot) {
      await persistOffset(bundleNextOffset);
      continue;
    }

    const chatId = String(msg.chat.id);
    if (!isAllowed(cfg, chatId)) {
      await persistOffset(bundleNextOffset);
      continue;
    }

    const threadId = msg.message_thread_id ? String(msg.message_thread_id) : null;
    const msgId = msg.message_id ? String(msg.message_id) : null;
    const rawText = bundle.messages.map((m) => trimStr(m.text || m.caption || "")).filter(Boolean).join("\n");

    if (rawText && bundle.messages.length === 1) {
      const cmd = parseCommand(rawText, botUsername);
      if (cmd && (await handleCommand(cfg, cmd, msg, chatId, threadId, msgId))) {
        await persistOffset(bundleNextOffset);
        continue;
      }
    }

    const images = [];
    const notes = [];
    for (const subMsg of bundle.messages) {
      const media = await extractMediaFromMessage(cfg, subMsg);
      for (const img of media.images) images.push(img);
      for (const note of media.notes) notes.push(note);
    }
    const quote = await extractReplyQuote(cfg, msg);
    if (images.length === 0 && quote.quoteImages.length > 0) {
      for (const qImg of quote.quoteImages) images.push(qImg);
    }

    const parts = [];
    if (quote.quoteText) parts.push(quote.quoteText);
    if (rawText) parts.push(rawText);
    for (const note of notes) parts.push(note);
    let text = parts.join("\n\n");
    if (!text && images.length === 0) {
      await persistOffset(bundleNextOffset);
      continue;
    }

    const isGroup = msg.chat.type === "group" || msg.chat.type === "supergroup";
    const rKey = routeKeyOf(chatId, threadId);
    const sender = senderDisplayName(msg);

    if (isGroup) {
      const triggered = isMentioned(msg, rawText, botUsername) || isReplyToBot(msg, botUsername);
      if (!triggered) {
        const summary = text || `[图片×${images.length}]`;
        await pushGroupBuffer(rKey, `[${sender}] ${summary}`);
        await persistOffset(bundleNextOffset);
        continue;
      }
      const history = await drainGroupBuffer(rKey);
      const promptParts = [];
      if (history.length > 0) promptParts.push(`[群聊近期上下文]\n${history.join("\n")}`);
      const curLabel = text || `[发送了 ${images.length} 张图片]`;
      promptParts.push(`[当前群聊消息 · ${sender}]\n${curLabel}`);
      text = promptParts.join("\n\n");
    }

    const bound = await ensureSession(cfg, chatId, threadId, chatDisplayTitle(msg), false);
    const pinnedRoute = (await updateLastMessageId(chatId, threadId, msgId)) || {
      chatId: String(chatId),
      threadId,
      lastMessageId: msgId,
    };
    const sendInput = images.length > 0 ? { text, images } : { text };
    let usedSteer = false;
    if (typeof mio.agent?.status === "function" && typeof mio.agent?.steer === "function") {
      try {
        const st = await mio.agent.status(bound.session.id);
        if (st?.running) {
          const steered = await mio.agent.steer(bound.session.id, sendInput);
          usedSteer = Boolean(steered?.queued);
        }
      } catch (_) {}
    }
    if (!usedSteer) {
      const submitted = await mio.agent.send(bound.session.id, sendInput);
      const runId = trimStr(submitted?.runId);
      if (runId) {
        await rememberRunRoute(runId, { ...pinnedRoute });
      }
    }
    // 逐条推进 offset，防止后续消息瞬时失败导致已发送的早先消息在下轮被重复回放
    await persistOffset(bundleNextOffset);
  }

  await persistOffset(nextOffset);
}

async function on_event(ev) {
  if (!ev?.type) return;
  if (ev.type === "session.deleted") {
    await removeRouteBySession(ev.sessionId);
    return;
  }
  const cfg = await getConfig();
  if (ev.type === "turn.before" || ev.type === "tool.before") {
    if (await shouldDeliverEvent(cfg, ev)) {
      await sendTypingAction(cfg, ev.sessionId);
    }
    return;
  }
  if (ev.type === "output.ready") {
    await handleOutput(cfg, ev);
    return;
  }
  if (ev.type === "turn.error") {
    if (!(await shouldDeliverEvent(cfg, ev))) return;
    const runId = trimStr(ev.originRunId || ev.runId);
    const target = await resolveRunRecord(runId, ev.sessionId, Boolean(ev.initiatedBySelf));
    if (!target) return;
    await deliverText(cfg, runId, ev.sessionId, `failure:${ev.runId || ev.sessionId}`, `回复失败：${ev.error || "未知错误"}`, Boolean(ev.initiatedBySelf));
  }
  // turn.committed 为轻量终态信号；正文批次与成品均通过 output.ready 交付。
}

// ---- 主动推送工具（供大模型跨会话/自动化调用） ----

async function resolveProactiveTarget(chatIdArg, threadIdArg) {
  const store = await loadRouteStore();
  const explicitChat = trimStr(chatIdArg);
  const explicitThread = trimStr(threadIdArg) || null;
  if (explicitChat) return { chatId: explicitChat, threadId: explicitThread };
  const all = Object.values(store.byRoute || {});
  if (all.length === 0) throw new Error("尚未有任何已绑定的 Telegram 聊天，请先传 chat_id 或在 Telegram 发一条消息给机器人");
  all.sort((a, b) => (Number(b.updatedAt) || 0) - (Number(a.updatedAt) || 0));
  return { chatId: all[0].chatId, threadId: explicitThread || all[0].threadId || null };
}

async function telegram_list_chats() {
  const store = await loadRouteStore();
  const items = Object.values(store.byRoute || {}).map((r) => ({
    chatId: r.chatId,
    threadId: r.threadId || null,
    title: r.title || "",
    sessionId: r.sessionId || "",
    updatedAt: r.updatedAt || 0,
  }));
  return JSON.stringify({ count: items.length, chats: items });
}

async function telegram_send_message(args) {
  const cfg = await getConfig();
  const text = trimStr(args?.text);
  if (!text) throw new Error("text 不能为空");
  const target = await resolveProactiveTarget(args?.chat_id, args?.thread_id);
  await sendTelegramText(cfg, target.chatId, target.threadId, null, text);
  return JSON.stringify({ ok: true, chatId: target.chatId, threadId: target.threadId });
}

async function telegram_send_media(args) {
  const cfg = await getConfig();
  const ref = trimStr(args?.reference);
  if (!ref) throw new Error("reference 不能为空");
  const target = await resolveProactiveTarget(args?.chat_id, args?.thread_id);
  const kind = trimStr(args?.kind).toLowerCase() || (ref.startsWith("mio-video://") ? "video" : "image");
  if (kind === "video") {
    await sendTelegramVideo(cfg, target.chatId, target.threadId, null, ref);
  } else {
    await sendTelegramPhoto(cfg, target.chatId, target.threadId, null, ref);
  }
  return JSON.stringify({ ok: true, kind, chatId: target.chatId, threadId: target.threadId });
}

async function telegram_send_voice(args) {
  const cfg = await getConfig();
  const text = trimStr(args?.text);
  if (!text) throw new Error("text 不能为空");
  const target = await resolveProactiveTarget(args?.chat_id, args?.thread_id);
  await sendTelegramVoice(cfg, target.chatId, target.threadId, null, text, args?.profile_id);
  return JSON.stringify({ ok: true, chatId: target.chatId, threadId: target.threadId });
}
