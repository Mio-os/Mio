// Telegram Bot 插件 v2.1.0（纯外部逻辑，基于 Mio 宿主 API）
// - on_start：自动获取 Bot 身份并向 Telegram 注册官方 / 命令菜单
// - /start 与 /new：立即调用 mio.sessions.create(...) 创建真实 Mio 会话并绑定
// - 多模态收发：支持图片（photo / 原图 document / 静态贴纸）、文本与二进制文件、语音 ASR 转文字、AI 生图回发（优先 R2 公网 URL，未配 R2 时自动 multipart 上传本地图片）

var MAX_TEXT_LEN = 4000;
var GROUP_BUFFER_LIMIT = 30;
var NO_REPLY_MARKER = "NO_REPLY";
var TEXT_DOC_MAX_BYTES = 65536;
var TEXT_DOC_EXCERPT_LEN = 8000;
var TEXT_EXT_RE = /\.(txt|md|markdown|json|csv|tsv|log|py|js|ts|jsx|tsx|kt|kts|java|c|cpp|h|hpp|go|rs|xml|yaml|yml|toml|ini|conf|sh|sql|html|css)$/i;
var KV_OFFSET = "tg_offset";
var KV_BOT_USER = "tg_bot_username";
var KV_CMD_SIG = "tg_cmd_sig";
var KV_ROUTES = "tg_routes_v2";
var KV_GROUP_BUF = "tg_group_buf_v2";

var PRIVATE_COMMANDS = [
  { command: "start", description: "连接并立即创建 Mio 会话" },
  { command: "new", description: "新建全新 Mio 会话" },
  { command: "stop", description: "停止当前正在生成的回复" },
  { command: "id", description: "查看当前会话 Chat ID" },
  { command: "sync", description: "重新同步官方命令菜单" },
  { command: "help", description: "查看可用指令说明" }
];

var GROUP_COMMANDS = [
  { command: "new", description: "重置本群/话题 Mio 会话" },
  { command: "stop", description: "停止当前正在生成的回复" },
  { command: "id", description: "查看当前群组与话题 ID" },
  { command: "sync", description: "重新同步官方命令菜单" },
  { command: "help", description: "查看可用指令说明" }
];

function trimStr(v) {
  return v === undefined || v === null ? "" : String(v).replace(/^\s+|\s+$/g, "");
}

function getConfig() {
  var token = trimStr(mio.config.get("bot_token"));
  if (!token) throw new Error("未配置 Telegram Bot Token");
  var apiBase = trimStr(mio.config.get("api_base")) || "https://api.telegram.org";
  apiBase = apiBase.replace(/\/+$/, "");
  var assistantId = trimStr(mio.config.get("assistant_id"));
  var allowRaw = trimStr(mio.config.get("allowed_chat_ids"));
  var allowed = [];
  if (allowRaw) {
    var parts = allowRaw.split(/[\s,，]+/);
    for (var i = 0; i < parts.length; i++) {
      var item = trimStr(parts[i]);
      if (item) allowed.push(item);
    }
  }
  return { token: token, apiBase: apiBase, assistantId: assistantId, allowed: allowed };
}

function tgCall(cfg, method, payload, timeoutMs) {
  var url = cfg.apiBase + "/bot" + cfg.token + "/" + method;
  var res = mio.http.request({
    url: url,
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload || {}),
    timeoutMs: timeoutMs || 20000
  });
  var parsed = null;
  try { parsed = JSON.parse(res.body); } catch (e) {}
  if (!res.ok || !parsed || !parsed.ok) {
    var desc = (parsed && parsed.description) ? parsed.description : ("HTTP " + res.status);
    throw new Error("Telegram " + method + " 失败：" + desc);
  }
  return parsed.result;
}

function resolveTelegramFile(cfg, fileId) {
  if (!fileId) return null;
  try {
    var info = tgCall(cfg, "getFile", { file_id: String(fileId) }, 15000);
    if (!info || !info.file_path) return null;
    return {
      filePath: info.file_path,
      fileSize: info.file_size || 0,
      url: cfg.apiBase + "/file/bot" + cfg.token + "/" + info.file_path
    };
  } catch (e) {
    mio.log.warn("getFile 失败：" + e.message);
    return null;
  }
}

function isImageMime(mime) {
  return /^image\/(jpeg|jpg|png|webp|gif|bmp)$/i.test(String(mime || ""));
}

