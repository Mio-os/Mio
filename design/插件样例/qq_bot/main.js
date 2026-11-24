// QQ 官方 Bot 插件 v2.0.0（现代异步 V8 沙箱，基于 Mio 通用 WebSocket + HTTP + Media 宿主 API）
// - on_start：换取 AccessToken → 请求 /gateway → 建立 mio.ws 长连接
// - on_event：处理 QQ Gateway 握手（Hello/Identify/Resume/READY）、私聊/群聊 @/全量消息（含图片与附件）、
//   好友与群生命周期事件，以及 Mio 回合文字与生成图片回发（优先 R2 公网 URL，未配 R2 自动回落 Base64）
// - on_poll：定时发送 op=1 心跳、检测断连自动重连并刷新临期 AccessToken

const INTENT_GROUP_AND_C2C = 33554432; // 1 << 25
const MAX_TEXT_LEN = 1800;
const NO_REPLY_MARKER = "NO_REPLY";
const KV_TOKEN = "qq_token_v1";
const KV_WS_STATE = "qq_ws_state_v1";
const KV_WS_SEQ = "qq_ws_seq_v1";
const KV_WS_HEARTBEAT = "qq_ws_heartbeat_v1";
const KV_ROUTES = "qq_routes_v1";

const trimStr = (v) => (v === undefined || v === null ? "" : String(v).trim());
const nowMs = () => Date.now();

async function getConfig() {
  const all = await mio.config.all();
  const appId = trimStr(all.app_id);
  const appSecret = trimStr(all.app_secret);
  if (!appId || !appSecret) throw new Error("未配置 QQ Bot AppID 或 AppSecret");
  const apiBase = (trimStr(all.api_base) || "https://api.sgroup.qq.com").replace(/\/+$/, "");
  const tokenUrl = trimStr(all.token_url) || "https://bots.qq.com/app/getAppAccessToken";
  const assistantId = trimStr(all.assistant_id);
  const allowed = trimStr(all.allowed_openids)
    ? trimStr(all.allowed_openids).split(/[\s,，]+/).map(trimStr).filter(Boolean)
    : [];
  return { appId, appSecret, apiBase, tokenUrl, assistantId, allowed };
}

async function ensureAccessToken(cfg, forceRefresh) {
  const cached = await mio.kv.getJson(KV_TOKEN, null);
  const now = nowMs();
  if (!forceRefresh && cached && cached.appId === cfg.appId && cached.token && cached.expiresAt > now + 300000) {
    return cached.token;
  }
  const res = await mio.http.request({
    url: cfg.tokenUrl,
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ appId: cfg.appId, clientSecret: cfg.appSecret }),
    timeoutMs: 15000,
  });
  let data = null;
  try { data = JSON.parse(res.body); } catch (_) {}
  if (!res.ok || !data?.access_token) {
    const msg = data?.message || `HTTP ${res.status}`;
    throw new Error(`获取 QQ AccessToken 失败：${msg}`);
  }
  let ttlSec = parseInt(data.expires_in, 10);
  if (!ttlSec || ttlSec < 120) ttlSec = 7200;
  await mio.kv.setJson(KV_TOKEN, {
    appId: cfg.appId,
    token: String(data.access_token),
    expiresAt: now + ttlSec * 1000,
  });
  return String(data.access_token);
}

async function qqApiCall(cfg, method, path, payload, timeoutMs) {
  const token = await ensureAccessToken(cfg, false);
  const res = await mio.http.request({
    url: cfg.apiBase + path,
    method,
    headers: {
      Authorization: `QQBot ${token}`,
      "Content-Type": "application/json",
    },
    body: payload !== undefined ? JSON.stringify(payload) : null,
    timeoutMs: timeoutMs || 20000,
  });
  let parsed = null;
  try { parsed = JSON.parse(res.body); } catch (_) {}
  if (!res.ok) {
    const detail = parsed?.message
      ? `${parsed.message}${parsed.code ? ` (code=${parsed.code})` : ""}`
      : `HTTP ${res.status}`;
    throw new Error(`QQ API ${path} 失败：${detail}`);
  }
  return parsed || {};
}

async function loadLastSeq() {
  const raw = await mio.kv.getJson(KV_WS_SEQ, null);
  return typeof raw === "number" ? raw : null;
}

async function saveLastSeq(seq) {
  await mio.kv.setJson(KV_WS_SEQ, typeof seq === "number" ? seq : null);
}

