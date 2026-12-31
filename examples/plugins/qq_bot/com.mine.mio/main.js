// QQ 官方 Bot 插件 v3.0.0（统一信号灯驱动，基于 Mio 通用 WebSocket + HTTP + Media + Voice 宿主 API）
// - on_start：换取 AccessToken → 请求 /gateway → 建立 mio.ws 长连接
// - on_event：处理 QQ Gateway 握手（Hello/Identify/Resume/READY）、私聊/群聊 @/全量消息（含图片、文本文件、语音转写/占位）、
//   好友与群生命周期事件、output.ready 正文批次与成品回发、绑定会话自动化回复自动回推（超被动窗自动切主动消息）与 turn.error。
// - 远程操控：/new /stop /retry /compact /model /assistant /status /id /help + 运行中智能插话（mio.agent.steer）+ 主动推送工具

const INTENT_GROUP_AND_C2C = 33554432; // 1 << 25
const MAX_TEXT_LEN = 1800;
const MAX_AUDIO_BYTES = 10 * 1024 * 1024;
const TEXT_DOC_MAX_BYTES = 65536;
const TEXT_DOC_EXCERPT_LEN = 8000;
const PASSIVE_REPLY_WINDOW_MS = 55 * 60 * 1000; // 安全落在 QQ 官方 60 分钟被动回复窗内
const TEXT_EXT_RE = /\.(txt|md|markdown|json|csv|tsv|log|py|js|ts|jsx|tsx|kt|kts|java|c|cpp|h|hpp|go|rs|xml|yaml|yml|toml|ini|conf|sh|sql|html|css)$/i;
const TOKEN_REFRESH_LEAD_MS = 55 * 1000; // 对齐 QQ 官方 ≤60s 换新窗口，避免提前拉到旧 token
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
  const enabled = (key, fallback = true) =>
    all[key] === undefined || all[key] === null || all[key] === ""
      ? fallback
      : String(all[key]).toLowerCase() !== "false";
  return {
    appId,
    appSecret,
    apiBase,
    tokenUrl,
    assistantId,
    allowed,
    syncExternalReplies: enabled("sync_external_replies", true),
    sendSimpleImages: enabled("send_simple_images", true),
    sendAdvancedImages: enabled("send_advanced_images", true),
    sendVideos: enabled("send_videos", true),
  };
}

