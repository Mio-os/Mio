/**
 * 桌面端跨业务共享表单校验原语（与 Rust `mio-llm/src/url_validate.rs`、`mio-prompt/src/regex_engine.rs` 1:1 对齐）。
 * 返回人类可读中文错误文案，校验通过返回 `null`。
 */

const VALID_REGEX_FLAGS = new Set(["g", "i", "m", "s", "u"]);

/** 校验必填 HTTP/HTTPS URL：拦截空串、空白字符、非 http/https 协议与无主机名地址。 */
export function validateHttpUrl(raw: string, label = "Base URL"): string | null {
  const trimmed = raw.trim();
  if (!trimmed) {
    return `请填写 ${label}`;
  }
  if (/\s/.test(trimmed)) {
    return `${label} 格式无效：不能包含空格或换行`;
  }
  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    return `${label} 格式无效：必须是以 http:// 或 https:// 开头的完整地址`;
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
    const proto = parsed.protocol.replace(/:$/, "");
    return `${label} 格式无效：仅支持 http:// 或 https:// 协议（当前为 ${proto}://）`;
  }
  if (!parsed.hostname || !parsed.hostname.trim()) {
    return `${label} 格式无效：缺少有效的主机名`;
  }
  return null;
}

/** 校验可选 HTTP/HTTPS URL（留空放行走协议默认地址，非空严格按 HTTP/HTTPS 校验）。 */
export function validateOptionalHttpUrl(raw: string, label = "Base URL"): string | null {
  if (!raw.trim()) return null;
  return validateHttpUrl(raw, label);
}

/** 校验显示正则表达式（支持 `/pattern/flags` 与裸模式，1:1 对齐 Rust `validate_regex_pattern`）。 */
export function validateRegexPattern(raw: string): string | null {
  if (!raw.trim()) {
    return "查找正则不能为空";
  }

  if (raw.startsWith("/")) {
    const lastSlash = raw.lastIndexOf("/");
    if (lastSlash > 0) {
      const body = raw.slice(1, lastSlash);
      const flags = raw.slice(lastSlash + 1);
      if (/^[a-zA-Z]*$/.test(flags)) {
        if (!body) {
          return "正则表达式内容不能为空";
        }
        const seen = new Set<string>();
        for (const ch of flags) {
          if (!VALID_REGEX_FLAGS.has(ch)) {
            return `正则修饰符无效：不支持的标志「${ch}」（仅支持 g、i、m、s、u）`;
          }
          if (seen.has(ch)) {
            return `正则修饰符重复：「${ch}」`;
          }
          seen.add(ch);
        }
        try {
          new RegExp(body, flags);
          return null;
        } catch (e) {
          return `正则表达式语法错误：${e instanceof Error ? e.message : String(e)}`;
        }
      }
    }
  }

  try {
    new RegExp(raw);
    return null;
  } catch (e) {
    return `正则表达式语法错误：${e instanceof Error ? e.message : String(e)}`;
  }
}

/** 将连通性测试返回文本规范化为单行干净摘要（短回复原样保留，仅超长时优雅省略）。 */
export function formatSingleLineSummary(raw: string, maxChars = 120): string {
  const collapsed = raw.replace(/\s+/g, " ").trim();
  if (!collapsed) return "";
  const chars = Array.from(collapsed);
  if (chars.length <= maxChars) return collapsed;
  return `${chars.slice(0, maxChars).join("")}…`;
}