async function loadLastHeartbeatAt() {
  const raw = await mio.kv.getJson(KV_WS_HEARTBEAT, null);
  return typeof raw === "number" ? raw : 0;
}

async function saveLastHeartbeatAt(ts) {
  await mio.kv.setJson(KV_WS_HEARTBEAT, typeof ts === "number" ? ts : 0);
}

async function loadWsState() {
  const raw = await mio.kv.getJson(KV_WS_STATE, null);
  const st = raw && typeof raw === "object" ? raw : {};
  const seq = await loadLastSeq();
  const hbAt = await loadLastHeartbeatAt();
  return {
    gatewayUrl: st.gatewayUrl || "",
    sessionId: st.sessionId || "",
    lastSeq: seq !== null ? seq : (typeof st.lastSeq === "number" ? st.lastSeq : null),
    heartbeatIntervalMs: typeof st.heartbeatIntervalMs === "number" ? st.heartbeatIntervalMs : 41250,
    lastHeartbeatAt: hbAt > 0 ? hbAt : (typeof st.lastHeartbeatAt === "number" ? st.lastHeartbeatAt : 0),
    canResume: Boolean(st.canResume),
  };
}

async function saveWsState(st) {
  await mio.kv.setJson(KV_WS_STATE, {
    gatewayUrl: st.gatewayUrl || "",
    sessionId: st.sessionId || "",
    heartbeatIntervalMs: typeof st.heartbeatIntervalMs === "number" ? st.heartbeatIntervalMs : 41250,
    canResume: Boolean(st.canResume),
  });
}