function isTextDocument(doc) {
  if (!doc) return false;
  if (doc.file_size && doc.file_size > TEXT_DOC_MAX_BYTES) return false;
  var mime = String(doc.mime_type || "").toLowerCase();
  if (mime.indexOf("text/") === 0) return true;
  if (mime === "application/json" || mime === "application/xml" || mime === "application/javascript" || mime === "application/x-yaml") {
    return true;
  }
  return TEXT_EXT_RE.test(String(doc.file_name || ""));
}

function extractMediaFromMessage(cfg, msg) {
  var images = [];
  var notes = [];

  if (msg.photo && msg.photo.length > 0) {
    var best = msg.photo[msg.photo.length - 1];
    var photoFile = resolveTelegramFile(cfg, best && best.file_id);
    if (photoFile && photoFile.url) {
      images.push(photoFile.url);
    } else {
      notes.push("[图片下载链接获取失败]");
    }
  }

  if (msg.document && msg.document.file_id) {
    var doc = msg.document;
    var docName = trimStr(doc.file_name) || "file";
    var docMime = trimStr(doc.mime_type);
    var docFile = resolveTelegramFile(cfg, doc.file_id);
    if (isImageMime(docMime) && docFile && docFile.url) {
      images.push(docFile.url);
    } else if (docFile && docFile.url && isTextDocument(doc)) {
      try {
        var dl = mio.http.get(docFile.url);
        if (dl && dl.ok && dl.body) {
          var content = dl.body.length > TEXT_DOC_EXCERPT_LEN
            ? (dl.body.slice(0, TEXT_DOC_EXCERPT_LEN) + "\n…（已截断）")
            : dl.body;
          notes.push("[文件内容 · " + docName + "]\n" + content);
        } else {
          notes.push("[文件 · " + docName + (docMime ? (" (" + docMime + ")") : "") + "] " + docFile.url);
        }
      } catch (e) {
        mio.log.warn("读取文本文件失败：" + e.message);
        notes.push("[文件 · " + docName + (docMime ? (" (" + docMime + ")") : "") + "] " + docFile.url);
      }
    } else {
      var meta = docMime ? (" (" + docMime + ")") : "";
      var sizeText = doc.file_size ? (", " + doc.file_size + "B") : "";
      notes.push("[文件 · " + docName + meta + sizeText + "]" + (docFile && docFile.url ? (" " + docFile.url) : ""));
    }
  }

  if (msg.voice && msg.voice.file_id) {
    var voiceFile = resolveTelegramFile(cfg, msg.voice.file_id);
    var voiceHandled = false;
    if (voiceFile && voiceFile.url && typeof mio.voice === "object" && mio.voice && typeof mio.voice.asr === "function") {
      try {
        var audioRes = mio.http.request({
          url: voiceFile.url,
          method: "GET",
          responseType: "base64",
          timeoutMs: 30000
        });
        if (audioRes && audioRes.ok && audioRes.body) {
          var asrRes = mio.voice.asr(audioRes.body, { fileName: "voice.ogg" });
          var transcript = trimStr(asrRes && asrRes.text);
          if (transcript) {
            notes.push("[语音转文字] " + transcript);
            voiceHandled = true;
          }
        }
      } catch (e) {
        mio.log.warn("语音识别失败，已降级为语音链接：" + e.message);
      }
    }
    if (!voiceHandled) {
      var dur = msg.voice.duration ? (" " + msg.voice.duration + "s") : "";
      notes.push("[语音消息" + dur + "]" + (voiceFile && voiceFile.url ? (" " + voiceFile.url) : ""));
    }
  }

  if (msg.video && msg.video.file_id) {
    var videoFile = resolveTelegramFile(cfg, msg.video.file_id);
    var vName = trimStr(msg.video.file_name);
    var vDur = msg.video.duration ? (" " + msg.video.duration + "s") : "";
    notes.push("[视频" + (vName ? (" · " + vName) : "") + vDur + "]" + (videoFile && videoFile.url ? (" " + videoFile.url) : ""));
  }

  if (msg.audio && msg.audio.file_id) {
    var audioFile = resolveTelegramFile(cfg, msg.audio.file_id);
    var aName = trimStr(msg.audio.file_name || msg.audio.title);
    var aDur = msg.audio.duration ? (" " + msg.audio.duration + "s") : "";
    notes.push("[音频" + (aName ? (" · " + aName) : "") + aDur + "]" + (audioFile && audioFile.url ? (" " + audioFile.url) : ""));
  }

  if (msg.sticker && msg.sticker.file_id) {
    var emoji = trimStr(msg.sticker.emoji);
    if (msg.sticker.is_animated || msg.sticker.is_video) {
      notes.push("[动态贴纸" + (emoji ? (" " + emoji) : "") + "]");
    } else {
      var stFile = resolveTelegramFile(cfg, msg.sticker.file_id);
      if (stFile && stFile.url) {
        images.push(stFile.url);
        if (emoji) notes.push("[贴纸 " + emoji + "]");
      } else {
        notes.push("[贴纸" + (emoji ? (" " + emoji) : "") + "]");
      }
    }
  }

  return { images: images, notes: notes };
}