async function ensureAccessToken(cfg, forceRefresh) {
  const cached = await mio.kv.getJson(KV_TOKEN, null);
  const now = nowMs();
  const cacheMatches = Boolean(
    cached &&
    cached.appId === cfg.appId &&
    cached.tokenUrl === cfg.tokenUrl &&
    cached.token &&
    typeof cached.expiresAt === "number",
  );
  if (!forceRefresh && cacheMatches && cached.expiresAt > now + TOKEN_REFRESH_LEAD_MS) {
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
  const nextToken = String(data.access_token);
  let ttlSec = Number(data.expires_in);
  if (!Number.isFinite(ttlSec) || ttlSec <= 0) ttlSec = 7200;
  let expiresAt = now + ttlSec * 1000;
  if (!forceRefresh && cacheMatches && cached.token === nextToken) {
    expiresAt = Math.min(cached.expiresAt, expiresAt);
  }
  await mio.kv.setJson(KV_TOKEN, {
    appId: cfg.appId,
    tokenUrl: cfg.tokenUrl,
    token: nextToken,
    expiresAt,
  });
  return nextToken;
}

function isAuthFailure(status, parsed) {
  if (status === 401) return true;
  const code = parsed?.code;
  return code === 11242 || code === 11243 || code === 11244;
}

async function qqApiCall(cfg, method, path, payload, timeoutMs) {
  for (let attempt = 0; attempt < 2; attempt += 1) {
    const token = await ensureAccessToken(cfg, attempt > 0);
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
    if (attempt === 0 && isAuthFailure(res.status, parsed)) {
      await mio.log.warn(`QQ API ${path} 鉴权失效（HTTP ${res.status}${parsed?.code ? `, code=${parsed.code}` : ""}），强制刷新 AccessToken 后重试`);
      await mio.kv.setJson(KV_TOKEN, null);
      continue;
    }
    if (!res.ok || (typeof parsed?.code === "number" && parsed.code !== 0)) {
      const detail = parsed?.message
        ? `${parsed.message}${parsed.code ? ` (code=${parsed.code})` : ""}`
        : `HTTP ${res.status}`;
      throw new Error(`QQ API ${path} 失败：${detail}`);
    }
    return parsed || {};
  }
  throw new Error(`QQ API ${path} 失败：鉴权重试耗尽`);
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

function resolveMsgIdForDelivery(route, initiatedBySelf) {
  if (!route?.lastMessageId) return null;
  if (initiatedBySelf) return route.lastMessageId;
  // 非插件发起（如定时自动化/App 内对话）：仅在 55 分钟被动回复窗内复用 msg_id，超窗自动省去 msg_id 切主动消息
  const lastAt = Number(route.lastMessageAt) || 0;
  if (lastAt > 0 && nowMs() - lastAt < PASSIVE_REPLY_WINDOW_MS) {
    return route.lastMessageId;
  }
  return null;
}

async function reserveDelivery(runId, sessionId, key, initiatedBySelf) {
  const store = await loadDeliveryStore();
  let recordKey = runId;
  let record = runId ? store.runs[runId] : null;
  if (!record && sessionId) {
    const routeStore = await loadRouteStore();
    const rKey = routeStore.bySession[sessionId];
    const boundRoute = rKey ? routeStore.byRoute[rKey] : null;
    if (boundRoute) {
      recordKey = runId || `session:${sessionId}`;
      record = store.runs[recordKey];
      if (!record) {
        const usableMsgId = resolveMsgIdForDelivery(boundRoute, initiatedBySelf);
        record = {
          route: {
            ...boundRoute,
            lastMessageId: usableMsgId,
          },
          nextSeq: usableMsgId ? (boundRoute.msgSeq || 0) : 0,
          deliveries: {},
        };
        store.runs[recordKey] = record;
      }
    }
  }
  if (!record) throw new Error("找不到此运行的 QQ 回复目标");
  let receipt = record.deliveries[key];
  if (!receipt) {
    receipt = { seq: ++record.nextSeq, sent: false };
    record.deliveries[key] = receipt;
    await saveDeliveryStore(store);
  }
  return { recordKey, route: record.route, receipt };
}

async function confirmDelivery(recordKey, key) {
  const store = await loadDeliveryStore();
  if (store.runs[recordKey]?.deliveries?.[key]) {
    store.runs[recordKey].deliveries[key].sent = true;
    await saveDeliveryStore(store);
  }
}

async function deliverText(cfg, runId, sessionId, outputId, text, initiatedBySelf) {
  const chunks = splitChunks(text, MAX_TEXT_LEN);
  for (let index = 0; index < chunks.length; index++) {
    const key = JSON.stringify(["text", outputId, index]);
    const { recordKey, route, receipt } = await reserveDelivery(runId, sessionId, key, initiatedBySelf);
    if (receipt.sent) continue;
    const body = { content: chunks[index], msg_type: 0, msg_seq: receipt.seq };
    if (route.lastMessageId) body.msg_id = route.lastMessageId;
    await qqApiCall(cfg, "POST", messagePathOf(route.kind, route.targetId), body);
    await confirmDelivery(recordKey, key);
  }
}

function artifactEnabled(cfg, artifact) {
  if (artifact.kind === "image") {
    if (artifact.sourceTool === "media_generate_image") return cfg.sendSimpleImages;
    if (["media_generate_image_advanced", "job_output"].includes(artifact.sourceTool)) return cfg.sendAdvancedImages;
  }
  return artifact.kind === "video" && ["media_generate_video", "job_output"].includes(artifact.sourceTool) && cfg.sendVideos;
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

async function deliverArtifact(cfg, runId, sessionId, artifact, initiatedBySelf) {
  const key = JSON.stringify([artifact.kind, artifact.reference]);
  const { recordKey, route, receipt } = await reserveDelivery(runId, sessionId, key, initiatedBySelf);
  if (receipt.sent) return;
  const fileInfo = await uploadArtifact(cfg, route, artifact);
  const body = { msg_type: 7, media: { file_info: fileInfo }, msg_seq: receipt.seq };
  if (route.lastMessageId) body.msg_id = route.lastMessageId;
  await qqApiCall(cfg, "POST", messagePathOf(route.kind, route.targetId), body);
  await confirmDelivery(recordKey, key);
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
    try { await deliverText(cfg, runId, ev.sessionId, ev.outputId, text, Boolean(ev.initiatedBySelf)); } catch (error) { errors.push(error.message); }
  }
  for (const artifact of ev.artifacts || []) {
    if (!artifactEnabled(cfg, artifact)) continue;
    try { await deliverArtifact(cfg, runId, ev.sessionId, artifact, Boolean(ev.initiatedBySelf)); } catch (error) { errors.push(error.message); }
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
      if (msgId) {
        existing.lastMessageId = msgId;
        existing.lastMessageAt = nowMs();
      }
      existing.msgSeq = 0;
      existing.updatedAt = nowMs();
      store.byRoute[rKey] = existing;
      await saveRouteStore(store);
      return { session: live, route: existing, created: false };
    }
    delete store.bySession[existing.sessionId];
  }
  if (existing?.sessionId) delete store.bySession[existing.sessionId];

  const prefix = kind === "group" ? "QQ群 · " : "QQ · ";
  const overrideAssistant = trimStr(await mio.kv.get(`qq_assistant_override:${rKey}`));
  const created = await mio.sessions.create({
    assistantId: overrideAssistant || cfg.assistantId || null,
    title: prefix + String(targetId).slice(0, 12),
  });
  const now = nowMs();
  const record = {
    routeKey: rKey,
    sessionId: created.id,
    kind,
    targetId: String(targetId),
    lastMessageId: msgId || null,
    lastMessageAt: msgId ? now : 0,
    msgSeq: 0,
    title: created.title,
    updatedAt: now,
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

function isAudioAttachment(att, url) {
  const ct = trimStr(att?.content_type).toLowerCase();
  if (ct === "voice" || ct.startsWith("audio/") || ct.includes("silk") || ct.includes("amr")) return true;
  const name = trimStr(att?.filename).toLowerCase();
  const path = trimStr(url).split(/[?#]/)[0].toLowerCase();
  return /\.(silk|slk|amr|ogg|oga|opus|wav|mp3|m4a|aac|flac|webm)$/.test(name) ||
    /\.(silk|slk|amr|ogg|oga|opus|wav|mp3|m4a|aac|flac|webm)$/.test(path);
}

function sanitizeErrorReason(err) {
  const raw = trimStr(err?.message || err || "未知错误").replace(/\s+/g, " ");
  return raw.length > 140 ? `${raw.slice(0, 140)}…` : raw;
}

function formatQqAudioPlaceholder(label, reason, parsed) {
  const tag = label ? `语音消息（${label}）` : "语音消息";
  if (parsed) return `[${tag}·已解析占位：${reason}]`;
  return `[${tag}·未解析占位：这是一段未解析的音频内容，原因：${reason}]`;
}

function detectAudioMagic(base64Str) {
  const head = trimStr(base64Str).slice(0, 24);
  if (!head) return "";
  if (head.startsWith("AiMhU0lMS19WMw") || head.startsWith("IyFTSUxLX1Yz")) return "silk";
  if (head.startsWith("IyFBTVI")) return "amr";
  if (head.startsWith("T2dnUw")) return "ogg";
  if (head.startsWith("UklGR")) return "wav";
  if (head.startsWith("SUQz") || head.startsWith("//s") || head.startsWith("/+")) return "mp3";
  if (head.startsWith("ZkxhQw")) return "flac";
  return "";
}

function inferQqAudioFileName(att, url, magicExt) {
  const pickExt = (s) => {
    const m = /\.([a-z0-9]{2,5})$/i.exec(trimStr(s).split(/[?#]/)[0]);
    return m ? m[1].toLowerCase() : "";
  };
  const name = trimStr(att?.filename);
  const nameExt = pickExt(name);
  if (magicExt && (!nameExt || (nameExt === "amr" && magicExt === "silk"))) {
    return name ? `${name.replace(/\.[^.]+$/, "")}.${magicExt}` : `voice.${magicExt}`;
  }
  if (name && nameExt) return name;
  const urlExt = pickExt(url);
  if (urlExt) return name ? `${name}.${urlExt}` : `voice.${urlExt}`;
  const ct = trimStr(att?.content_type).toLowerCase();
  let ext = magicExt || "";
  if (!ext) {
    if (ct.includes("silk")) ext = "silk";
    else if (ct.includes("amr")) ext = "amr";
    else if (ct.includes("ogg") || ct.includes("opus")) ext = "ogg";
    else if (ct.includes("mpeg") || ct.includes("mp3")) ext = "mp3";
    else if (ct.includes("wav")) ext = "wav";
    else if (ct.includes("m4a") || ct.includes("mp4") || ct.includes("aac")) ext = "m4a";
    else if (ct.includes("flac")) ext = "flac";
  }
  return ext ? (name ? `${name}.${ext}` : `voice.${ext}`) : (name || "voice.amr");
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

async function transcribeQqAudio(att, url) {
  const label = trimStr(att?.filename);
  const availability = await checkAsrAvailability();
  if (!availability.ready) {
    return formatQqAudioPlaceholder(label, availability.reason, false);
  }
  const size = Number(att?.size || 0);
  if (size > MAX_AUDIO_BYTES) {
    return formatQqAudioPlaceholder(label, "音频体积超过 10MB 限制", false);
  }
  let magicExt = "";
  try {
    const audioRes = await mio.http.request({
      url,
      method: "GET",
      responseType: "base64",
      timeoutMs: 30000,
    });
    if (!audioRes?.ok || !audioRes.body) {
      return formatQqAudioPlaceholder(label, `音频下载失败（HTTP ${audioRes?.status || "异常"}）`, false);
    }
    magicExt = detectAudioMagic(audioRes.body);
    const fileName = inferQqAudioFileName(att, url, magicExt);
    const asrRes = await mio.voice.asr(audioRes.body, { fileName });
    const transcript = trimStr(asrRes?.text);
    if (!transcript) {
      return formatQqAudioPlaceholder(label, "已完成转写但未识别到有效人声", true);
    }
    return `[语音转文字] ${transcript}`;
  } catch (e) {
    const rawReason = sanitizeErrorReason(e);
    const isSilk = magicExt === "silk" || /\.silk$/i.test(label) || trimStr(att?.content_type).toLowerCase().includes("silk");
    const reason = isSilk
      ? `QQ SILK 语音格式暂不被当前语音识别 API 支持（${rawReason}）`
      : `语音转文字失败（${rawReason}）`;
    await mio.log.warn(`QQ 语音识别失败：${reason}`);
    return formatQqAudioPlaceholder(label, reason, false);
  }
}

function isTextAttachment(att, url) {
  if (att?.size && Number(att.size) > TEXT_DOC_MAX_BYTES) return false;
  const ct = trimStr(att?.content_type).toLowerCase();
  if (ct.startsWith("text/") || ct === "application/json" || ct === "application/xml" || ct === "application/javascript") {
    return true;
  }
  const name = trimStr(att?.filename) || trimStr(url).split(/[?#]/)[0];
  return TEXT_EXT_RE.test(name);
}

async function extractAttachments(d) {
  const list = Array.isArray(d?.attachments) ? d.attachments : [];
  const images = [];
  const notes = [];
  for (const att of list) {
    const url = normalizeAttachmentUrl(att?.url);
    if (!url) continue;
    if (isImageAttachment(att)) {
      images.push(url);
    } else if (isAudioAttachment(att, url)) {
      notes.push(await transcribeQqAudio(att, url));
    } else if (isTextAttachment(att, url)) {
      const label = trimStr(att?.filename) || "text.txt";
      try {
        const dl = await mio.http.get(url);
        if (dl?.ok && dl.body) {
          const content = dl.body.length > TEXT_DOC_EXCERPT_LEN
            ? `${dl.body.slice(0, TEXT_DOC_EXCERPT_LEN)}\n…（已截断）`
            : dl.body;
          notes.push(`[文件内容 · ${label}]\n${content}`);
        } else {
          notes.push(`[附件 · ${label}] ${url}`);
        }
      } catch (e) {
        await mio.log.warn(`读取 QQ 文本附件失败：${e.message}`);
        notes.push(`[附件 · ${label}] ${url}`);
      }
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
  const args = trimStr(m[2]);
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
  if (name === "retry") {
    const store = await loadRouteStore();
    const rec = store.byRoute[rKey];
    if (!rec?.sessionId) {
      await sendQqText(cfg, tempRoute, "尚未绑定会话，请先发消息开始对话。");
      return true;
    }
    const res = await mio.agent.regenerate(rec.sessionId);
    if (res?.started && res.runId) {
      await rememberInput(null, res.runId, { ...tempRoute, sessionId: rec.sessionId, lastMessageAt: nowMs() });
    } else {
      await sendQqText(cfg, tempRoute, "当前会话忙或无可重新生成的助手回复。");
    }
    return true;
  }
  if (name === "compact") {
    const store = await loadRouteStore();
    const rec = store.byRoute[rKey];
    if (!rec?.sessionId) {
      await sendQqText(cfg, tempRoute, "尚未绑定会话，请先发消息开始对话。");
      return true;
    }
    const res = await mio.agent.compact(rec.sessionId);
    const reply = res?.compacted
      ? `上下文压缩完成，已折叠 ${res.foldedCount || 0} 条消息。`
      : `未执行压缩：${res?.reason || "当前上下文无需压缩或会话正忙"}。`;
    await sendQqText(cfg, tempRoute, reply);
    return true;
  }
  if (name === "model") {
    const bound = await ensureSession(cfg, kind, targetId, msgId, false);
    const models = typeof mio.models?.list === "function" ? await mio.models.list() : [];
    const sessCfg = typeof mio.sessions?.getConfig === "function" ? await mio.sessions.getConfig(bound.session.id) : null;
    const currentId = trimStr(sessCfg?.chatModelId || bound.session.modelId);
    if (!args) {
      const cur = models.find((item) => item.id === currentId);
      const lines = [
        `当前模型：${cur ? `${cur.name} (${cur.wireId || cur.id})` : (currentId || "跟随默认")}`,
        "可用模型（发 /model 关键词 切换）：",
        ...models.slice(0, 15).map((item) => `· ${item.name} (${item.wireId || item.id})`),
      ];
      await sendQqText(cfg, tempRoute, lines.join("\n"));
      return true;
    }
    const q = args.toLowerCase();
    const matched = models.find((item) =>
      item.id.toLowerCase() === q ||
      String(item.wireId || "").toLowerCase() === q ||
      String(item.name || "").toLowerCase().includes(q) ||
      String(item.wireId || "").toLowerCase().includes(q),
    );
    if (!matched) {
      await sendQqText(cfg, tempRoute, `未找到匹配「${args}」的模型，可发 /model 查看列表。`);
      return true;
    }
    await mio.sessions.updateConfig(bound.session.id, { chatModelId: matched.id });
    await sendQqText(cfg, tempRoute, `已切换当前会话模型为：${matched.name} (${matched.wireId || matched.id})`);
    return true;
  }
  if (name === "assistant") {
    const list = typeof mio.assistants?.list === "function" ? await mio.assistants.list() : [];
    if (!args) {
      const overrideId = trimStr(await mio.kv.get(`qq_assistant_override:${rKey}`)) || cfg.assistantId;
      const cur = list.find((a) => a.id === overrideId);
      const lines = [
        `当前默认助手：${cur ? cur.name : (overrideId || "未指定")}`,
        "可用助手（发 /assistant 名称 切换并新建会话）：",
        ...list.slice(0, 15).map((a) => `· ${a.name} (${a.id.slice(0, 8)})`),
      ];
      await sendQqText(cfg, tempRoute, lines.join("\n"));
      return true;
    }
    const q = args.toLowerCase();
    const matched = list.find((a) => a.id.toLowerCase() === q || String(a.name || "").toLowerCase().includes(q));
    if (!matched) {
      await sendQqText(cfg, tempRoute, `未找到匹配「${args}」的助手。`);
      return true;
    }
    await mio.kv.set(`qq_assistant_override:${rKey}`, matched.id);
    const fresh = await ensureSession(cfg, kind, targetId, msgId, true);
    await sendQqText(cfg, fresh.route, `已切换默认助手为「${matched.name}」，并新建会话「${fresh.session.title}」。`);
    return true;
  }
  if (name === "status") {
    const store = await loadRouteStore();
    const rec = store.byRoute[rKey];
    if (!rec?.sessionId) {
      await sendQqText(cfg, tempRoute, "尚未绑定会话，直接发消息即可创建会话。");
      return true;
    }
    const [session, status, sessCfg, models] = await Promise.all([
      mio.sessions.get(rec.sessionId),
      mio.agent.status(rec.sessionId),
      typeof mio.sessions?.getConfig === "function" ? mio.sessions.getConfig(rec.sessionId) : null,
      typeof mio.models?.list === "function" ? mio.models.list() : [],
    ]);
    const modelId = trimStr(sessCfg?.chatModelId || session?.modelId);
    const modelObj = Array.isArray(models) ? models.find((item) => item.id === modelId) : null;
    const lines = [
      `会话：${session?.title || rec.title || rec.sessionId}`,
      `状态：${status?.running ? "生成中" : "空闲"}`,
      `模型：${modelObj ? `${modelObj.name} (${modelObj.wireId || modelObj.id})` : (modelId || "跟随默认")}`,
      `预设：${trimStr(sessCfg?.presetId) || "builtin_default"}`,
      `自动化/外部同步：${cfg.syncExternalReplies ? "开启" : "关闭"}`,
    ];
    await sendQqText(cfg, tempRoute, lines.join("\n"));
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
      "QQ Bot × Mio 指令：\n/new 新建会话 · /stop 停止 · /retry 重试\n/compact 压缩上下文 · /model [关键词] 切模型\n/assistant [名称] 切助手 · /status 状态\n/id 查看 OpenID · /help 说明",
    );
    return true;
  }
  return false;
}

async function handleLifecycleEvent(cfg, t, d, eventId) {
  if (t === "FRIEND_ADD") {
    const openid = trimStr(d.openid);
    if (openid && isAllowed(cfg, openid, openid)) {
      await sendEventWelcome(cfg, "c2c", openid, eventId, "你好，已连接 Mio，直接发文字、图片或语音即可对话。");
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
      await sendEventWelcome(cfg, "group", gid, eventId, "已加入本群，@我 即可与 Mio 对话（支持文字、图片与语音）。");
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
    await ensureAccessToken(cfg, true);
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
    const parsedAtt = await extractAttachments(d);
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
    const sendInput = { text: promptText, images: parsedAtt.images };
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
    if (usedSteer) {
      await rememberInput(inputKey);
    } else {
      const submitted = await mio.agent.send(bound.session.id, sendInput);
      const runId = trimStr(submitted?.runId);
      if (!runId) throw new Error("Agent 未返回运行标识");
      await rememberInput(inputKey, runId, { ...bound.route });
    }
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
  if (ev.type === "turn.error") {
    if (!(await shouldDeliverEvent(cfg, ev))) return;
    const runId = trimStr(ev.originRunId || ev.runId);
    await deliverText(cfg, runId, ev.sessionId, `failure:${ev.runId || ev.sessionId}`, `回复失败：${ev.error || "未知错误"}`, Boolean(ev.initiatedBySelf));
  }
  // turn.committed 为轻量终态信号；正文批次与成品均通过 output.ready 交付。
}

// ---- 主动推送工具（供大模型跨会话/自动化调用） ----

async function resolveProactiveTarget(targetIdArg, kindArg) {
  const store = await loadRouteStore();
  const explicitTarget = trimStr(targetIdArg);
  const explicitKind = trimStr(kindArg).toLowerCase();
  const all = Object.values(store.byRoute || {});
  if (explicitTarget) {
    const matched = all.find((r) => r.targetId === explicitTarget && (!explicitKind || r.kind === explicitKind));
    return {
      targetId: explicitTarget,
      kind: explicitKind === "group" || explicitKind === "c2c" ? explicitKind : (matched?.kind || "c2c"),
    };
  }
  if (all.length === 0) throw new Error("尚未有任何已绑定的 QQ 好友或群，请先传 target_id 或在 QQ 发一条消息给机器人");
  all.sort((a, b) => (Number(b.updatedAt) || 0) - (Number(a.updatedAt) || 0));
  return { targetId: all[0].targetId, kind: explicitKind === "group" || explicitKind === "c2c" ? explicitKind : all[0].kind };
}

async function qq_list_targets() {
  const store = await loadRouteStore();
  const items = Object.values(store.byRoute || {}).map((r) => ({
    targetId: r.targetId,
    kind: r.kind,
    title: r.title || "",
    sessionId: r.sessionId || "",
    updatedAt: r.updatedAt || 0,
  }));
  return JSON.stringify({ count: items.length, targets: items });
}

async function qq_send_message(args) {
  const cfg = await getConfig();
  const text = trimStr(args?.text);
  if (!text) throw new Error("text 不能为空");
  const target = await resolveProactiveTarget(args?.target_id, args?.kind);
  const chunks = splitChunks(text, MAX_TEXT_LEN);
  const path = messagePathOf(target.kind, target.targetId);
  for (let i = 0; i < chunks.length; i += 1) {
    await qqApiCall(cfg, "POST", path, { content: chunks[i], msg_type: 0, msg_seq: i + 1 });
  }
  return JSON.stringify({ ok: true, targetId: target.targetId, kind: target.kind });
}

async function qq_send_media(args) {
  const cfg = await getConfig();
  const ref = trimStr(args?.reference);
  if (!ref) throw new Error("reference 不能为空");
  const target = await resolveProactiveTarget(args?.target_id, args?.kind);
  const mediaKind = trimStr(args?.media_kind).toLowerCase() || (ref.startsWith("mio-video://") ? "video" : "image");
  const fileInfo = await uploadArtifact(cfg, target, { kind: mediaKind, reference: ref });
  await qqApiCall(cfg, "POST", messagePathOf(target.kind, target.targetId), {
    msg_type: 7,
    media: { file_info: fileInfo },
    msg_seq: 1,
  });
  return JSON.stringify({ ok: true, mediaKind, targetId: target.targetId, kind: target.kind });
}
