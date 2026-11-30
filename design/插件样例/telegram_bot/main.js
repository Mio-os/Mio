// Telegram Bot 插件 v3.1.0（现代异步 V8 沙箱，基于 Mio 宿主 API）
// - on_start：自动获取 Bot 身份并向 Telegram 注册官方 / 命令菜单
// - /start 与 /new：立即调用 mio.sessions.create(...) 创建真实 Mio 会话并绑定
// - 多模态入站：支持图片（photo / 原图 document / 静态贴纸）、文本与二进制文件、语音/音频内置 ASR 转文字与明确原因占位
// - 逐批出站：订阅 output.ready，按 run 固定回复目标，逐批发送正文与图片/视频成品（带独立开关与 URL→本地回落）

const MAX_TEXT_LEN = 4000;
const GROUP_BUFFER_LIMIT = 30;
const NO_REPLY_MARKER = "NO_REPLY";
const TEXT_DOC_MAX_BYTES = 65536;
const TEXT_DOC_EXCERPT_LEN = 8000;
const MAX_AUDIO_BYTES = 10 * 1024 * 1024;
const MAX_RUN_RECEIPTS = 128;
const TEXT_EXT_RE = /\.(txt|md|markdown|json|csv|tsv|log|py|js|ts|jsx|tsx|kt|kts|java|c|cpp|h|hpp|go|rs|xml|yaml|yml|toml|ini|conf|sh|sql|html|css)$/i;
const KV_OFFSET = "tg_offset";
const KV_BOT_USER = "tg_bot_username";
const KV_CMD_SIG = "tg_cmd_sig";
const KV_ROUTES = "tg_routes_v2";
const KV_GROUP_BUF = "tg_group_buf_v2";
const KV_DELIVERY = "tg_delivery_v1";

const PRIVATE_COMMANDS = [
  { command: "start", description: "连接并立即创建 Mio 会话" },
  { command: "new", description: "新建全新 Mio 会话" },
  { command: "stop", description: "停止当前正在生成的回复" },
  { command: "id", description: "查看当前会话 Chat ID" },
  { command: "sync", description: "重新同步官方命令菜单" },
  { command: "help", description: "查看可用指令说明" },
];

const GROUP_COMMANDS = [
  { command: "new", description: "重置本群/话题 Mio 会话" },
  { command: "stop", description: "停止当前正在生成的回复" },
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
  const enabled = (key) => String(all[key] ?? "true").toLowerCase() !== "false";
  return {
    token,
    apiBase,
    assistantId,
    allowed,
    sendSimpleImages: enabled("send_simple_images"),
    sendAdvancedImages: enabled("send_advanced_images"),
    sendVideos: enabled("send_videos"),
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
    if (artifact.sourceTool === "generate_image") return cfg.sendSimpleImages;
    if (["generate_image_advanced", "get_image_task"].includes(artifact.sourceTool)) return cfg.sendAdvancedImages;
  }
  return artifact.kind === "video" && ["generate_video", "get_video_task"].includes(artifact.sourceTool) && cfg.sendVideos;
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

async function resolveRunRecord(runId, sessionId) {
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
      lastMessageId: route.lastMessageId || null,
    },
    replied: false,
    deliveries: {},
  };
  await saveDeliveryStore(store);
  return { store, key: fallbackKey, record: store.runs[fallbackKey] };
}

