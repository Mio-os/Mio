// 萌娘百科官方检索插件 v1.0.0（Agent Plugins 1.0 / QuickJS）
// 移植自原内置 MediaWiki 垂直检索工具：moegirl_search / moegirl_page / moegirl_sections

const MOEGIRL_API_BASE = "https://moegirl.icu/api.php";
const MOEGIRL_SITE_BASE = "https://moegirl.icu";
const BROWSER_UA =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";

function argStr(args, key) {
  if (!args || typeof args !== "object") return "";
  const v = args[key];
  return typeof v === "string" ? v.trim() : "";
}

function optInt(args, key, fallback) {
  if (!args || typeof args !== "object") return fallback;
  const v = args[key];
  if (typeof v === "number" && Number.isFinite(v)) return Math.trunc(v);
  if (typeof v === "string" && v.trim() !== "") {
    const n = Number(v.trim());
    if (Number.isFinite(n)) return Math.trunc(n);
  }
  return fallback;
}

function optPositiveInt(args, key, fallback) {
  const n = optInt(args, key, 0);
  return n > 0 ? n : fallback;
}

function clamp(n, min, max) {
  return Math.max(min, Math.min(max, n));
}

function escapeRegExp(s) {
  return s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function stripHtmlTags(raw) {
  return String(raw ?? "").replace(/<[^>]*>/g, "");
}

function stripRefTags(raw) {
  const src = String(raw ?? "");
  const lower = src.toLowerCase();
  let out = "";
  let pos = 0;
  while (pos < src.length) {
    const start = lower.indexOf("<ref", pos);
    if (start === -1) {
      out += src.slice(pos);
      break;
    }
    const nextCh = lower[start + 4] || "";
    if (nextCh && !/[\s>/]/.test(nextCh)) {
      out += src.slice(pos, start + 4);
      pos = start + 4;
      continue;
    }
    const openEnd = src.indexOf(">", start + 4);
    if (openEnd === -1) {
      out += src.slice(pos);
      break;
    }
    out += src.slice(pos, start);
    if (src[openEnd - 1] === "/") {
      pos = openEnd + 1;
      continue;
    }
    const closeIdx = lower.indexOf("</ref>", openEnd + 1);
    if (closeIdx === -1) {
      // Unclosed <ref>: keep remainder safely without O(N^2) backtracking.
      out += src.slice(start);
      break;
    }
    pos = closeIdx + 6;
  }
  return out;
}

function extractTemplateBlocks(content, templateName) {
  const out = [];
  const src = String(content ?? "");
  let pos = 0;
  const maxMatches = 64;
  while (pos < src.length && out.length < maxMatches) {
    const start = src.indexOf("{{", pos);
    if (start === -1) break;
    let cursor = start + 2;
    while (cursor < src.length && /\s/.test(src[cursor])) cursor += 1;
    if (src.startsWith(templateName, cursor)) {
      const end = src.indexOf("}}", cursor + templateName.length);
      if (end === -1) break;
      out.push(src.slice(start, end + 2));
      pos = end + 2;
    } else {
      pos = start + 2;
    }
  }
  return out;
}

function cleanWikitext(text) {
  let s = stripRefTags(text);
  s = s.replace(/'''(.*?)'''/g, "**$1**");
  s = s.replace(/''(.*?)''/g, "*$1*");
  s = s.replace(/\[\[([^|\]]+)\|([^\]]+)\]\]/g, "[$2]($1)");
  s = s.replace(/\[\[([^\]]+)\]\]/g, "[$1]($1)");
  s = s.replace(/^===\s*(.*?)\s*===$/gm, "### $1");
  s = s.replace(/^==\s*(.*?)\s*==$/gm, "## $1");
  return s;
}