function extFromMime(mime) {
  var m = String(mime || "").toLowerCase();
  if (m.indexOf("jpeg") >= 0 || m.indexOf("jpg") >= 0) return "jpg";
  if (m.indexOf("webp") >= 0) return "webp";
  if (m.indexOf("gif") >= 0) return "gif";
  return "png";
}

function sendTelegramPhoto(cfg, chatId, threadId, replyToId, imageRef) {
  var ref = trimStr(imageRef);
  if (!ref) return false;
  var publicUrl = null;
  if (/^https?:\/\//i.test(ref)) {
    publicUrl = ref;
  } else if (typeof mio.media === "object" && mio.media && typeof mio.media.outboundUrl === "function") {
    try {
      publicUrl = mio.media.outboundUrl(ref);
    } catch (e) {
      mio.log.warn("outboundUrl 查询失败：" + e.message);
    }
  }

  if (publicUrl) {
    var payload = { chat_id: chatId, photo: publicUrl };
    if (threadId) payload.message_thread_id = Number(threadId);
    if (replyToId) {
      payload.reply_parameters = { message_id: Number(replyToId), allow_sending_without_reply: true };
    }
    tgCall(cfg, "sendPhoto", payload, 30000);
    return true;
  }

  if (typeof mio.media === "object" && mio.media && typeof mio.media.toBase64 === "function") {
    var b64 = mio.media.toBase64(ref);
    if (b64 && b64.base64) {
      var mime = b64.mime || "image/png";
      var parts = [{ name: "chat_id", value: String(chatId) }];
      if (threadId) parts.push({ name: "message_thread_id", value: String(threadId) });
      if (replyToId) {
        parts.push({
          name: "reply_parameters",
          value: JSON.stringify({ message_id: Number(replyToId), allow_sending_without_reply: true })
        });
      }
      parts.push({
        name: "photo",
        filename: "mio_image." + extFromMime(mime),
        contentType: mime,
        base64: b64.base64
      });
      var url = cfg.apiBase + "/bot" + cfg.token + "/sendPhoto";
      var res = mio.http.request({
        url: url,
        method: "POST",
        multipart: parts,
        timeoutMs: 45000
      });
      var parsed = null;
      try { parsed = JSON.parse(res.body); } catch (e) {}
      if (!res.ok || !parsed || !parsed.ok) {
        var desc = (parsed && parsed.description) ? parsed.description : ("HTTP " + res.status);
        throw new Error("Telegram sendPhoto 上传失败：" + desc);
      }
      return true;
    }
  }
  return false;
}

function ensureBotUsername(cfg) {
  var cached = trimStr(mio.kv.get(KV_BOT_USER));
  if (cached) return cached;
  var me = tgCall(cfg, "getMe", {}, 15000);
  var uname = trimStr(me && me.username);
  if (uname) mio.kv.set(KV_BOT_USER, uname);
  return uname;
}

function syncCommands(cfg, force) {
  var sig = cfg.token.slice(-8) + ":v2";
  if (!force && mio.kv.get(KV_CMD_SIG) === sig) return;
  tgCall(cfg, "setMyCommands", { commands: PRIVATE_COMMANDS }, 15000);
  tgCall(cfg, "setMyCommands", { commands: PRIVATE_COMMANDS, scope: { type: "all_private_chats" } }, 15000);
  tgCall(cfg, "setMyCommands", { commands: GROUP_COMMANDS, scope: { type: "all_group_chats" } }, 15000);
  try {
    tgCall(cfg, "setChatMenuButton", { menu_button: { type: "commands" } }, 15000);
  } catch (e) {
    mio.log.warn("setChatMenuButton 跳过：" + e.message);
  }
  mio.kv.set(KV_CMD_SIG, sig);
}

