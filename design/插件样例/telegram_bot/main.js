// Mio Telegram Bot 扩展插件（100% 走公共 mio.* API，零宿主私有调用）
// 兼容保守 ES5 语法，适配内置 Rhino 沙箱。

var TG_COMMANDS_VERSION = "v2";
var TG_MAX_TEXT_LEN = 4000;
var TG_POLL_TIMEOUT_SEC = 25;
var TG_POLL_HTTP_TIMEOUT_MS = 40000;

var PRIVATE_COMMANDS = [
  { command: "start", description: "开始使用并查看当前 Chat ID" },
  { command: "new", description: "开启新对话（重置上下文）" },
  { command: "stop", description: "停止当前正在生成的回复" },
  { command: "id", description: "查看当前会话与话题 ID" },
  { command: "status", description: "查看机器人连接与权限状态" },
  { command: "sync", description: "重新注册官方 / 命令菜单" },
  { command: "help", description: "查看可用命令与说明" }
];

var GROUP_COMMANDS = [
  { command: "ask", description: "向助手提问（群内免 @ 触发）" },
  { command: "new", description: "重置本群/本话题上下文" },
  { command: "stop", description: "停止当前正在生成的回复" },
  { command: "id", description: "查看当前群组与话题 ID" },
  { command: "status", description: "查看机器人状态" },
  { command: "help", description: "查看群聊使用说明" }
];

function trimStr(v) {
  return v == null ? "" : String(v).replace(/^\s+|\s+$/g, "");
}

function getApiBase() {
  var base = trimStr(mio.config.get("api_base"));
  if (!base) base = "https://api.telegram.org";
  return base.replace(/\/+$/, "");
}

function getToken() {
  var token = trimStr(mio.config.get("bot_token"));
  if (!token) throw new Error("未配置 Bot Token");
  return token;
}

function simpleHash(str) {
  var h = 2166136261;
  for (var i = 0; i < str.length; i++) {
    h ^= str.charCodeAt(i);
    h += (h << 1) + (h << 4) + (h << 7) + (h << 8) + (h << 24);
  }
  return String(h >>> 0);
}

function tgCall(method, payload, timeoutMs) {
  var url = getApiBase() + "/bot" + getToken() + "/" + method;
  var res = mio.http.request({
    method: "POST",
    url: url,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload || {}),
    timeoutMs: timeoutMs || 20000
  });
  var parsed = null;
  try {
    parsed = JSON.parse(res.body || "{}");
  } catch (e) {
    throw new Error("Telegram " + method + " 响应非 JSON（HTTP " + res.status + "）");
  }
  if (!res.ok || !parsed.ok) {
    var desc = parsed.description || ("HTTP " + res.status);
    var err = new Error("Telegram " + method + " 失败：" + desc);
    err.httpStatus = res.status;
    throw err;
  }
  return parsed.result;
}

function registerOfficialCommands() {
  // 同时注册 default、私聊与群聊三个作用域，并显式点亮输入框左下角官方 Menu（commands）按钮。
  tgCall("setMyCommands", {
    commands: PRIVATE_COMMANDS,
    scope: { type: "default" }
  }, 15000);
  tgCall("setMyCommands", {
    commands: PRIVATE_COMMANDS,
    scope: { type: "all_private_chats" }
  }, 15000);
  tgCall("setMyCommands", {
    commands: GROUP_COMMANDS,
    scope: { type: "all_group_chats" }
  }, 15000);
  try {
    tgCall("setChatMenuButton", {
      menu_button: { type: "commands" }
    }, 15000);
  } catch (e) {
    // 忽略低版本兼容错误，不影响命令注册主流程
  }
}

function ensureBootstrapped() {
  var sig = simpleHash(getApiBase() + "|" + getToken());
  var savedSig = mio.kv.get("bot_sig");
  var botId = mio.kv.get("bot_id");
  var botUsername = mio.kv.get("bot_username");

  if (savedSig !== sig || !botId || !botUsername) {
    var me = tgCall("getMe", {}, 15000);
    botId = String(me.id);
    botUsername = String(me.username || "");
    mio.kv.set("bot_sig", sig);
    mio.kv.set("bot_id", botId);
    mio.kv.set("bot_username", botUsername);
    mio.kv.remove("commands_sig");
  }

  var regFlag = trimStr(mio.config.get("register_commands")).toLowerCase();
  if (regFlag !== "false") {
    var cmdSig = sig + "|" + TG_COMMANDS_VERSION;
    if (mio.kv.get("commands_sig") !== cmdSig) {
      registerOfficialCommands();
      mio.kv.set("commands_sig", cmdSig);
    }
  }

  return { id: botId, username: botUsername };
}