function extractHeadings(text) {
  const re = /^(#{1,6})\s+(.+)$/gm;
  const hits = [];
  let m;
  while ((m = re.exec(text)) !== null) {
    hits.push([m[1].length, m[2].trim()]);
  }
  if (hits.length === 0) return "";
  let out = "📋 页面目录\n====================\n";
  for (const [lvl, heading] of hits) {
    const indent = "  ".repeat(Math.max(0, lvl - 1));
    out += `${indent}• ${heading}\n`;
  }
  out += "\n";
  return out;
}

function sliceByCodePoints(text, maxLen) {
  const chars = Array.from(String(text ?? ""));
  const total = chars.length;
  if (total <= maxLen) {
    return { text: String(text ?? ""), total, truncated: false };
  }
  return {
    text: chars.slice(0, maxLen).join(""),
    total,
    truncated: true,
  };
}

async function moegirlGet(params) {
  const qs = new URLSearchParams();
  for (const [k, v] of params) {
    qs.append(k, String(v));
  }
  const url = `${MOEGIRL_API_BASE}?${qs.toString()}`;
  const resp = await mio.http.request({
    method: "GET",
    url,
    headers: {
      "User-Agent": BROWSER_UA,
      Accept: "*/*",
    },
    timeoutMs: 20000,
  });
  const raw = typeof resp?.body === "string" ? resp.body : "";
  if (!resp?.ok && !raw.trim()) {
    throw new Error(`HTTP ${resp?.status ?? "异常"}`);
  }
  return { raw, status: resp?.status ?? 0, ok: Boolean(resp?.ok) };
}

function parseApiJson(resp) {
  let data = null;
  try {
    data = JSON.parse(resp.raw);
  } catch (_) {
    data = null;
  }
  if (data && data.error !== undefined && data.error !== null) {
    throw new Error(`❌ API 错误: ${resp.raw}`);
  }
  if (!resp.ok) {
    throw new Error(`❌ 请求萌娘百科失败：HTTP ${resp.status}`);
  }
  return data && typeof data === "object" ? data : {};
}

async function moegirl_search(args) {
  const keyword = argStr(args, "keyword");
  if (!keyword) {
    throw new Error("❌ 未提供搜索关键词");
  }
  const limit = clamp(optPositiveInt(args, "limit", 5), 1, 20);
  let resp;
  try {
    resp = await moegirlGet([
      ["action", "query"],
      ["format", "json"],
      ["list", "search"],
      ["srsearch", keyword],
      ["srlimit", String(limit)],
      ["srprop", "snippet"],
    ]);
  } catch (e) {
    throw new Error(`❌ 请求萌娘百科失败：${e?.message || e}`);
  }
  const data = parseApiJson(resp);
  const items = data?.query?.search;
  if (!Array.isArray(items) || items.length === 0) {
    return "❌ 未找到相关条目";
  }
  let out = "🔍 萌娘百科搜索结果\n====================\n";
  for (let i = 0; i < items.length; i += 1) {
    const item = items[i] || {};
    const title = typeof item.title === "string" ? item.title : "";
    const pageid = typeof item.pageid === "number" ? Math.trunc(item.pageid) : 0;
    const snippet = stripHtmlTags(typeof item.snippet === "string" ? item.snippet : "");
    out +=
      `\n${i + 1}. ${title}\n` +
      `   页面ID: ${pageid}\n` +
      `   链接: ${MOEGIRL_SITE_BASE}/index.php?curid=${pageid}\n` +
      `   摘要: ${snippet}\n`;
  }
  return out;
}

async function moegirl_page(args) {
  const pageid = optPositiveInt(args, "pageid", 0);
  const title = argStr(args, "title");
  const maxLen = clamp(optPositiveInt(args, "max_length", 2000), 200, 32000);
  if (pageid === 0 && !title) {
    throw new Error("❌ 请提供 pageid 或 title");
  }
  const params = [
    ["action", "parse"],
    ["format", "json"],
    ["prop", "wikitext"],
  ];
  if (pageid !== 0) {
    params.push(["pageid", String(pageid)]);
  } else {
    params.push(["page", title]);
  }
  let resp;
  try {
    resp = await moegirlGet(params);
  } catch (e) {
    throw new Error(`❌ 请求萌娘百科失败：${e?.message || e}`);
  }
  const data = parseApiJson(resp);
  const parse = data?.parse;
  if (!parse || typeof parse !== "object") {
    throw new Error("❌ 获取页面失败: 无 parse 数据");
  }
  const pageTitle =
    typeof parse.title === "string" && parse.title.length > 0
      ? parse.title
      : title || String(pageid);
  const content = typeof parse?.wikitext?.["*"] === "string" ? parse.wikitext["*"] : "";
  const cleaned = cleanWikitext(content);
  const toc = extractHeadings(cleaned);
  const sliced = sliceByCodePoints(cleaned, maxLen);
  const suffix = sliced.truncated
    ? `\n\n... (剩余 ${sliced.total - maxLen} 字符)`
    : `\n\n(完整内容，共 ${sliced.total} 字符)`;
  return `${toc}📖 ${pageTitle}\n====================\n\n${sliced.text}${suffix}`;
}

async function moegirl_sections(args) {
  const pageid = optPositiveInt(args, "pageid", 0);
  const title = argStr(args, "title");
  const sectionTitles = Array.isArray(args?.section_titles)
    ? args.section_titles.filter((v) => typeof v === "string")
    : [];
  const templateNames = Array.isArray(args?.template_names)
    ? args.template_names.filter((v) => typeof v === "string")
    : [];
  const maxLen = clamp(optPositiveInt(args, "max_length", 5000), 200, 32000);

  if (sectionTitles.length === 0 && templateNames.length === 0) {
    throw new Error("❌ 请提供 section_titles 或 template_names");
  }
  if (pageid === 0 && !title) {
    throw new Error("❌ 请提供 pageid 或 title");
  }
  const params = [
    ["action", "parse"],
    ["format", "json"],
    ["prop", "wikitext"],
  ];
  if (pageid !== 0) {
    params.push(["pageid", String(pageid)]);
  } else {
    params.push(["page", title]);
  }
  let resp;
  try {
    resp = await moegirlGet(params);
  } catch (e) {
    throw new Error(`❌ 请求萌娘百科失败：${e?.message || e}`);
  }
  const data = parseApiJson(resp);
  const content = typeof data?.parse?.wikitext?.["*"] === "string" ? data.parse.wikitext["*"] : "";
  const lines = content.split(/\r?\n/);
  const headingRe = /^(=+)\s*(.*?)\s*=+\s*$/;
  const results = [];

  for (const st of sectionTitles) {
    const needle = st.toLowerCase();
    let found = false;
    let level = 0;
    const buf = [];
    for (const line of lines) {
      const m = headingRe.exec(line);
      if (m) {
        const lvl = m[1].length;
        const h = m[2].trim();
        if (!found && h.toLowerCase().includes(needle)) {
          found = true;
          level = lvl;
          buf.push(`📖 ${h}\n====================`);
          continue;
        }
        if (found && lvl <= level) {
          break;
        }
      }
      if (found) {
        buf.push(line);
      }
    }
    if (found) {
      results.push(buf.join("\n"));
    }
  }

  for (const tn of templateNames.slice(0, 32)) {
    const trimmed = tn.trim();
    if (!trimmed || trimmed.length > 256) continue;
    for (const block of extractTemplateBlocks(content, trimmed)) {
      results.push(`🔧 模板: ${trimmed}\n====================\n\n${block}`);
    }
  }

  if (results.length === 0) {
    throw new Error("❌ 未找到匹配的标题或模板");
  }
  const combined = results.join("\n\n--------------------------------------------------\n\n");
  const sliced = sliceByCodePoints(combined, maxLen);
  if (sliced.truncated) {
    return `${sliced.text}\n\n... (剩余 ${sliced.total - maxLen} 字符)`;
  }
  return sliced.text;
}

module.exports = {
  moegirl_search,
  moegirl_page,
  moegirl_sections,
};