function splitChunks(text, limit) {
  var content = String(text || "");
  if (content.length <= limit) return [content];
  var chunks = [];
  var pos = 0;
  while (pos < content.length) {
    var end = Math.min(pos + limit, content.length);
    if (end < content.length) {
      var cut = content.lastIndexOf("\n", end);
      if (cut > pos + Math.floor(limit / 2)) end = cut + 1;
    }
    chunks.push(content.slice(pos, end));
    pos = end;
  }
  return chunks;
}

function sendTelegramText(cfg, chatId, threadId, replyToId, text) {
  var chunks = splitChunks(text, MAX_TEXT_LEN);
  for (var i = 0; i < chunks.length; i++) {
    var body = { chat_id: chatId, text: chunks[i] };
    if (threadId) body.message_thread_id = Number(threadId);
    if (i === 0 && replyToId) {
      body.reply_parameters = { message_id: Number(replyToId), allow_sending_without_reply: true };
    }
    tgCall(cfg, "sendMessage", body, 20000);
  }
}

function isAllowed(cfg, chatId) {
  if (cfg.allowed.length === 0) return true;
  for (var i = 0; i < cfg.allowed.length; i++) {
    if (cfg.allowed[i] === String(chatId)) return true;
  }
  return false;
}

function routeKeyOf(chatId, threadId) {
  return threadId ? ("tg:" + chatId + ":t:" + threadId) : ("tg:" + chatId);
}

function loadRouteStore() {
  var store = mio.kv.getJson(KV_ROUTES, null);
  if (!store || typeof store !== "object") store = { byRoute: {}, bySession: {} };
  if (!store.byRoute) store.byRoute = {};
  if (!store.bySession) store.bySession = {};
  return store;
}

function saveRouteStore(store) {
  mio.kv.setJson(KV_ROUTES, store);
}

function removeRouteBySession(sessionId) {
  var store = loadRouteStore();
  var rKey = store.bySession[sessionId];
  if (rKey) {
    delete store.byRoute[rKey];
    delete store.bySession[sessionId];
    saveRouteStore(store);
  }
}

// 核心逻辑：确保该 Telegram 聊天已绑定一个真实存在的 Mio 会话；
// forceNew=true 时立刻建新会话覆盖旧绑定；旧会话若在 App 内被删除则自动新建。
function ensureSession(cfg, chatId, threadId, displayName, forceNew) {
  var rKey = routeKeyOf(chatId, threadId);
  var store = loadRouteStore();
  var existing = store.byRoute[rKey];
  if (!forceNew && existing && existing.sessionId) {
    var live = mio.sessions.get(existing.sessionId);
    if (live) return { session: live, route: existing, created: false };
    delete store.bySession[existing.sessionId];
  }
  if (existing && existing.sessionId) {
    delete store.bySession[existing.sessionId];
  }
  var label = trimStr(displayName) || String(chatId);
  var title = "Telegram · " + label.slice(0, 24);
  var created = mio.sessions.create({
    assistantId: cfg.assistantId || null,
    title: title
  });
  var record = {
    routeKey: rKey,
    sessionId: created.id,
    chatId: String(chatId),
    threadId: threadId ? String(threadId) : null,
    lastMessageId: null,
    title: created.title
  };
  store.byRoute[rKey] = record;
  store.bySession[created.id] = rKey;
  saveRouteStore(store);
  return { session: created, route: record, created: true };
}

function updateLastMessageId(chatId, threadId, messageId) {
  var rKey = routeKeyOf(chatId, threadId);
  var store = loadRouteStore();
  if (store.byRoute[rKey]) {
    store.byRoute[rKey].lastMessageId = messageId ? String(messageId) : null;
    saveRouteStore(store);
  }
}

function loadGroupBuffers() {
  var data = mio.kv.getJson(KV_GROUP_BUF, null);
  return (data && typeof data === "object") ? data : {};
}

function pushGroupBuffer(rKey, line) {
  var all = loadGroupBuffers();
  var list = all[rKey] || [];
  list.push(line);
  if (list.length > GROUP_BUFFER_LIMIT) list = list.slice(list.length - GROUP_BUFFER_LIMIT);
  all[rKey] = list;
  mio.kv.setJson(KV_GROUP_BUF, all);
}

function drainGroupBuffer(rKey) {
  var all = loadGroupBuffers();
  var list = all[rKey] || [];
  if (list.length > 0) {
    delete all[rKey];
    mio.kv.setJson(KV_GROUP_BUF, all);
  }
  return list;
}

