// QQ 官方 Bot 插件 v1.1.0（纯外部逻辑，基于 Mio 通用 WebSocket + HTTP + Media 宿主 API）
// - on_start：换取 AccessToken → 请求 /gateway → 建立 mio.ws 长连接
// - on_event：处理 QQ Gateway 握手（Hello/Identify/Resume/READY）、私聊/群聊 @/全量消息（含图片与附件）、
//   好友与群生命周期事件，以及 Mio 回合文字与生成图片回发（优先 R2 公网 URL，未配 R2 自动回落 Base64）
// - on_poll：定时发送 op=1 心跳、检测断连自动重连并刷新临期 AccessToken

var INTENT_GROUP_AND_C2C = 33554432; // 1 << 25
var MAX_TEXT_LEN = 1800;
var NO_REPLY_MARKER = "NO_REPLY";
var KV_TOKEN = "qq_token_v1";
var KV_WS_STATE = "qq_ws_state_v1";
var KV_ROUTES = "qq_routes_v1";

function trimStr(v) {
  return v === undefined || v === null ? "" : String(v).replace(/^\s+|\s+$/g, "");
}

function nowMs() {
  return new Date().getTime();
}

function getConfig() {
  var appId = trimStr(mio.config.get("app_id"));
  var appSecret = trimStr(mio.config.get("app_secret"));
  if (!appId || !appSecret) throw new Error("未配置 QQ Bot AppID 或 AppSecret");
  var apiBase = (trimStr(mio.config.get("api_base")) || "https://api.sgroup.qq.com").replace(/\/+$/, "");
  var tokenUrl = trimStr(mio.config.get("token_url")) || "https://bots.qq.com/app/getAppAccessToken";
  var assistantId = trimStr(mio.config.get("assistant_id"));
  var allowRaw = trimStr(mio.config.get("allowed_openids"));
  var allowed = [];
  if (allowRaw) {
    var parts = allowRaw.split(/[\s,，]+/);
    for (var i = 0; i < parts.length; i++) {
      var item = trimStr(parts[i]);
      if (item) allowed.push(item);
    }
  }
  return {
    appId: appId,
    appSecret: appSecret,
    apiBase: apiBase,
    tokenUrl: tokenUrl,
    assistantId: assistantId,
    allowed: allowed
  };
}

function ensureAccessToken(cfg, forceRefresh) {
  var cached = mio.kv.getJson(KV_TOKEN, null);
  var now = nowMs();
  if (!forceRefresh && cached && cached.appId === cfg.appId && cached.token && cached.expiresAt > now + 300000) {
    return cached.token;
  }
  var res = mio.http.request({
    url: cfg.tokenUrl,
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ appId: cfg.appId, clientSecret: cfg.appSecret }),
    timeoutMs: 15000
  });
  var data = null;
  try { data = JSON.parse(res.body); } catch (e) {}
  if (!res.ok || !data || !data.access_token) {
    var msg = (data && data.message) ? data.message : ("HTTP " + res.status);
    throw new Error("获取 QQ AccessToken 失败：" + msg);
  }
  var ttlSec = parseInt(data.expires_in, 10);
  if (!ttlSec || ttlSec < 120) ttlSec = 7200;
  mio.kv.setJson(KV_TOKEN, {
    appId: cfg.appId,
    token: String(data.access_token),
    expiresAt: now + ttlSec * 1000
  });
  return String(data.access_token);
}

function qqApiCall(cfg, method, path, payload, timeoutMs) {
  var token = ensureAccessToken(cfg, false);
  var res = mio.http.request({
    url: cfg.apiBase + path,
    method: method,
    headers: {
      "Authorization": "QQBot " + token,
      "Content-Type": "application/json"
    },
    body: payload !== undefined ? JSON.stringify(payload) : null,
    timeoutMs: timeoutMs || 20000
  });
  var parsed = null;
  try { parsed = JSON.parse(res.body); } catch (e) {}
  if (!res.ok) {
    var detail = (parsed && parsed.message) ? (parsed.message + (parsed.code ? (" (code=" + parsed.code + ")") : "")) : ("HTTP " + res.status);
    throw new Error("QQ API " + path + " 失败：" + detail);
  }
  return parsed || {};
}

