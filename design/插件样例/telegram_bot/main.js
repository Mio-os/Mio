// Telegram Bot 插件 v2.0.0（纯外部逻辑，基于 Mio 宿主 API）
// 所有业务规则完全由本插件自主决定：
// - on_start：自动获取 Bot 身份并向 Telegram 注册官方 / 命令菜单
// - /start 与 /new：立即调用 mio.sessions.create(...) 创建真实 Mio 会话并绑定
// - 群聊缓冲与触发、命令处理、长文分段、NO_REPLY 与失败回发全在本插件内闭环

var MAX_TEXT_LEN = 4000;
var GROUP_BUFFER_LIMIT = 30;
var NO_REPLY_MARKER = "NO_REPLY";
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
      statusText + "\n直接发送消息即可对话。\n\n常用指令：\n/new 新建会话\n/stop 停止当前回复\n/id 查看 Chat ID\n/help 查看说明");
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
      "群聊中 @机器人 或回复机器人消息即可触发对话。");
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
    var text = trimStr(msg.text || msg.caption || "");
    if (!text) continue;

    var cmd = parseCommand(text, botUsername);
    if (cmd && handleCommand(cfg, cmd, msg, chatId, threadId, msgId)) continue;

    var isGroup = msg.chat.type === "group" || msg.chat.type === "supergroup";
    var rKey = routeKeyOf(chatId, threadId);
    var sender = senderDisplayName(msg);

    if (isGroup) {
      var triggered = isMentioned(msg, text, botUsername) || isReplyToBot(msg, botUsername);
      if (!triggered) {
        pushGroupBuffer(rKey, "[" + sender + "] " + text);
        continue;
      }
      var history = drainGroupBuffer(rKey);
      var promptParts = [];
      if (history.length > 0) {
        promptParts.push("[群聊近期上下文]\n" + history.join("\n"));
      }
      promptParts.push("[当前群聊消息 · " + sender + "]\n" + text);
      text = promptParts.join("\n\n");
    }

    var bound = ensureSession(cfg, chatId, threadId, chatDisplayTitle(msg), false);
    updateLastMessageId(chatId, threadId, msgId);
    mio.agent.send(bound.session.id, { text: text });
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
    if (!replyText || replyText === NO_REPLY_MARKER) return;
    sendTelegramText(cfg, route.chatId, route.threadId, route.lastMessageId, replyText);
  }
}

// 可选 AI 工具：允许 Mio 助手主动向指定 Telegram chat_id 发消息
function telegram_send_message(args) {
  var cfg = getConfig();
  var chatId = trimStr(args && args.chat_id);
  var text = trimStr(args && args.text);
  var threadId = trimStr(args && args.thread_id) || null;
  if (!chatId) throw new Error("缺少 chat_id 参数");
  if (!text) throw new Error("缺少 text 参数");
  sendTelegramText(cfg, chatId, threadId, null, text);
  return "已发送消息到 Telegram chat_id=" + chatId + (threadId ? (" (thread=" + threadId + ")") : "");
}