async function deliverText(cfg, runId, sessionId, outputId, text) {
  const chunks = splitChunks(text, MAX_TEXT_LEN);
  for (let index = 0; index < chunks.length; index++) {
    const resolved = await resolveRunRecord(runId, sessionId);
    if (!resolved) throw new Error("找不到此运行的 Telegram 回复目标");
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
}

async function deliverArtifact(cfg, runId, sessionId, artifact) {
  const resolved = await resolveRunRecord(runId, sessionId);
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

async function handleOutput(cfg, ev) {
  const runId = trimStr(ev.originRunId || ev.runId);
  if (!runId || !ev.outputId) throw new Error("输出事件缺少运行或批次标识");
  const errors = [];
  const text = trimStr(ev.text);
  if (text && text !== NO_REPLY_MARKER) {
    try { await deliverText(cfg, runId, ev.sessionId, ev.outputId, text); } catch (e) { errors.push(e.message); }
  }
  for (const artifact of ev.artifacts || []) {
    if (!artifactEnabled(cfg, artifact)) continue;
    try { await deliverArtifact(cfg, runId, ev.sessionId, artifact); } catch (e) { errors.push(e.message); }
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
  const created = await mio.sessions.create({ assistantId: cfg.assistantId || null, title });
  const record = {
    routeKey: rKey,
    sessionId: created.id,
    chatId: String(chatId),
    threadId: threadId ? String(threadId) : null,
    lastMessageId: null,
    title: created.title,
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
      `${statusText}\n直接发送文字、图片、文件或语音即可对话。\n\n常用指令：\n/new 新建会话\n/stop 停止当前回复\n/id 查看 Chat ID\n/help 查看说明`,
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
        "/id - 查看当前 Chat ID 与话题 ID\n" +
        "/sync - 重新同步官方命令菜单\n" +
        "支持文字、图片、文件与语音消息；群聊中 @机器人 或回复机器人消息即可触发。",
    );
    return true;
  }
  return false;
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
  const offset = offsetRaw ? parseInt(offsetRaw, 10) : 0;
  const req = { timeout: 25, allowed_updates: ["message"] };
  if (offset > 0) req.offset = offset;

  const updates = await tgCall(cfg, "getUpdates", req, 35000);
  if (!updates?.length) return;

  let nextOffset = offset;
  for (const u of updates) {
    if (u.update_id >= nextOffset) nextOffset = u.update_id + 1;
    const msg = u.message;
    if (!msg?.chat) continue;
    if (msg.from?.is_bot) continue;

    const chatId = String(msg.chat.id);
    if (!isAllowed(cfg, chatId)) continue;

    const threadId = msg.message_thread_id ? String(msg.message_thread_id) : null;
    const msgId = msg.message_id ? String(msg.message_id) : null;
    const rawText = trimStr(msg.text || msg.caption || "");

    if (rawText) {
      const cmd = parseCommand(rawText, botUsername);
      if (cmd && (await handleCommand(cfg, cmd, msg, chatId, threadId, msgId))) continue;
    }

    const media = await extractMediaFromMessage(cfg, msg);
    const parts = [];
    if (rawText) parts.push(rawText);
    for (const note of media.notes) parts.push(note);
    let text = parts.join("\n\n");
    const images = media.images;
    if (!text && images.length === 0) continue;

    const isGroup = msg.chat.type === "group" || msg.chat.type === "supergroup";
    const rKey = routeKeyOf(chatId, threadId);
    const sender = senderDisplayName(msg);

    if (isGroup) {
      const triggered = isMentioned(msg, rawText, botUsername) || isReplyToBot(msg, botUsername);
      if (!triggered) {
        const summary = text || `[图片×${images.length}]`;
        await pushGroupBuffer(rKey, `[${sender}] ${summary}`);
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
    const submitted = await mio.agent.send(bound.session.id, sendInput);
    const runId = trimStr(submitted?.runId);
    if (runId) {
      await rememberRunRoute(runId, { ...pinnedRoute });
    }
  }

  if (nextOffset !== offset) await mio.kv.set(KV_OFFSET, String(nextOffset));
}

async function on_event(ev) {
  if (!ev?.type) return;
  if (ev.type === "session.deleted") {
    await removeRouteBySession(ev.sessionId);
    return;
  }
  const cfg = await getConfig();
  if (ev.type === "output.ready") {
    await handleOutput(cfg, ev);
    return;
  }
  if (ev.type === "turn.failed") {
    const runId = trimStr(ev.originRunId || ev.runId);
    const target = await resolveRunRecord(runId, ev.sessionId);
    if (!target) return;
    await deliverText(cfg, runId, ev.sessionId, `failure:${ev.runId || ev.sessionId}`, `回复失败：${ev.error || "未知错误"}`);
  }
  // turn.ended 不重发汇总全文；正文批次与成品均通过 output.ready 交付。
}
