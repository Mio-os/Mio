// Vercel AI Gateway 官方联网检索插件 v1.0.0（Agent Plugins 1.0 / QuickJS）
// 移植自原内置 Vercel AI Gateway 工具：vercel_search / vercel_fetch

const VERCEL_GATEWAY_ENDPOINT = "https://ai-gateway.vercel.sh/v1/chat/completions";
const DEFAULT_MODEL = "alibaba/qwen3.7-flash";
const MAX_QUERY_CHARS = 128;
const MAX_URL_CHARS = 8192;

const FAILURE_MESSAGES = {
  NOT_CONFIGURED: "请先在 Vercel AI Gateway 插件设置中保存 API Key。",
  AUTHENTICATION: "Vercel AI Gateway API Key 无效。",
  ACCESS: "当前 Vercel 账户没有访问此模型或工具的权限。",
  BUDGET: "Vercel AI Gateway 余额不足或预算已用尽。",
  RATE_LIMIT: "Vercel AI Gateway 请求限流，请稍后重试。",
  NETWORK: "Vercel AI Gateway 连接失败或超时。",
  UPSTREAM: "Vercel AI Gateway 或上游检索服务暂时无法完成请求。",
  UNCONFIRMED_EXECUTION: "Vercel AI Gateway 回执缺少网关工具执行证据。",
};

function trimStr(v) {
  return typeof v === "string" ? v.trim() : "";
}

function isValidApiKeyChars(key) {
  for (let i = 0; i < key.length; i += 1) {
    const code = key.charCodeAt(i);
    if (code < 0x21 || code > 0x7e) return false;
  }
  return true;
}

function validateHttpUrl(raw) {
  const trimmed = trimStr(raw);
  if (!trimmed || trimmed.length > MAX_URL_CHARS || trimmed.includes("@")) {
    return null;
  }
  try {
    const parsed = new URL(trimmed);
    const proto = String(parsed.protocol || "").toLowerCase();
    if (proto !== "http:" && proto !== "https:") return null;
    if (!parsed.hostname) return null;
    if (parsed.username || parsed.password) return null;
    return trimmed;
  } catch (_) {
    return null;
  }
}

function hasHttpScheme(raw) {
  return /^https?:\/\//i.test(raw);
}

async function readGatewayConfig() {
  const all = await mio.config.all();
  const apiKey = trimStr(all && all.api_key);
  const model = trimStr(all && all.model) || DEFAULT_MODEL;
  return { apiKey, model };
}