function parseCommand(text, botUsername) {
  var t = trimStr(text);
  if (t.charAt(0) !== "/") return null;
  var m = /^\/([a-zA-Z0-9_]+)(?:@([a-zA-Z0-9_]+))?(?:\s+([\s\S]*))?$/.exec(t);
  if (!m) return null;
  var targetBot = m[2] ? m[2].toLowerCase() : "";
  if (targetBot && botUsername && targetBot !== botUsername.toLowerCase()) return null;
  return { name: m[1].toLowerCase(), arg: trimStr(m[3] || "") };
}

function isMentioned(msg, text, botUsername) {
  if (!botUsername) return false;
  var needle = "@" + botUsername.toLowerCase();
  return String(text || "").toLowerCase().indexOf(needle) >= 0;
}

function isReplyToBot(msg, botUsername) {
  var reply = msg.reply_to_message;
  if (!reply || !reply.from) return false;
  if (!reply.from.is_bot) return false;
  if (!botUsername) return true;
  return String(reply.from.username || "").toLowerCase() === botUsername.toLowerCase();
}

function senderDisplayName(msg) {
  var from = msg.from || {};
  var name = trimStr((from.first_name || "") + " " + (from.last_name || ""));
  return name || trimStr(from.username) || (from.id ? String(from.id) : "");
}

function chatDisplayTitle(msg) {
  var chat = msg.chat || {};
  if (chat.type === "private") return senderDisplayName(msg) || String(chat.id);
  return trimStr(chat.title) || String(chat.id);
}

function handleCommand(cfg, cmd, msg, chatId, threadId, msgId) {
  var rKey = routeKeyOf(chatId, threadId);
  var titleLabel = chatDisplayTitle(msg);
  if (cmd.name === "start") {
    var bound = ensureSession(cfg, chatId, threadId, titleLabel, false);
    var statusText = bound.created
      ? ("已连接 Mio，并已为你创建新会话「" + bound.session.title + "」。")
      : ("已连接 Mio，当前绑定会话「" + bound.session.title + "」。");
    sendTelegramText(cfg, chatId, threadId, msgId,
      statusText + "\n直接发送文字、图片、文件或语音即可对话。\n\n常用指令：\n/new 新建会话\n/stop 停止当前回复\n/id 查看 Chat ID\n/help 查看说明");
    return true;
  }
  if (cmd.name === "new") {
    drainGroupBuffer(rKey);
    var fresh = ensureSession(cfg, chatId, threadId, titleLabel, true);
    sendTelegramText(cfg, chatId, threadId, msgId, "已为你创建全新 Mio 会话「" + fresh.session.title + "」。");
    return true;
  }
  if (cmd.name === "stop") {
    var store = loadRouteStore();
    var rec = store.byRoute[rKey];
    var stopped = rec && rec.sessionId ? mio.agent.stop(rec.sessionId) : false;
    sendTelegramText(cfg, chatId, threadId, msgId, stopped ? "已停止当前生成。" : "当前没有正在运行的回复。");
    return true;
  }
  if (cmd.name === "id") {
    var info = "Chat ID: " + chatId + (threadId ? ("\nThread ID: " + threadId) : "");
    sendTelegramText(cfg, chatId, threadId, msgId, info);
    return true;
  }
  if (cmd.name === "sync") {
    syncCommands(cfg, true);
    sendTelegramText(cfg, chatId, threadId, msgId, "已重新向 Telegram 同步命令菜单（若未刷新请退出重进聊天）。");
    return true;
  }
  if (cmd.name === "help") {
    sendTelegramText(cfg, chatId, threadId, msgId,
      "Telegram Bot × Mio 可用指令：\n" +
      "/start - 连接并立即创建 Mio 会话\n" +
      "/new - 创建全新 Mio 会话\n" +
      "/stop - 停止当前正在生成的回复\n" +
      "/id - 查看当前 Chat ID 与话题 ID\n" +
      "/sync - 重新同步官方命令菜单\n" +
      "支持文字、图片、文件与语音消息；群聊中 @机器人 或回复机器人消息即可触发。");
    return true;
  }
  return false;
}

// 生命周期钩子 1：插件启动时自动同步身份与官方命令菜单（无需 UI 开关）
function on_start() {
  var cfg = getConfig();
  ensureBotUsername(cfg);
  syncCommands(cfg, false);
}