async function connectGateway(cfg, keepSession) {
  const st = await loadWsState();
  const gw = await qqApiCall(cfg, "GET", "/gateway");
  const wssUrl = trimStr(gw.url);
  if (!wssUrl) throw new Error("QQ /gateway 未返回有效的 WebSocket 地址");
  st.gatewayUrl = wssUrl;
  st.canResume = Boolean(keepSession && st.sessionId);
  if (!keepSession) {
    st.sessionId = "";
    st.lastSeq = null;
    await saveLastSeq(null);
  }
  const now = nowMs();
  st.lastHeartbeatAt = now;
  await saveWsState(st);
  await saveLastHeartbeatAt(now);
  await mio.ws.connect(wssUrl, { connectionId: "qq_gateway" });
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

const messagePathOf = (kind, targetId) =>
  kind === "group"
    ? `/v2/groups/${encodeURIComponent(targetId)}/messages`
    : `/v2/users/${encodeURIComponent(targetId)}/messages`;

const filesPathOf = (kind, targetId) =>
  kind === "group"
    ? `/v2/groups/${encodeURIComponent(targetId)}/files`
    : `/v2/users/${encodeURIComponent(targetId)}/files`;

async function sendQqText(cfg, route, text) {
  const chunks = splitChunks(text, MAX_TEXT_LEN);
  const path = messagePathOf(route.kind, route.targetId);
  let seq = route.msgSeq || 0;
  for (const chunk of chunks) {
    seq += 1;
    const body = { content: chunk, msg_type: 0, msg_seq: seq };
    if (route.lastMessageId) body.msg_id = route.lastMessageId;
    await qqApiCall(cfg, "POST", path, body);
  }
  route.msgSeq = seq;
  await updateRouteSeq(route.routeKey, seq);
}

async function resolveUploadPayload(imgRef) {
  const ref = trimStr(imgRef);
  if (!ref) return null;
  if (/^https:\/\//i.test(ref)) {
    return { file_type: 1, url: ref, srv_send_msg: false };
  }
  if (!mio.media) return null;
  let pubUrl = null;
  try {
    pubUrl = await mio.media.outboundUrl(ref);
  } catch (e) {
    await mio.log.warn(`读取公网图片链接失败，尝试 Base64 回落：${e.message}`);
  }
  if (pubUrl) {
    return { file_type: 1, url: pubUrl, srv_send_msg: false };
  }
  const b64 = await mio.media.toBase64(ref);
  if (!b64?.base64) return null;
  return { file_type: 1, file_data: b64.base64, srv_send_msg: false };
}

async function sendQqImages(cfg, route, images) {
  if (!images?.length) return;
  const uploadPath = filesPathOf(route.kind, route.targetId);
  const msgPath = messagePathOf(route.kind, route.targetId);
  let seq = route.msgSeq || 0;
  for (const imgRef of images) {
    try {
      const uploadPayload = await resolveUploadPayload(imgRef);
      if (!uploadPayload) continue;
      const uploaded = await qqApiCall(cfg, "POST", uploadPath, uploadPayload, 45000);
      const fileInfo = trimStr(uploaded?.file_info);
      if (!fileInfo) {
        await mio.log.warn(`QQ 图片上传未返回 file_info：${imgRef}`);
        continue;
      }
      seq += 1;
      const body = { msg_type: 7, media: { file_info: fileInfo }, msg_seq: seq };
      if (route.lastMessageId) body.msg_id = route.lastMessageId;
      await qqApiCall(cfg, "POST", msgPath, body);
    } catch (e) {
      await mio.log.warn(`回发 QQ 图片失败：${e.message}`);
    }
  }
  route.msgSeq = seq;
  await updateRouteSeq(route.routeKey, seq);
}

async function sendEventWelcome(cfg, kind, targetId, eventId, text) {
  if (!targetId || !eventId) return;
  try {
    await qqApiCall(cfg, "POST", messagePathOf(kind, targetId), {
      content: text,
      msg_type: 0,
      event_id: eventId,
      msg_seq: 1,
    });
  } catch (e) {
    await mio.log.warn(`发送 QQ 欢迎语跳过：${e.message}`);
  }
}

function isAllowed(cfg, targetId, senderId) {
  if (cfg.allowed.length === 0) return true;
  return cfg.allowed.some((item) => item === targetId || (senderId && item === senderId));
}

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

async function removeRouteByKey(rKey) {
  const store = await loadRouteStore();
  const rec = store.byRoute[rKey];
  if (rec) {
    if (rec.sessionId) delete store.bySession[rec.sessionId];
    delete store.byRoute[rKey];
    await saveRouteStore(store);
  }
}

async function updateRouteSeq(routeKey, seq) {
  const store = await loadRouteStore();
  if (store.byRoute[routeKey]) {
    store.byRoute[routeKey].msgSeq = seq;
    await saveRouteStore(store);
  }
}

async function ensureSession(cfg, kind, targetId, msgId, forceNew) {
  const rKey = `qq:${kind}:${targetId}`;
  const store = await loadRouteStore();
  const existing = store.byRoute[rKey];
  if (!forceNew && existing?.sessionId) {
    const live = await mio.sessions.get(existing.sessionId);
    if (live) {
      existing.lastMessageId = msgId || existing.lastMessageId;
      existing.msgSeq = 0;
      store.byRoute[rKey] = existing;
      await saveRouteStore(store);
      return { session: live, route: existing, created: false };
    }
    delete store.bySession[existing.sessionId];
  }
  if (existing?.sessionId) delete store.bySession[existing.sessionId];

  const prefix = kind === "group" ? "QQ群 · " : "QQ · ";
  const created = await mio.sessions.create({
    assistantId: cfg.assistantId || null,
    title: prefix + String(targetId).slice(0, 12),
  });
  const record = {
    routeKey: rKey,
    sessionId: created.id,
    kind,
    targetId: String(targetId),
    lastMessageId: msgId || null,
    msgSeq: 0,
    title: created.title,
  };
  store.byRoute[rKey] = record;
  store.bySession[created.id] = rKey;
  await saveRouteStore(store);
  return { session: created, route: record, created: true };
}

const cleanContent = (raw) => trimStr(String(raw || "").replace(/<@!?\d+>/g, ""));

function normalizeAttachmentUrl(rawUrl) {
  const u = trimStr(rawUrl);
  if (!u) return "";
  if (u.startsWith("//")) return `https:${u}`;
  if (!/^https?:\/\//i.test(u)) return `https://${u}`;
  return u;
}

function isImageAttachment(att) {
  const ct = trimStr(att?.content_type).toLowerCase();
  if (ct.startsWith("image/")) return true;
  const name = trimStr(att?.filename).toLowerCase();
  return /\.(png|jpe?g|gif|webp|bmp)$/.test(name);
}

function extractAttachments(d) {
  const list = Array.isArray(d?.attachments) ? d.attachments : [];
  const images = [];
  const notes = [];
  for (const att of list) {
    const url = normalizeAttachmentUrl(att?.url);
    if (!url) continue;
    if (isImageAttachment(att)) {
      images.push(url);
    } else {
      const label = trimStr(att?.filename) || trimStr(att?.content_type) || "文件";
      const ct = trimStr(att?.content_type);
      notes.push(`[附件 · ${label}${ct ? ` (${ct})` : ""}] ${url}`);
    }
  }
  return { images, notes };
}

async function handleCommand(cfg, text, kind, targetId, senderId, msgId) {
  const m = /^\/([a-zA-Z0-9_]+)(?:\s+([\s\S]*))?$/.exec(text);
  if (!m) return false;
  const name = m[1].toLowerCase();
  const rKey = `qq:${kind}:${targetId}`;
  const tempRoute = { routeKey: rKey, kind, targetId, lastMessageId: msgId, msgSeq: 0 };

  if (name === "new") {
    const fresh = await ensureSession(cfg, kind, targetId, msgId, true);
    await sendQqText(cfg, fresh.route, `已为你创建全新 Mio 会话「${fresh.session.title}」。`);
    return true;
  }
  if (name === "stop") {
    const store = await loadRouteStore();
    const rec = store.byRoute[rKey];
    const stopped = rec?.sessionId ? await mio.agent.stop(rec.sessionId) : false;
    await sendQqText(cfg, tempRoute, stopped ? "已停止当前生成。" : "当前没有正在运行的回复。");
    return true;
  }
  if (name === "id") {
    const lines = [`Target OpenID: ${targetId}`];
    if (senderId && senderId !== targetId) lines.push(`Sender OpenID: ${senderId}`);
    await sendQqText(cfg, tempRoute, lines.join("\n"));
    return true;
  }
  if (name === "help") {
    await sendQqText(
      cfg,
      tempRoute,
      "QQ Bot × Mio 指令：\n/new 新建会话\n/stop 停止当前回复\n/id 查看 OpenID\n/help 查看说明",
    );
    return true;
  }
  return false;
}

async function handleLifecycleEvent(cfg, t, d, eventId) {
  if (t === "FRIEND_ADD") {
    const openid = trimStr(d.openid);
    if (openid && isAllowed(cfg, openid, openid)) {
      await sendEventWelcome(cfg, "c2c", openid, eventId, "你好，已连接 Mio，直接发消息或图片即可对话。");
    }
    return true;
  }
  if (t === "FRIEND_DEL") {
    const delOpenid = trimStr(d.openid);
    if (delOpenid) await removeRouteByKey(`qq:c2c:${delOpenid}`);
    return true;
  }
  if (t === "GROUP_ADD_ROBOT") {
    const gid = trimStr(d.group_openid);
    if (gid && isAllowed(cfg, gid, "")) {
      await sendEventWelcome(cfg, "group", gid, eventId, "已加入本群，@我 即可与 Mio 对话（支持文字与图片）。");
    }
    return true;
  }
  if (t === "GROUP_DEL_ROBOT") {
    const delGid = trimStr(d.group_openid);
    if (delGid) await removeRouteByKey(`qq:group:${delGid}`);
    return true;
  }
  if (t === "C2C_MSG_REJECT" || t === "C2C_MSG_RECEIVE" || t === "GROUP_MSG_REJECT" || t === "GROUP_MSG_RECEIVE") {
    await mio.log.info(`QQ 推送开关变更：${t} ${trimStr(d.openid || d.group_openid)}`);
    return true;
  }
  return false;
}

async function handleGatewayMessage(cfg, rawText) {
  let pkt = null;
  try { pkt = JSON.parse(rawText); } catch (_) { return; }
  if (!pkt || typeof pkt.op !== "number") return;

  const st = await loadWsState();
  if (typeof pkt.s === "number") {
    st.lastSeq = pkt.s;
    await saveLastSeq(pkt.s);
  }

  if (pkt.op === 10) {
    const hb = typeof pkt.d?.heartbeat_interval === "number" ? pkt.d.heartbeat_interval : 41250;
    st.heartbeatIntervalMs = hb;
    const now = nowMs();
    st.lastHeartbeatAt = now;
    await saveWsState(st);
    await saveLastHeartbeatAt(now);
    const token = await ensureAccessToken(cfg, false);
    if (st.canResume && st.sessionId) {
      await mio.ws.send(
        { op: 6, d: { token: `QQBot ${token}`, session_id: st.sessionId, seq: st.lastSeq || 0 } },
        "qq_gateway",
      );
    } else {
      await mio.ws.send(
        {
          op: 2,
          d: {
            token: `QQBot ${token}`,
            intents: INTENT_GROUP_AND_C2C,
            shard: [0, 1],
            properties: { $os: "android", $browser: "mio", $device: "mio" },
          },
        },
        "qq_gateway",
      );
    }
    return;
  }

  if (pkt.op === 7) {
    await mio.ws.close(1000, "reconnect", "qq_gateway");
    await connectGateway(cfg, true);
    return;
  }

  if (pkt.op === 9) {
    await mio.ws.close(1000, "invalid_session", "qq_gateway");
    await connectGateway(cfg, false);
    return;
  }

  if (pkt.op !== 0) return;

  if (pkt.t === "READY") {
    if (pkt.d?.session_id) {
      st.sessionId = String(pkt.d.session_id);
      st.canResume = true;
      await saveWsState(st);
    }
    return;
  }

  const d = pkt.d || {};
  if (await handleLifecycleEvent(cfg, pkt.t, d, trimStr(pkt.id))) return;

  if (pkt.t === "C2C_MESSAGE_CREATE" || pkt.t === "GROUP_AT_MESSAGE_CREATE" || pkt.t === "GROUP_MESSAGE_CREATE") {
    const kind = pkt.t === "C2C_MESSAGE_CREATE" ? "c2c" : "group";
    const author = d.author || {};
    const senderId = trimStr(author.user_openid || author.member_openid || author.id);
    const targetId = kind === "group" ? trimStr(d.group_openid) : senderId;
    const msgId = trimStr(d.id);
    let text = cleanContent(d.content);
    const parsedAtt = extractAttachments(d);
    if (parsedAtt.notes.length > 0) {
      text = text ? `${text}\n${parsedAtt.notes.join("\n")}` : parsedAtt.notes.join("\n");
    }
    if (!targetId || (!text && parsedAtt.images.length === 0)) return;
    if (!isAllowed(cfg, targetId, senderId)) return;

    if (text && parsedAtt.images.length === 0 && (await handleCommand(cfg, text, kind, targetId, senderId, msgId))) return;
    const bound = await ensureSession(cfg, kind, targetId, msgId, false);
    const promptText = kind === "group"
      ? `[QQ群成员 · ${senderId.slice(0, 8)}]${text ? `\n${text}` : ""}`
      : text;
    await mio.agent.send(bound.session.id, { text: promptText, images: parsedAtt.images });
  }
}

async function on_start() {
  const cfg = await getConfig();
  await ensureAccessToken(cfg, false);
  await connectGateway(cfg, false);
}

async function on_poll() {
  const cfg = await getConfig();
  await ensureAccessToken(cfg, false);
  const status = await mio.ws.status("qq_gateway");
  if (!status || status.state === "disconnected" || status.state === "closed") {
    const stReconnect = await loadWsState();
    await connectGateway(cfg, Boolean(stReconnect.sessionId));
    return;
  }
  if (status.state !== "open") return;
  const st = await loadWsState();
  const elapsed = nowMs() - st.lastHeartbeatAt;
  if (elapsed >= Math.max(5000, st.heartbeatIntervalMs - 5000)) {
    const seq = await loadLastSeq();
    const ok = await mio.ws.send({ op: 1, d: seq !== null ? seq : st.lastSeq }, "qq_gateway");
    if (ok) {
      await saveLastHeartbeatAt(nowMs());
    }
  }
}

async function on_event(ev) {
  if (!ev?.type) return;
  if (ev.type === "session.deleted") {
    await removeRouteBySession(ev.sessionId);
    return;
  }
  const cfg = await getConfig();
  if (ev.type === "ws.message") {
    await handleGatewayMessage(cfg, ev.text);
    return;
  }
  if (ev.type === "ws.closed" || ev.type === "ws.error") {
    await mio.log.warn(`QQ WebSocket 断开：${ev.error || ev.reason || ev.code || ""}`);
    return;
  }
  if (ev.type === "ws.open") return;

  const store = await loadRouteStore();
  const rKey = store.bySession[ev.sessionId];
  if (!rKey) return;
  const route = store.byRoute[rKey];
  if (!route) return;

  if (ev.type === "turn.failed") {
    await sendQqText(cfg, route, `回复失败：${ev.error || "未知错误"}`);
    return;
  }
  if (ev.type === "turn.ended") {
    let replyText = trimStr(ev.text);
    const replyImages = Array.isArray(ev.images) ? ev.images : [];
    if (replyText === NO_REPLY_MARKER) replyText = "";
    if (!replyText && replyImages.length === 0) return;
    if (replyText) await sendQqText(cfg, route, replyText);
    if (replyImages.length > 0) await sendQqImages(cfg, route, replyImages);
  }
}