async function vercelGatewayQuery({ apiKey, model, query, url }) {
  const key = trimStr(apiKey);
  if (!key) {
    return { ok: false, text: "", sourceUrls: [], failure: "NOT_CONFIGURED" };
  }
  if (!isValidApiKeyChars(key)) {
    return { ok: false, text: "", sourceUrls: [], failure: "AUTHENTICATION" };
  }

  let toolName;
  let toolType;
  let inputKey;
  let instruction;
  let value;
  let isSearch;

  const trimmedUrl = trimStr(url);
  const trimmedQuery = trimStr(query);
  if (trimmedUrl) {
    toolName = "deepseek_fetch";
    toolType = "vercel:deepseek_fetch";
    inputKey = "url";
    instruction =
      "Read the provided URL and summarize the relevant page content. Preserve the source URL.";
    value = trimmedUrl;
    isSearch = false;
  } else if (trimmedQuery) {
    toolName = "deepseek_search";
    toolType = "vercel:deepseek_search";
    inputKey = "query";
    instruction =
      "Search using the provided query. Summarize the findings and include genuine source URLs from the search results.";
    value = trimmedQuery;
    isSearch = true;
  } else {
    return { ok: false, text: "", sourceUrls: [], failure: "INVALID_RESPONSE" };
  }

  const toolCfg = { [inputKey]: value };
  if (isSearch) {
    toolCfg.count = 5;
  }
  const payload = {
    model: trimStr(model) || DEFAULT_MODEL,
    reasoning: { effort: "none" },
    messages: [
      {
        role: "user",
        content: `${instruction}\n${inputKey}: ${value}`,
      },
    ],
    tools: [
      {
        type: toolType,
        config: toolCfg,
      },
    ],
    tool_choice: "required",
    max_tokens: 2048,
  };

  let resp;
  try {
    resp = await mio.http.request({
      method: "POST",
      url: VERCEL_GATEWAY_ENDPOINT,
      headers: {
        Authorization: `Bearer ${key}`,
        "Content-Type": "application/json",
        Accept: "application/json",
      },
      body: JSON.stringify(payload),
      timeoutMs: 45000,
    });
  } catch (_) {
    return { ok: false, text: "", sourceUrls: [], failure: "NETWORK" };
  }

  const status = typeof resp?.status === "number" ? resp.status : 0;
  if (!resp?.ok) {
    const failure =
      status === 401
        ? "AUTHENTICATION"
        : status === 402
          ? "BUDGET"
          : status === 403
            ? "ACCESS"
            : status === 429
              ? "RATE_LIMIT"
              : "UPSTREAM";
    return { ok: false, text: "", sourceUrls: [], failure };
  }

  let data;
  try {
    data = JSON.parse(typeof resp.body === "string" ? resp.body : "");
  } catch (_) {
    return { ok: false, text: "", sourceUrls: [], failure: "INVALID_RESPONSE" };
  }

  if (!data || typeof data !== "object") {
    return { ok: false, text: "", sourceUrls: [], failure: "INVALID_RESPONSE" };
  }
  if (data.error !== undefined && data.error !== null) {
    return { ok: false, text: "", sourceUrls: [], failure: "UPSTREAM" };
  }

  const msg = Array.isArray(data.choices) && data.choices[0] ? data.choices[0].message : null;
  if (!msg || typeof msg !== "object") {
    return { ok: false, text: "", sourceUrls: [], failure: "INVALID_RESPONSE" };
  }

  const calls = msg?.provider_metadata?.gateway?.gatewayToolCalls;
  let count = 0;
  if (typeof calls === "number" && Number.isFinite(calls)) {
    count = calls;
  } else if (calls && typeof calls === "object") {
    const byName = calls[toolName];
    const byType = calls[toolType];
    if (typeof byName === "number" && Number.isFinite(byName)) {
      count = byName;
    } else if (typeof byType === "number" && Number.isFinite(byType)) {
      count = byType;
    }
  }
  if (count <= 0) {
    return { ok: false, text: "", sourceUrls: [], failure: "UNCONFIRMED_EXECUTION" };
  }

  const text = trimStr(msg.content);
  if (!text) {
    return { ok: false, text: "", sourceUrls: [], failure: "INVALID_RESPONSE" };
  }

  const sourceUrls = [];
  if (Array.isArray(msg.annotations)) {
    for (const ann of msg.annotations) {
      if (ann && ann.type === "url_citation") {
        const cited = trimStr(ann?.url_citation?.url);
        if (cited && hasHttpScheme(cited) && !cited.includes("@")) {
          if (!sourceUrls.includes(cited)) {
            sourceUrls.push(cited);
          }
        }
      }
    }
  }

  return { ok: true, text, sourceUrls, failure: null };
}

function formatVercelResult(toolName, field, value, res) {
  if (!res.ok) {
    const msg =
      (res.failure && FAILURE_MESSAGES[res.failure]) ||
      "Vercel AI Gateway 返回的内容不可用。";
    throw new Error(msg);
  }
  let out = `${toolName}\n${field} = ${value}\n\n${res.text}`;
  if (res.sourceUrls.length > 0) {
    out += `\n\n来源\n${res.sourceUrls.join("\n")}`;
  }
  return out;
}

async function vercel_search(args) {
  const q = trimStr(args && args.query);
  const charCount = Array.from(q).length;
  if (!q || charCount > MAX_QUERY_CHARS) {
    throw new Error("请输入 1–128 个字符的搜索词。");
  }
  const cfg = await readGatewayConfig();
  const res = await vercelGatewayQuery({
    apiKey: cfg.apiKey,
    model: cfg.model,
    query: q,
    url: "",
  });
  return formatVercelResult("vercel_search", "query", q, res);
}

async function vercel_fetch(args) {
  const raw = validateHttpUrl(args && args.url);
  if (!raw) {
    throw new Error("请输入带主机名且无账号密码的 HTTP(S) 网址。");
  }
  const cfg = await readGatewayConfig();
  const res = await vercelGatewayQuery({
    apiKey: cfg.apiKey,
    model: cfg.model,
    query: "",
    url: raw,
  });
  return formatVercelResult("vercel_fetch", "url", raw, res);
}

module.exports = {
  vercel_search,
  vercel_fetch,
};
