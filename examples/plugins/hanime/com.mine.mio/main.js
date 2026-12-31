// Hanime1 官方检索插件 v1.0.0（Agent Plugins 1.0 / QuickJS）
// 移植自原内置垂直检索工具：hanime_search / hanime_details

const HANIME_BASE_URL = "https://hanime1.me";
const BROWSER_UA =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";

function argStr(args, key) {
  if (!args || typeof args !== "object") return "";
  const v = args[key];
  return typeof v === "string" ? v.trim() : "";
}

function optPositiveInt(args, key, fallback) {
  if (!args || typeof args !== "object") return fallback;
  const v = args[key];
  let n = 0;
  if (typeof v === "number" && Number.isFinite(v)) {
    n = Math.trunc(v);
  } else if (typeof v === "string" && v.trim() !== "") {
    const parsed = Number(v.trim());
    if (Number.isFinite(parsed)) n = Math.trunc(parsed);
  }
  return n > 0 ? n : fallback;
}

function stripHtmlTags(raw) {
  return String(raw ?? "").replace(/<[^>]*>/g, "");
}

function escapeRegExp(s) {
  return s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

async function readCookie() {
  const all = await mio.config.all();
  const raw = all && typeof all.cookie === "string" ? all.cookie : "";
  return raw.trim().replace(/[\r\n\0]/g, "");
}

async function hanimeGet(baseUrl, params, cookie) {
  let url = baseUrl;
  if (Array.isArray(params) && params.length > 0) {
    const qs = new URLSearchParams();
    for (const [k, v] of params) {
      qs.append(k, String(v));
    }
    url = `${baseUrl}?${qs.toString()}`;
  }
  const headers = {
    "User-Agent": BROWSER_UA,
    Accept: "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "zh-CN,zh;q=0.9,en;q=0.8",
    Referer: `${HANIME_BASE_URL}/`,
  };
  if (cookie) {
    headers.Cookie = cookie;
  }
  const resp = await mio.http.request({
    method: "GET",
    url,
    headers,
    timeoutMs: 20000,
  });
  const status = typeof resp?.status === "number" ? resp.status : 0;
  const body = typeof resp?.body === "string" ? resp.body : "";
  if (
    status === 403 ||
    status === 503 ||
    body.includes("Just a moment") ||
    body.includes("cf-chl")
  ) {
    throw new Error(
      `被 Cloudflare 拦截（HTTP ${status}）。请在 Hanime1 插件设置中粘贴浏览器 Cookie（含 cf_clearance）后重试`,
    );
  }
  if (status >= 400 || !resp?.ok) {
    throw new Error(`HTTP ${status || "异常"}`);
  }
  return body;
}

function parseHanimeSearch(html) {
  const tagRe = /<a\b([^>]*)>/gi;
  const hrefRe = /\bhref=["'][^"']*\/watch\?v=(\d+)["']/i;
  const titleRe = /\btitle=["']([^"']+)["']/i;
  const seen = new Set();
  const out = [];
  let m;
  while ((m = tagRe.exec(html)) !== null) {
    const attrs = m[1] || "";
    const hm = hrefRe.exec(attrs);
    if (!hm) continue;
    const vid = hm[1];
    if (seen.has(vid)) continue;
    seen.add(vid);
    const tm = titleRe.exec(attrs);
    const rawTitle = tm && typeof tm[1] === "string" ? tm[1].trim() : "";
    const title = rawTitle || `Video #${vid}`;
    out.push([vid, title]);
    if (out.length >= 24) break;
  }
  return out;
}

function extractHanimeVid(raw) {
  const trimmed = String(raw ?? "").trim();
  if (/^\d+$/.test(trimmed)) return trimmed;
  const m = /[?&]v=(\d+)/.exec(trimmed);
  return m ? m[1] : null;
}

function extractHtmlTitle(html) {
  const m = /<title[^>]*>([\s\S]*?)<\/title>/i.exec(html);
  if (!m) return null;
  const cleaned = stripHtmlTags(m[1]).trim();
  return cleaned || null;
}

function extractMetaContent(html, name) {
  const tagRe = /<meta\b([^>]*)>/gi;
  const nameRe = new RegExp(`\\bname=["']${escapeRegExp(name)}["']`, "i");
  const contentRe = /\bcontent=["']([^"']+)["']/i;
  let m;
  while ((m = tagRe.exec(html)) !== null) {
    const attrs = m[1] || "";
    if (!nameRe.test(attrs)) continue;
    const cm = contentRe.exec(attrs);
    if (cm && cm[1].trim()) return cm[1].trim();
  }
  return null;
}

function extractVideoSources(html) {
  const tagRe = /<source\b([^>]*)>/gi;
  const srcRe = /\bsrc=["']([^"']+)["']/i;
  const sizeRe = /\bsize=["'](\d+)["']/i;
  const out = [];
  let m;
  while ((m = tagRe.exec(html)) !== null) {
    const attrs = m[1] || "";
    const sm = srcRe.exec(attrs);
    if (!sm) continue;
    const zm = sizeRe.exec(attrs);
    const res = zm ? `${zm[1]}p` : "default";
    out.push([res, sm[1]]);
  }
  return out;
}

async function hanime_search(args) {
  const query = argStr(args, "query");
  const rawGenre = argStr(args, "genre");
  const rawSort = argStr(args, "sort");
  const rawDuration = argStr(args, "duration");
  const genre = rawGenre === "全部" ? "" : rawGenre;
  const sort = rawSort === "全部" ? "" : rawSort;
  const duration = rawDuration === "全部" ? "" : rawDuration;
  const page = optPositiveInt(args, "page", 1);
  const cookie = await readCookie();

  let html;
  try {
    html = await hanimeGet(
      `${HANIME_BASE_URL}/search`,
      [
        ["query", query],
        ["genre", genre],
        ["sort", sort],
        ["duration", duration],
        ["page", String(page)],
      ],
      cookie,
    );
  } catch (e) {
    throw new Error(`❌ 抓取失败: ${e?.message || e}`);
  }

  const items = parseHanimeSearch(html);
  if (items.length === 0) {
    return "未找到符合条件的视频。";
  }
  let out = `🔍 Hanime1 搜索结果（第 ${page} 页，共 ${items.length} 部）\n====================\n`;
  for (let i = 0; i < items.length; i += 1) {
    const [vid, title] = items[i];
    out +=
      `\n${i + 1}. ${title}\n` +
      `   视频ID: ${vid}\n` +
      `   链接: ${HANIME_BASE_URL}/watch?v=${vid}\n`;
  }
  out += "\n（获取详情：调用 hanime_details，传入上面的链接或视频ID）";
  return out;
}

async function hanime_details(args) {
  const raw = argStr(args, "video");
  if (!raw) {
    throw new Error("❌ 缺少参数 video。");
  }
  const vid = extractHanimeVid(raw);
  if (!vid) {
    throw new Error("❌ 无法识别视频 ID，请传入有效的视频链接或纯数字 ID。");
  }
  const cookie = await readCookie();
  const watchUrl = `${HANIME_BASE_URL}/watch?v=${vid}`;
  let html;
  try {
    html = await hanimeGet(watchUrl, [], cookie);
  } catch (e) {
    throw new Error(`❌ 详情解析失败: ${e?.message || e}`);
  }

  const title = extractHtmlTitle(html) || `Video #${vid}`;
  const desc = extractMetaContent(html, "description") || "";
  const sources = extractVideoSources(html);
  let out = `📺 ${title}\n====================\n视频ID: ${vid}\n页面链接: ${watchUrl}\n`;
  if (sources.length > 0) {
    out += "\n【播放直链】\n";
    for (const [res, srcUrl] of sources) {
      out += `  ${res}: ${srcUrl}\n`;
    }
  }
  if (desc) {
    out += `\n【简介】${desc}\n`;
  }
  return out;
}

module.exports = {
  hanime_search,
  hanime_details,
};