function parseWhitelist() {
  var raw = trimStr(mio.config.get("allowed_chat_ids"));
  if (!raw) return null;
  var parts = raw.split(/[\s,;，；]+/);
  var set = {};
  var count = 0;
  for (var i = 0; i < parts.length; i++) {
    var item = trimStr(parts[i]);
    if (item) {
      set[item] = true;
      count++;
    }
  }
  return count > 0 ? set : null;
}

function isAllowedChat(chatId, whitelist) {
  if (!whitelist) return true;
  return !!whitelist[String(chatId)];
}

function splitTextChunks(text, limit) {
  var src = String(text || "");
  if (src.length <= limit) return [src];
  var chunks = [];
  var pos = 0;
  while (pos < src.length) {
    if (pos + limit >= src.length) {
      chunks.push(src.slice(pos));
      break;
    }
    var slice = src.slice(pos, pos + limit);
    var breakIdx = slice.lastIndexOf("\n");
    if (breakIdx < Math.floor(limit * 0.5)) {
      breakIdx = limit;
    } else {
      breakIdx = breakIdx + 1;
    }
    chunks.push(src.slice(pos, pos + breakIdx));
    pos += breakIdx;
  }
  return chunks;
}

function sendPlainText(chatId, text, threadId, replyToMessageId) {
  var chunks = splitTextChunks(text, TG_MAX_TEXT_LEN);
  for (var i = 0; i < chunks.length; i++) {
    var payload = {
      chat_id: chatId,
      text: chunks[i]
    };
    if (threadId) {
      var tid = parseInt(String(threadId), 10);
      if (!isNaN(tid)) payload.message_thread_id = tid;
    }
    if (i === 0 && replyToMessageId) {
      var rid = parseInt(String(replyToMessageId), 10);
      if (!isNaN(rid)) {
        payload.reply_parameters = {
          message_id: rid,
          allow_sending_without_reply: true
        };
      }
    }
    tgCall("sendMessage", payload, 20000);
  }
}

function sendTypingBestEffort(chatId, threadId) {
  try {
    var payload = { chat_id: chatId, action: "typing" };
    if (threadId) {
      var tid = parseInt(String(threadId), 10);
      if (!isNaN(tid)) payload.message_thread_id = tid;
    }
    tgCall("sendChatAction", payload, 5000);
  } catch (e) {
    // 忽略 typing 状态失败，不影响主消息投递
  }
}

function senderDisplayName(from) {
  if (!from) return "用户";
  var full = trimStr((from.first_name || "") + " " + (from.last_name || ""));
  if (full) return full;
  if (from.username) return "@" + from.username;
  return String(from.id || "用户");
}

function resolveChatType(msg) {
  var rawType = msg.chat && msg.chat.type ? String(msg.chat.type) : "private";
  if (rawType === "private") return "dm";
  if (msg.message_thread_id != null && msg.is_topic_message) return "topic";
  if (msg.message_thread_id != null) return "topic";
  return "group";
}

function parseLeadingCommand(text, botUsername) {
  var trimmed = trimStr(text);
  if (trimmed.charAt(0) !== "/") return null;
  var m = /^\/([a-zA-Z0-9_]+)(?:@([a-zA-Z0-9_]+))?(?:\s+([\s\S]*))?$/.exec(trimmed);
  if (!m) return null;
  var cmd = m[1].toLowerCase();
  var target = m[2] ? m[2].toLowerCase() : "";
  var args = trimStr(m[3] || "");
  if (target && botUsername && target !== botUsername.toLowerCase()) {
    return { foreign: true, cmd: cmd, args: args };
  }
  return { foreign: false, cmd: cmd, args: args };
}

function detectMention(msg, text, botUsername) {
  if (!botUsername) return false;
  var lowerHandle = "@" + botUsername.toLowerCase();
  var entities = msg.entities || msg.caption_entities || [];
  for (var i = 0; i < entities.length; i++) {
    var ent = entities[i];
    if (ent && ent.type === "mention") {
      var seg = text.substr(ent.offset, ent.length).toLowerCase();
      if (seg === lowerHandle) return true;
    }
  }
  return text.toLowerCase().indexOf(lowerHandle) >= 0;
}