function loadWsState() {
  var st = mio.kv.getJson(KV_WS_STATE, null);
  if (!st || typeof st !== "object") st = {};
  return {
    gatewayUrl: st.gatewayUrl || "",
    sessionId: st.sessionId || "",
    lastSeq: typeof st.lastSeq === "number" ? st.lastSeq : null,
    heartbeatIntervalMs: typeof st.heartbeatIntervalMs === "number" ? st.heartbeatIntervalMs : 41250,
    lastHeartbeatAt: typeof st.lastHeartbeatAt === "number" ? st.lastHeartbeatAt : 0,
    canResume: Boolean(st.canResume)
  };
}

function saveWsState(st) {
  mio.kv.setJson(KV_WS_STATE, st);
}

function connectGateway(cfg, keepSession) {
  var st = loadWsState();
  var gw = qqApiCall(cfg, "GET", "/gateway");
  var wssUrl = trimStr(gw.url);
  if (!wssUrl) throw new Error("QQ /gateway 未返回有效的 WebSocket 地址");
  st.gatewayUrl = wssUrl;
  st.canResume = Boolean(keepSession && st.sessionId);
  if (!keepSession) {
    st.sessionId = "";
    st.lastSeq = null;
  }
  st.lastHeartbeatAt = nowMs();
  saveWsState(st);
  mio.ws.connect(wssUrl, { connectionId: "qq_gateway" });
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

function messagePathOf(kind, targetId) {
  return kind === "group"
    ? ("/v2/groups/" + encodeURIComponent(targetId) + "/messages")
    : ("/v2/users/" + encodeURIComponent(targetId) + "/messages");
}

function filesPathOf(kind, targetId) {
  return kind === "group"
    ? ("/v2/groups/" + encodeURIComponent(targetId) + "/files")
    : ("/v2/users/" + encodeURIComponent(targetId) + "/files");
}

function sendQqText(cfg, route, text) {
  var chunks = splitChunks(text, MAX_TEXT_LEN);
  var path = messagePathOf(route.kind, route.targetId);
  var seq = route.msgSeq || 0;
  for (var i = 0; i < chunks.length; i++) {
    seq += 1;
    var body = { content: chunks[i], msg_type: 0, msg_seq: seq };
    if (route.lastMessageId) body.msg_id = route.lastMessageId;
    qqApiCall(cfg, "POST", path, body);
  }
  route.msgSeq = seq;
  updateRouteSeq(route.routeKey, seq);
}

function resolveUploadPayload(imgRef) {
  var ref = trimStr(imgRef);
  if (!ref) return null;
  if (/^https:\/\//i.test(ref)) {
    return { file_type: 1, url: ref, srv_send_msg: false };
  }
  if (typeof mio.media !== "object" || !mio.media) return null;
  var pubUrl = null;
  try {
    pubUrl = mio.media.outboundUrl(ref);
  } catch (e) {
    mio.log.warn("读取公网图片链接失败，尝试 Base64 回落：" + e.message);
  }
  if (pubUrl) {
    return { file_type: 1, url: pubUrl, srv_send_msg: false };
  }
  var b64 = mio.media.toBase64(ref);
  if (!b64 || !b64.base64) return null;
  return { file_type: 1, file_data: b64.base64, srv_send_msg: false };
}

function sendQqImages(cfg, route, images) {
  if (!images || !images.length) return;
  var uploadPath = filesPathOf(route.kind, route.targetId);
  var msgPath = messagePathOf(route.kind, route.targetId);
  var seq = route.msgSeq || 0;
  for (var i = 0; i < images.length; i++) {
    try {
      var uploadPayload = resolveUploadPayload(images[i]);
      if (!uploadPayload) continue;
      var uploaded = qqApiCall(cfg, "POST", uploadPath, uploadPayload, 45000);
      var fileInfo = trimStr(uploaded && uploaded.file_info);
      if (!fileInfo) {
        mio.log.warn("QQ 图片上传未返回 file_info：" + images[i]);
        continue;
      }
      seq += 1;
      var body = { msg_type: 7, media: { file_info: fileInfo }, msg_seq: seq };
      if (route.lastMessageId) body.msg_id = route.lastMessageId;
      qqApiCall(cfg, "POST", msgPath, body);
    } catch (e) {
      mio.log.warn("回发 QQ 图片失败：" + e.message);
    }
  }
  route.msgSeq = seq;
  updateRouteSeq(route.routeKey, seq);
}

function sendEventWelcome(cfg, kind, targetId, eventId, text) {
  if (!targetId || !eventId) return;
  try {
    qqApiCall(cfg, "POST", messagePathOf(kind, targetId), {
      content: text,
      msg_type: 0,
      event_id: eventId,
      msg_seq: 1
    });
  } catch (e) {
    mio.log.warn("发送 QQ 欢迎语跳过：" + e.message);
  }
}

function isAllowed(cfg, targetId, senderId) {
  if (cfg.allowed.length === 0) return true;
  for (var i = 0; i < cfg.allowed.length; i++) {
    var item = cfg.allowed[i];
    if (item === targetId || (senderId && item === senderId)) return true;
  }
  return false;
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

function removeRouteByKey(rKey) {
  var store = loadRouteStore();
  var rec = store.byRoute[rKey];
  if (rec) {
    if (rec.sessionId) delete store.bySession[rec.sessionId];
    delete store.byRoute[rKey];
    saveRouteStore(store);
  }
}

function updateRouteSeq(routeKey, seq) {
  var store = loadRouteStore();
  if (store.byRoute[routeKey]) {
    store.byRoute[routeKey].msgSeq = seq;
    saveRouteStore(store);
  }
}

function ensureSession(cfg, kind, targetId, msgId, forceNew) {
  var rKey = "qq:" + kind + ":" + targetId;
  var store = loadRouteStore();
  var existing = store.byRoute[rKey];
  if (!forceNew && existing && existing.sessionId) {
    var live = mio.sessions.get(existing.sessionId);
    if (live) {
      existing.lastMessageId = msgId || existing.lastMessageId;
      existing.msgSeq = 0;
      store.byRoute[rKey] = existing;
      saveRouteStore(store);
      return { session: live, route: existing, created: false };
    }
    delete store.bySession[existing.sessionId];
  }
  if (existing && existing.sessionId) delete store.bySession[existing.sessionId];

  var prefix = kind === "group" ? "QQ群 · " : "QQ · ";
  var created = mio.sessions.create({
    assistantId: cfg.assistantId || null,
    title: prefix + String(targetId).slice(0, 12)
  });
  var record = {
    routeKey: rKey,
    sessionId: created.id,
    kind: kind,
    targetId: String(targetId),
    lastMessageId: msgId || null,
    msgSeq: 0,
    title: created.title
  };
  store.byRoute[rKey] = record;
  store.bySession[created.id] = rKey;
  saveRouteStore(store);
  return { session: created, route: record, created: true };
}

function cleanContent(raw) {
  return trimStr(String(raw || "").replace(/<@!?\d+>/g, ""));
}

function normalizeAttachmentUrl(rawUrl) {
  var u = trimStr(rawUrl);
  if (!u) return "";
  if (u.indexOf("//") === 0) return "https:" + u;
  if (!/^https?:\/\//i.test(u)) return "https://" + u;
  return u;
}

function isImageAttachment(att) {
  var ct = trimStr(att && att.content_type).toLowerCase();
  if (ct.indexOf("image/") === 0) return true;
  var name = trimStr(att && att.filename).toLowerCase();
  return /\.(png|jpe?g|gif|webp|bmp)$/.test(name);
}

function extractAttachments(d) {
  var list = (d && d.attachments && d.attachments.length) ? d.attachments : [];
  var images = [];
  var notes = [];
  for (var i = 0; i < list.length; i++) {
    var att = list[i];
    var url = normalizeAttachmentUrl(att && att.url);
    if (!url) continue;
    if (isImageAttachment(att)) {
      images.push(url);
    } else {
      var label = trimStr(att && att.filename) || trimStr(att && att.content_type) || "文件";
      var ct = trimStr(att && att.content_type);
      notes.push("[附件 · " + label + (ct ? (" (" + ct + ")") : "") + "] " + url);
    }
  }
  return { images: images, notes: notes };
}

function handleCommand(cfg, text, kind, targetId, senderId, msgId) {
  var m = /^\/([a-zA-Z0-9_]+)(?:\s+([\s\S]*))?$/.exec(text);
  if (!m) return false;
  var name = m[1].toLowerCase();
  var rKey = "qq:" + kind + ":" + targetId;
  var tempRoute = { routeKey: rKey, kind: kind, targetId: targetId, lastMessageId: msgId, msgSeq: 0 };

  if (name === "new") {
    var fresh = ensureSession(cfg, kind, targetId, msgId, true);
    sendQqText(cfg, fresh.route, "已为你创建全新 Mio 会话「" + fresh.session.title + "」。");
    return true;
  }
  if (name === "stop") {
    var store = loadRouteStore();
    var rec = store.byRoute[rKey];
    var stopped = rec && rec.sessionId ? mio.agent.stop(rec.sessionId) : false;
    sendQqText(cfg, tempRoute, stopped ? "已停止当前生成。" : "当前没有正在运行的回复。");
    return true;
  }
  if (name === "id") {
    var lines = ["Target OpenID: " + targetId];
    if (senderId && senderId !== targetId) lines.push("Sender OpenID: " + senderId);
    sendQqText(cfg, tempRoute, lines.join("\n"));
    return true;
  }
  if (name === "help") {
    sendQqText(cfg, tempRoute,
      "QQ Bot × Mio 指令：\n/new 新建会话\n/stop 停止当前回复\n/id 查看 OpenID\n/help 查看说明");
    return true;
  }
  return false;
}

function handleLifecycleEvent(cfg, t, d, eventId) {
  if (t === "FRIEND_ADD") {
    var openid = trimStr(d.openid);
    if (openid && isAllowed(cfg, openid, openid)) {
      sendEventWelcome(cfg, "c2c", openid, eventId, "你好，已连接 Mio，直接发消息或图片即可对话。");
    }
    return true;
  }
  if (t === "FRIEND_DEL") {
    var delOpenid = trimStr(d.openid);
    if (delOpenid) removeRouteByKey("qq:c2c:" + delOpenid);
    return true;
  }
  if (t === "GROUP_ADD_ROBOT") {
    var gid = trimStr(d.group_openid);
    if (gid && isAllowed(cfg, gid, "")) {
      sendEventWelcome(cfg, "group", gid, eventId, "已加入本群，@我 即可与 Mio 对话（支持文字与图片）。");
    }
    return true;
  }
  if (t === "GROUP_DEL_ROBOT") {
    var delGid = trimStr(d.group_openid);
    if (delGid) removeRouteByKey("qq:group:" + delGid);
    return true;
  }
  if (t === "C2C_MSG_REJECT" || t === "C2C_MSG_RECEIVE" || t === "GROUP_MSG_REJECT" || t === "GROUP_MSG_RECEIVE") {
    mio.log.info("QQ 推送开关变更：" + t + " " + trimStr(d.openid || d.group_openid));
    return true;
  }
  return false;
}

function handleGatewayMessage(cfg, rawText) {
  var pkt = null;
  try { pkt = JSON.parse(rawText); } catch (e) { return; }
  if (!pkt || typeof pkt.op !== "number") return;

  var st = loadWsState();
  if (typeof pkt.s === "number") {
    st.lastSeq = pkt.s;
    saveWsState(st);
  }

  if (pkt.op === 10) {
    var hb = (pkt.d && typeof pkt.d.heartbeat_interval === "number") ? pkt.d.heartbeat_interval : 41250;
    st.heartbeatIntervalMs = hb;
    st.lastHeartbeatAt = nowMs();
    saveWsState(st);
    var token = ensureAccessToken(cfg, false);
    if (st.canResume && st.sessionId) {
      mio.ws.send({
        op: 6,
        d: { token: "QQBot " + token, session_id: st.sessionId, seq: st.lastSeq || 0 }
      }, "qq_gateway");
    } else {
      mio.ws.send({
        op: 2,
        d: {
          token: "QQBot " + token,
          intents: INTENT_GROUP_AND_C2C,
          shard: [0, 1],
          properties: { "$os": "android", "$browser": "mio", "$device": "mio" }
        }
      }, "qq_gateway");
    }
    return;
  }

  if (pkt.op === 7) {
    mio.ws.close(1000, "reconnect", "qq_gateway");
    connectGateway(cfg, true);
    return;
  }

  if (pkt.op === 9) {
    mio.ws.close(1000, "invalid_session", "qq_gateway");
    connectGateway(cfg, false);
    return;
  }

  if (pkt.op !== 0) return;

  if (pkt.t === "READY") {
    if (pkt.d && pkt.d.session_id) {
      st.sessionId = String(pkt.d.session_id);
      st.canResume = true;
      saveWsState(st);
    }
    return;
  }

  var d = pkt.d || {};
  if (handleLifecycleEvent(cfg, pkt.t, d, trimStr(pkt.id))) return;

  if (pkt.t === "C2C_MESSAGE_CREATE" || pkt.t === "GROUP_AT_MESSAGE_CREATE" || pkt.t === "GROUP_MESSAGE_CREATE") {
    var kind = pkt.t === "C2C_MESSAGE_CREATE" ? "c2c" : "group";
    var author = d.author || {};
    var senderId = trimStr(author.user_openid || author.member_openid || author.id);
    var targetId = kind === "group" ? trimStr(d.group_openid) : senderId;
    var msgId = trimStr(d.id);
    var text = cleanContent(d.content);
    var parsedAtt = extractAttachments(d);
    if (parsedAtt.notes.length > 0) {
      text = text ? (text + "\n" + parsedAtt.notes.join("\n")) : parsedAtt.notes.join("\n");
    }
    if (!targetId || (!text && parsedAtt.images.length === 0)) return;
    if (!isAllowed(cfg, targetId, senderId)) return;

    if (text && parsedAtt.images.length === 0 && handleCommand(cfg, text, kind, targetId, senderId, msgId)) return;
    var bound = ensureSession(cfg, kind, targetId, msgId, false);
    var promptText = text;
    if (kind === "group") {
      promptText = "[QQ群成员 · " + senderId.slice(0, 8) + "]" + (text ? ("\n" + text) : "");
    }
    mio.agent.send(bound.session.id, { text: promptText, images: parsedAtt.images });
  }
}

function on_start() {
  var cfg = getConfig();
  ensureAccessToken(cfg, false);
  connectGateway(cfg, false);
}

function on_poll() {
  var cfg = getConfig();
  ensureAccessToken(cfg, false);
  var status = mio.ws.status("qq_gateway");
  if (!status || status.state === "disconnected" || status.state === "closed") {
    var stReconnect = loadWsState();
    connectGateway(cfg, Boolean(stReconnect.sessionId));
    return;
  }
  if (status.state !== "open") return;
  var st = loadWsState();
  var elapsed = nowMs() - st.lastHeartbeatAt;
  if (elapsed >= Math.max(5000, st.heartbeatIntervalMs - 5000)) {
    var ok = mio.ws.send({ op: 1, d: st.lastSeq }, "qq_gateway");
    if (ok) {
      st.lastHeartbeatAt = nowMs();
      saveWsState(st);
    }
  }
}

function on_event(ev) {
  if (!ev || !ev.type) return;
  if (ev.type === "session.deleted") {
    removeRouteBySession(ev.sessionId);
    return;
  }
  var cfg = getConfig();
  if (ev.type === "ws.message") {
    handleGatewayMessage(cfg, ev.text);
    return;
  }
  if (ev.type === "ws.closed" || ev.type === "ws.error") {
    mio.log.warn("QQ WebSocket 断开：" + (ev.error || ev.reason || ev.code || ""));
    return;
  }
  if (ev.type === "ws.open") return;

  var store = loadRouteStore();
  var rKey = store.bySession[ev.sessionId];
  if (!rKey) return;
  var route = store.byRoute[rKey];
  if (!route) return;

  if (ev.type === "turn.failed") {
    sendQqText(cfg, route, "回复失败：" + (ev.error || "未知错误"));
    return;
  }
  if (ev.type === "turn.ended") {
    var replyText = trimStr(ev.text);
    var replyImages = (ev.images && ev.images.length) ? ev.images : [];
    if (replyText === NO_REPLY_MARKER) replyText = "";
    if (!replyText && replyImages.length === 0) return;
    if (replyText) sendQqText(cfg, route, replyText);
    if (replyImages.length > 0) sendQqImages(cfg, route, replyImages);
  }
}
