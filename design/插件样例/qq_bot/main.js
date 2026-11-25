// QQ 官方 Bot 插件 v2.1.0（现代异步 V8 沙箱，基于 Mio 通用 WebSocket + HTTP + Media 宿主 API）
// - on_start：换取 AccessToken → 请求 /gateway → 建立 mio.ws 长连接
// - on_event：处理 QQ Gateway 握手（Hello/Identify/Resume/READY）、私聊/群聊 @/全量消息（含图片与附件）、
//   好友与群生命周期事件，以及 output.ready 正文批次和图片/视频成品回发。
// - on_poll：定时发送 op=1 心跳、检测断连自动重连并刷新临期 AccessToken

const INTENT_GROUP_AND_C2C = 33554432; // 1 << 25
const MAX_TEXT_LEN = 1800;
const NO_REPLY_MARKER = "NO_REPLY";
const KV_TOKEN = "qq_token_v1";
const KV_WS_STATE = "qq_ws_state_v1";
const KV_WS_SEQ = "qq_ws_seq_v1";
const KV_WS_HEARTBEAT = "qq_ws_heartbeat_v1";
const KV_ROUTES = "qq_routes_v1";
const KV_DELIVERY = "qq_delivery_v2";
const MAX_INPUT_RECEIPTS = 512;
const MAX_RUN_RECEIPTS = 128;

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
  const enabled = (key) => String(all[key] ?? "true").toLowerCase() !== "false";
  return { appId, appSecret, apiBase, tokenUrl, assistantId, allowed,
    sendSimpleImages: enabled("send_simple_images"),
    sendAdvancedImages: enabled("send_advanced_images"),
    sendVideos: enabled("send_videos"),
  };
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
  if (!res.ok || (typeof parsed?.code === "number" && parsed.code !== 0)) {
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

// 每条输出以原始 run 固定回复目标；会话收到新消息不会改写旧 run 的 msg_id。
async function loadDeliveryStore() {
  return (await mio.kv.getJson(KV_DELIVERY, null)) || { inputs: {}, runs: {} };
}

async function saveDeliveryStore(store) {
  const trim = (records, limit) => {
    const keys = Object.keys(records);
    for (const key of keys.slice(0, Math.max(0, keys.length - limit))) delete records[key];
  };
  trim(store.inputs, MAX_INPUT_RECEIPTS);
  trim(store.runs, MAX_RUN_RECEIPTS);
  await mio.kv.setJson(KV_DELIVERY, store);
}

async function rememberInput(key, runId, route) {
  const store = await loadDeliveryStore();
  if (key) store.inputs[key] = runId || true;
  if (runId) {
    store.runs[runId] = { route, nextSeq: route.msgSeq || 0, deliveries: {} };
  }
  await saveDeliveryStore(store);
}

async function reserveDelivery(runId, key) {
  const store = await loadDeliveryStore();
  const record = store.runs[runId];
  if (!record) throw new Error("找不到此运行的 QQ 回复目标");
  let receipt = record.deliveries[key];
  if (!receipt) {
    receipt = { seq: ++record.nextSeq, sent: false };
    record.deliveries[key] = receipt;
    await saveDeliveryStore(store);
  }
  return { route: record.route, receipt };
}

async function confirmDelivery(runId, key) {
  const store = await loadDeliveryStore();
  store.runs[runId].deliveries[key].sent = true;
  await saveDeliveryStore(store);
}

async function deliverText(cfg, runId, outputId, text) {
  const chunks = splitChunks(text, MAX_TEXT_LEN);
  for (let index = 0; index < chunks.length; index++) {
    const key = JSON.stringify(["text", outputId, index]);
    const { route, receipt } = await reserveDelivery(runId, key);
    if (receipt.sent) continue;
    await qqApiCall(cfg, "POST", messagePathOf(route.kind, route.targetId), {
      content: chunks[index], msg_type: 0, msg_seq: receipt.seq, msg_id: route.lastMessageId,
    });
    await confirmDelivery(runId, key);
  }
}

function artifactEnabled(cfg, artifact) {
  if (artifact.kind === "image") {
    if (artifact.sourceTool === "generate_image") return cfg.sendSimpleImages;
    if (["generate_image_advanced", "get_image_task"].includes(artifact.sourceTool)) return cfg.sendAdvancedImages;
  }
  return artifact.kind === "video" && ["generate_video", "get_video_task"].includes(artifact.sourceTool) && cfg.sendVideos;
}

async function uploadArtifact(cfg, route, artifact) {
  const ref = trimStr(artifact.reference);
  if (!ref) throw new Error("媒体成品缺少引用");
  const fileType = artifact.kind === "video" ? 2 : 1;
  const uploadPath = filesPathOf(route.kind, route.targetId);
  const upload = async (payload) => {
    const response = await qqApiCall(cfg, "POST", uploadPath, {
      file_type: fileType, ...payload, srv_send_msg: false,
    }, 45000);
    const info = trimStr(response.file_info);
    if (!info) throw new Error("QQ 媒体上传未返回 file_info");
    return info;
  };
  let url = /^https:\/\//i.test(ref) ? ref : null;
  let urlError = null;
  if (!url && artifact.kind === "image") {
    try { url = await mio.media.outboundUrl(ref); } catch (error) { urlError = error; }
  }
  if (url) {
    const tail = url.split(/[?#]/)[0].split("/").pop();
    const fileName = /\.[a-z0-9]{2,5}$/i.test(tail) ? tail : `${artifact.kind}.${fileType === 2 ? "mp4" : "png"}`;
    try { return await upload({ url, file_name: fileName }); } catch (error) { urlError = error; }
  }
  try {
    const file = await mio.media.fileInfo(ref);
    const preparePath = uploadPath.replace(/\/files$/, "/upload_prepare");
    const prepared = await qqApiCall(cfg, "POST", preparePath, {
      file_type: fileType, file_size: String(file.sizeBytes), file_name: file.fileName,
      md5: file.md5, sha1: file.sha1, md5_10m: file.md5First10m,
    }, 60000);
    if (trimStr(prepared.file_info)) return trimStr(prepared.file_info);
    if (!prepared.upload_id || !Array.isArray(prepared.parts)) throw new Error("QQ 未返回有效的分片上传任务");
    let offset = 0;
    for (const part of [...prepared.parts].sort((a, b) => Number(a.index) - Number(b.index))) {
      const blockSize = Number(part.block_size);
      const length = Math.min(blockSize, file.sizeBytes - offset);
      if (!Number.isSafeInteger(blockSize) || blockSize <= 0 || length <= 0) {
        throw new Error("QQ 返回的媒体分片大小无效");
      }
      const md5 = await mio.media.fileDigest(ref, offset, length);
      const response = await mio.http.request({
        url: part.presigned_url, method: "PUT", headers: { "Content-Type": "application/octet-stream" },
        bodyMedia: { reference: ref, offset, length }, timeoutMs: 60000,
      });
      if (!response.ok) throw new Error(`QQ 媒体分片上传失败：HTTP ${response.status}`);
      await qqApiCall(cfg, "POST", uploadPath.replace(/\/files$/, "/upload_part_finish"), {
        upload_id: prepared.upload_id, part_index: part.index, block_size: String(length), md5,
      }, 60000);
      offset += length;
    }
    if (offset !== file.sizeBytes) throw new Error("QQ 媒体分片未覆盖完整成品");
    return await upload({ upload_id: prepared.upload_id, file_name: file.fileName });
  } catch (error) {
    throw new Error(urlError ? `${urlError.message}；本地成品回发失败：${error.message}` : error.message);
  }
}

async function deliverArtifact(cfg, runId, artifact) {
  const key = JSON.stringify([artifact.kind, artifact.reference]);
  const { route, receipt } = await reserveDelivery(runId, key);
  if (receipt.sent) return;
  const fileInfo = await uploadArtifact(cfg, route, artifact);
  await qqApiCall(cfg, "POST", messagePathOf(route.kind, route.targetId), {
    msg_type: 7, media: { file_info: fileInfo }, msg_seq: receipt.seq, msg_id: route.lastMessageId,
  });
  await confirmDelivery(runId, key);
}

async function handleOutput(cfg, ev) {
  const runId = trimStr(ev.originRunId || ev.runId);
  if (!runId || !ev.outputId) throw new Error("输出事件缺少运行或批次标识");
  const errors = [];
  const text = trimStr(ev.text);
  if (text && text !== NO_REPLY_MARKER) {
    try { await deliverText(cfg, runId, ev.outputId, text); } catch (error) { errors.push(error.message); }
  }
  for (const artifact of ev.artifacts || []) {
    if (!artifactEnabled(cfg, artifact)) continue;
    try { await deliverArtifact(cfg, runId, artifact); } catch (error) { errors.push(error.message); }
  }
  if (errors.length) throw new Error(`QQ 回发失败：${errors.join("；")}`);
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
    const inputKey = msgId ? JSON.stringify([kind, targetId, msgId]) : null;
    if (inputKey && (await loadDeliveryStore()).inputs[inputKey]) return;
    let text = cleanContent(d.content);
    const parsedAtt = extractAttachments(d);
    if (parsedAtt.notes.length > 0) {
      text = text ? `${text}\n${parsedAtt.notes.join("\n")}` : parsedAtt.notes.join("\n");
    }
    if (!targetId || (!text && parsedAtt.images.length === 0)) return;
    if (!isAllowed(cfg, targetId, senderId)) return;

    if (text && parsedAtt.images.length === 0 && (await handleCommand(cfg, text, kind, targetId, senderId, msgId))) {
      await rememberInput(inputKey);
      return;
    }
    const bound = await ensureSession(cfg, kind, targetId, msgId, false);
    const promptText = kind === "group"
      ? `[QQ群成员 · ${senderId.slice(0, 8)}]${text ? `\n${text}` : ""}`
      : text;
    const submitted = await mio.agent.send(bound.session.id, { text: promptText, images: parsedAtt.images });
    const runId = trimStr(submitted?.runId);
    if (!runId) throw new Error("Agent 未返回运行标识");
    await rememberInput(inputKey, runId, { ...bound.route });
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
  if (ev.type === "output.ready") {
    await handleOutput(cfg, ev);
    return;
  }
  if (ev.type === "turn.failed") {
    const runId = trimStr(ev.originRunId || ev.runId);
    await deliverText(cfg, runId, `failure:${ev.runId}`, `回复失败：${ev.error || "未知错误"}`);
  }
  // turn.ended 不重发汇总全文；原始 run 的路由仍供后台成品回发。
}