function stripBotMention(text, botUsername) {
  if (!botUsername) return trimStr(text);
  var re = new RegExp("@" + botUsername.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"), "ig");
  return trimStr(text.replace(re, " ").replace(/\s+/g, " "));
}

function buildHelpText(chatType, botUsername) {
  var handle = botUsername ? ("@" + botUsername) : "本机器人";
  if (chatType === "dm") {
    return [
      "Mio Telegram Bot 可用命令：",
      "/new - 开启新对话（重置上下文）",
      "/stop - 停止当前正在生成的回复",
      "/id - 查看当前 Chat ID",
      "/status - 查看当前连接状态",
      "/help - 查看帮助",
      "",
      "直接发送消息即可与绑定的 Mio 助手对话。"
    ].join("\n");
  }
  return [
    "Mio Telegram Bot 群聊说明：",
    "· 在群里 " + handle + "、回复机器人消息，或使用 /ask <问题> 即可触发回复。",
    "· 未触发的群聊消息会自动静默缓冲，触发时一并作为背景上下文。",
    "",
    "可用命令：",
    "/ask <问题> - 显式向助手提问",
    "/new - 重置本群/本话题上下文",
    "/stop - 停止当前正在生成的回复",
    "/id - 查看当前群组与话题 ID",
    "/status - 查看机器人状态"
  ].join("\n");
}

function handleCommand(cmdInfo, ctx, bot) {
  var ref = {
    chatType: ctx.chatType,
    chatId: ctx.chatId,
    threadId: ctx.threadId,
    senderId: ctx.senderId
  };
  if (cmdInfo.cmd === "start") {
    var lines = [
      "已连接到 Mio（" + (bot.username ? ("@" + bot.username) : "Telegram Bot") + "）。",
      "当前 Chat ID：" + ctx.chatId
    ];
    if (ctx.threadId) lines.push("当前 Topic ID：" + ctx.threadId);
    lines.push("", buildHelpText(ctx.chatType, bot.username));
    sendPlainText(ctx.chatId, lines.join("\n"), ctx.threadId, ctx.messageId);
    return true;
  }
  if (cmdInfo.cmd === "id") {
    var idLines = [
      "Chat ID：" + ctx.chatId,
      "类型：" + ctx.chatType,
      "User ID：" + ctx.senderId
    ];
    if (ctx.threadId) idLines.push("Topic ID：" + ctx.threadId);
    sendPlainText(ctx.chatId, idLines.join("\n"), ctx.threadId, ctx.messageId);
    return true;
  }
  if (cmdInfo.cmd === "help") {
    sendPlainText(ctx.chatId, buildHelpText(ctx.chatType, bot.username), ctx.threadId, ctx.messageId);
    return true;
  }
  if (cmdInfo.cmd === "status") {
    var whitelist = parseWhitelist();
    var st = [
      "Bot：" + (bot.username ? ("@" + bot.username) : bot.id),
      "当前场景：" + ctx.chatType + "（" + ctx.chatId + "）",
      "白名单：" + (whitelist ? "已启用（已放行）" : "未限制"),
      "命令菜单：" + (trimStr(mio.config.get("register_commands")).toLowerCase() === "false" ? "手动" : "自动同步")
    ].join("\n");
    sendPlainText(ctx.chatId, st, ctx.threadId, ctx.messageId);
    return true;
  }
  if (cmdInfo.cmd === "new" || cmdInfo.cmd === "reset") {
    mio.channel.resetSession(ref);
    sendPlainText(ctx.chatId, "已开启新对话，下一条消息将从全新上下文开始。", ctx.threadId, ctx.messageId);
    return true;
  }
  if (cmdInfo.cmd === "stop") {
    var stopped = mio.channel.stop(ref);
    sendPlainText(
      ctx.chatId,
      stopped ? "已停止当前生成。" : "当前没有正在进行的生成。",
      ctx.threadId,
      ctx.messageId
    );
    return true;
  }
  if (cmdInfo.cmd === "sync") {
    registerOfficialCommands();
    sendPlainText(
      ctx.chatId,
      "已重新同步官方 / 命令菜单（若客户端未刷新，退出本聊天再重新进入即可看到）。",
      ctx.threadId,
      ctx.messageId
    );
    return true;
  }
  if (cmdInfo.cmd === "ask") {
    if (!cmdInfo.args) {
      sendPlainText(ctx.chatId, "用法：/ask 你的问题", ctx.threadId, ctx.messageId);
      return true;
    }
    sendTypingBestEffort(ctx.chatId, ctx.threadId);
    mio.channel.emit({
      chatType: ctx.chatType,
      chatId: ctx.chatId,
      threadId: ctx.threadId,
      messageId: ctx.messageId,
      senderId: ctx.senderId,
      senderName: ctx.senderName,
      text: cmdInfo.args,
      mentioned: true,
      replyToBot: false
    });
    return true;
  }
  return false;
}

function fetchUpdates(offset) {
  var payload = {
    timeout: TG_POLL_TIMEOUT_SEC,
    allowed_updates: ["message"]
  };
  if (offset > 0) payload.offset = offset;
  try {
    return tgCall("getUpdates", payload, TG_POLL_HTTP_TIMEOUT_MS);
  } catch (e) {
    if (e && e.httpStatus === 409) {
      tgCall("deleteWebhook", { drop_pending_updates: false }, 15000);
      return tgCall("getUpdates", payload, TG_POLL_HTTP_TIMEOUT_MS);
    }
    throw e;
  }
}

// 通道入站长轮询（由 Mio ChannelHost 周期驱动）
function on_poll() {
  var bot = ensureBootstrapped();
  var whitelist = parseWhitelist();
  var rawOffset = mio.kv.get("update_offset");
  var offset = rawOffset ? parseInt(rawOffset, 10) : 0;
  if (isNaN(offset)) offset = 0;

  var updates = fetchUpdates(offset);
  if (!updates || !updates.length) return;

  var nextOffset = offset;
  for (var i = 0; i < updates.length; i++) {
    var u = updates[i];
    if (u && typeof u.update_id === "number" && u.update_id >= nextOffset) {
      nextOffset = u.update_id + 1;
    }
  }
  if (nextOffset > offset) {
    mio.kv.set("update_offset", String(nextOffset));
  }

  for (var j = 0; j < updates.length; j++) {
    var msg = updates[j] && updates[j].message;
    if (!msg || !msg.chat) continue;
    // 忽略 Bot 自身发出的消息，防回环
    if (msg.from && String(msg.from.id) === bot.id) continue;

    var chatId = String(msg.chat.id);
    if (!isAllowedChat(chatId, whitelist)) continue;

    var text = msg.text != null ? String(msg.text) : (msg.caption != null ? String(msg.caption) : "");
    if (!trimStr(text)) continue;

    var chatType = resolveChatType(msg);
    var threadId = msg.message_thread_id != null ? String(msg.message_thread_id) : null;
    var messageId = msg.message_id != null ? String(msg.message_id) : null;
    var senderId = msg.from && msg.from.id != null ? String(msg.from.id) : "";
    var senderName = senderDisplayName(msg.from);

    var cmdInfo = parseLeadingCommand(text, bot.username);
    if (cmdInfo) {
      if (cmdInfo.foreign) continue;
      if (handleCommand(cmdInfo, {
        chatType: chatType,
        chatId: chatId,
        threadId: threadId,
        messageId: messageId,
        senderId: senderId,
        senderName: senderName
      }, bot)) {
        continue;
      }
    }

    var mentioned = chatType !== "dm" && detectMention(msg, text, bot.username);
    var replyToBot = !!(
      msg.reply_to_message &&
      msg.reply_to_message.from &&
      String(msg.reply_to_message.from.id) === bot.id
    );
    var cleanText = mentioned ? stripBotMention(text, bot.username) : trimStr(text);
    if (!cleanText) cleanText = trimStr(text);

    if (chatType === "dm" || mentioned || replyToBot) {
      sendTypingBestEffort(chatId, threadId);
    }

    mio.channel.emit({
      chatType: chatType,
      chatId: chatId,
      threadId: threadId,
      messageId: messageId,
      senderId: senderId,
      senderName: senderName,
      text: cleanText,
      mentioned: mentioned,
      replyToBot: replyToBot
    });
  }
}

// 通道出站回发（由 Mio ChannelHost 在助手回复完成后自动调用）
function on_send(out) {
  if (!out || !out.chatId) return;
  var text = trimStr(out.text || "");
  if (text) {
    sendPlainText(out.chatId, text, out.threadId, out.replyToMessageId);
  }
  var images = out.images || [];
  for (var i = 0; i < images.length; i++) {
    var img = trimStr(images[i]);
    if (/^https?:\/\//i.test(img)) {
      var payload = { chat_id: out.chatId, photo: img };
      if (out.threadId) {
        var tid = parseInt(String(out.threadId), 10);
        if (!isNaN(tid)) payload.message_thread_id = tid;
      }
      tgCall("sendPhoto", payload, 25000);
    }
  }
}

// 主动工具 1：供助手或自动化任务向指定 Telegram 聊天发送消息
function telegram_send_message(args) {
  var chatId = trimStr(args && args.chat_id);
  var text = trimStr(args && args.text);
  var threadId = args && args.thread_id ? trimStr(args.thread_id) : null;
  if (!chatId) return "缺少参数 chat_id";
  if (!text) return "缺少参数 text";
  sendPlainText(chatId, text, threadId, null);
  return "已发送到 Telegram（chat_id=" + chatId + (threadId ? (", thread_id=" + threadId) : "") + "）";
}

// 主动工具 2：手动同步官方 / 命令菜单
function telegram_sync_commands(args) {
  var bot = ensureBootstrapped();
  registerOfficialCommands();
  return "已同步 Telegram 官方命令菜单（私聊 " + PRIVATE_COMMANDS.length + " 项、群聊 " + GROUP_COMMANDS.length + " 项，Bot：@" + bot.username + "）";
}