// 生命周期钩子 2：后台长轮询拉取 Telegram 新消息，插件自主完成建会话与投递
function on_poll() {
  var cfg = getConfig();
  var botUsername = ensureBotUsername(cfg);
  syncCommands(cfg, false);

  var offsetRaw = trimStr(mio.kv.get(KV_OFFSET));
  var offset = offsetRaw ? parseInt(offsetRaw, 10) : 0;
  var req = { timeout: 25, allowed_updates: ["message"] };
  if (offset > 0) req.offset = offset;

  var updates = tgCall(cfg, "getUpdates", req, 35000);
  if (!updates || !updates.length) return;

  var nextOffset = offset;
  for (var i = 0; i < updates.length; i++) {
    var u = updates[i];
    if (u.update_id >= nextOffset) nextOffset = u.update_id + 1;
    var msg = u.message;
    if (!msg || !msg.chat) continue;
    if (msg.from && msg.from.is_bot) continue;

    var chatId = String(msg.chat.id);
    if (!isAllowed(cfg, chatId)) continue;

    var threadId = msg.message_thread_id ? String(msg.message_thread_id) : null;
    var msgId = msg.message_id ? String(msg.message_id) : null;
    var rawText = trimStr(msg.text || msg.caption || "");

    if (rawText) {
      var cmd = parseCommand(rawText, botUsername);
      if (cmd && handleCommand(cfg, cmd, msg, chatId, threadId, msgId)) continue;
    }

    var media = extractMediaFromMessage(cfg, msg);
    var parts = [];
    if (rawText) parts.push(rawText);
    for (var n = 0; n < media.notes.length; n++) {
      parts.push(media.notes[n]);
    }
    var text = parts.join("\n\n");
    var images = media.images;
    if (!text && images.length === 0) continue;

    var isGroup = msg.chat.type === "group" || msg.chat.type === "supergroup";
    var rKey = routeKeyOf(chatId, threadId);
    var sender = senderDisplayName(msg);

    if (isGroup) {
      var triggered = isMentioned(msg, rawText, botUsername) || isReplyToBot(msg, botUsername);
      if (!triggered) {
        var summary = text || ("[图片×" + images.length + "]");
        pushGroupBuffer(rKey, "[" + sender + "] " + summary);
        continue;
      }
      var history = drainGroupBuffer(rKey);
      var promptParts = [];
      if (history.length > 0) {
        promptParts.push("[群聊近期上下文]\n" + history.join("\n"));
      }
      var curLabel = text || ("[发送了 " + images.length + " 张图片]");
      promptParts.push("[当前群聊消息 · " + sender + "]\n" + curLabel);
      text = promptParts.join("\n\n");
    }

    var bound = ensureSession(cfg, chatId, threadId, chatDisplayTitle(msg), false);
    updateLastMessageId(chatId, threadId, msgId);
    var sendInput = images.length > 0 ? { text: text, images: images } : { text: text };
    mio.agent.send(bound.session.id, sendInput);
  }

  if (nextOffset !== offset) mio.kv.set(KV_OFFSET, String(nextOffset));
}

// 生命周期钩子 3：接收 Mio 宿主回合事件（隐私隔离：只收到本插件触发的回合）
function on_event(ev) {
  if (!ev || !ev.type) return;
  if (ev.type === "session.deleted") {
    removeRouteBySession(ev.sessionId);
    return;
  }
  var store = loadRouteStore();
  var rKey = store.bySession[ev.sessionId];
  if (!rKey) return;
  var route = store.byRoute[rKey];
  if (!route) return;
  var cfg = getConfig();

  if (ev.type === "turn.failed") {
    sendTelegramText(cfg, route.chatId, route.threadId, route.lastMessageId, "⚠️ 回复失败：" + (ev.error || "未知错误"));
    return;
  }
  if (ev.type === "turn.ended") {
    var replyText = trimStr(ev.text);
    var replyImages = (ev.images && ev.images.length) ? ev.images : [];
    var hasText = !!(replyText && replyText !== NO_REPLY_MARKER);
    if (!hasText && replyImages.length === 0) return;
    var replied = false;
    if (hasText) {
      sendTelegramText(cfg, route.chatId, route.threadId, route.lastMessageId, replyText);
      replied = true;
    }
    for (var i = 0; i < replyImages.length; i++) {
      try {
        sendTelegramPhoto(cfg, route.chatId, route.threadId, replied ? null : route.lastMessageId, replyImages[i]);
        replied = true;
      } catch (e) {
        mio.log.warn("发送图片失败：" + e.message);
      }
    }
  }
}
