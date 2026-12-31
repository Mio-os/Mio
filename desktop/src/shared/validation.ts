/**
 * 桌面端跨业务共享表单校验原语（与 Rust `mio-llm/src/url_validate.rs`、`mio-prompt/src/regex_engine.rs`、
 * `mio-knowledge/src/validate.rs`、`mio-tools/src/{skills,container_validate}.rs`、`mio-kernel/src/automation_schedule.rs` 1:1 对齐）。
 * 返回人类可读中文错误文案，校验通过返回 `null`。
 */

const VALID_REGEX_FLAGS = new Set(["g", "i", "m", "s", "u"]);
const KEBAB_CASE_SKILL_RE = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;
const STRICT_INT_RE = /^-?\d+$/;
const STRICT_DECIMAL_RE = /^[+-]?(?:\d+\.?\d*|\.\d+)$/;
// eslint-disable-next-line no-control-regex
const CONTROL_CHAR_RE = /[\u0000-\u001f\u007f]/;

export const KNOWLEDGE_TOP_K_MIN = 1;
export const KNOWLEDGE_TOP_K_MAX = 50;
export const KNOWLEDGE_DIMENSIONS_MIN = 1;
export const KNOWLEDGE_DIMENSIONS_MAX = 65536;
export const MEMORY_FILE_NAME_MAX_CHARS = 128;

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

const WEB_SEARCH_TOOL_NAME_RE = /^[A-Za-z][A-Za-z0-9_-]{0,63}$/;

/** 校验联网搜索动态工具名（与 Rust `is_valid_web_search_tool_name` / Kotlin `WebSearchToolNamePattern` 1:1 对齐）。 */
export function validateWebSearchToolName(raw: string): string | null {
  const trimmed = raw.trim();
  if (!trimmed) {
    return "请填写工具名";
  }
  if (!WEB_SEARCH_TOOL_NAME_RE.test(trimmed)) {
    return "工具名须以英文字母开头，仅含字母、数字、下划线或连字符（最长 64 字符）";
  }
  return null;
}

/**
 * 校验联网搜索引擎实例地址（与 Rust `validate_web_search_instance_url` / Kotlin `validateWebSearchInstanceUrl` 1:1 对齐）：
 * - SEARXNG：必填合法 HTTP/HTTPS URL；
 * - 其他引擎（ZHIPU / BRAVE / EXA / DEEPSEEK）：留空放行走官方默认端点，非空严格按 HTTP/HTTPS URL 校验。
 */
export function validateWebSearchInstanceUrl(engine: string, raw: string): string | null {
  if (engine === "SEARXNG") {
    return validateHttpUrl(raw, "SearXNG 实例地址");
  }
  return validateOptionalHttpUrl(raw, "搜索引擎实例地址");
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

/** 校验新建自定义技能名称（1–64 位 kebab-case，禁止 `bundled` 及路径字符，对齐 Rust `validate_new_skill_name`）。 */
export function validateSkillName(raw: string): string | null {
  const trimmed = raw.trim();
  if (!trimmed) {
    return "请填写技能名称";
  }
  if (trimmed.length > 64) {
    return "技能名称长度不能超过 64 个字符";
  }
  if (trimmed.toLowerCase() === "bundled") {
    return "技能名称不能使用保留名「bundled」";
  }
  if (!KEBAB_CASE_SKILL_RE.test(trimmed)) {
    return "技能名称非法（需 kebab-case 格式）：仅支持小写字母、数字与连字符（如 sql-audit），不能包含路径字符、空格或大写字母";
  }
  return null;
}

/** 校验技能目录内新建文件/目录相对路径（禁止 `..`、`\\`、`:`、控制字符与空段）。 */
export function validateSkillEntryRelPath(
  raw: string,
  kind: "file" | "folder" = "file",
): string | null {
  const label = kind === "folder" ? "目录名" : "文件名";
  const trimmed = raw.trim();
  if (!trimmed) {
    return `请填写${label}`;
  }
  if (CONTROL_CHAR_RE.test(trimmed)) {
    return `${label}不能包含控制字符`;
  }
  if (trimmed.includes("\\") || trimmed.includes(":")) {
    return `${label}非法：不能包含反斜杠（\\）或盘符（:）`;
  }
  const normalized = trimmed.replace(/^\/+|\/+$/g, "");
  if (!normalized) {
    return `请填写有效${label}`;
  }
  const segments = normalized.split("/");
  for (const seg of segments) {
    if (!seg || seg === "." || seg === ".." || seg.includes("..")) {
      return `${label}非法：不能包含空路径段或上级路径（..）`;
    }
  }
  return null;
}

export interface KnowledgeConfigDraftInput {
  name: string;
  topK: string;
  threshold: string;
  dimensions: string;
}

export interface KnowledgeConfigFieldErrors {
  name?: string;
  topK?: string;
  threshold?: string;
  dimensions?: string;
}

export interface ParsedKnowledgeConfigValues {
  name: string;
  topK: number;
  threshold: number;
  dimensions: number | null;
}

export type KnowledgeConfigValidationResult =
  | { ok: true; values: ParsedKnowledgeConfigValues; errors: KnowledgeConfigFieldErrors }
  | { ok: false; firstError: string; errors: KnowledgeConfigFieldErrors };

/**
 * 基于字符串草稿严格校验知识库配置（对齐 Rust `validate_knowledge_base`）：
 * 严禁静默 clamp 或把 0/负数吞为默认值。
 */
export function parseAndValidateKnowledgeConfig(
  input: KnowledgeConfigDraftInput,
): KnowledgeConfigValidationResult {
  const errors: KnowledgeConfigFieldErrors = {};
  const name = input.name.trim();
  if (!name) {
    errors.name = "请填写知识库名称";
  }

  const rawTopK = input.topK.trim();
  let topK = Number.NaN;
  if (!rawTopK) {
    errors.topK = `请填写召回 TopK（${KNOWLEDGE_TOP_K_MIN}–${KNOWLEDGE_TOP_K_MAX} 的整数）`;
  } else if (!STRICT_INT_RE.test(rawTopK)) {
    errors.topK = `召回 TopK 必须是 ${KNOWLEDGE_TOP_K_MIN} 到 ${KNOWLEDGE_TOP_K_MAX} 之间的正整数`;
  } else {
    topK = Number(rawTopK);
    if (!Number.isInteger(topK) || topK < KNOWLEDGE_TOP_K_MIN || topK > KNOWLEDGE_TOP_K_MAX) {
      errors.topK = `召回 TopK 必须是 ${KNOWLEDGE_TOP_K_MIN} 到 ${KNOWLEDGE_TOP_K_MAX} 之间的正整数`;
    }
  }

  const rawThreshold = input.threshold.trim();
  let threshold = Number.NaN;
  if (!rawThreshold) {
    errors.threshold = "请填写相似度阈值（0 到 1 之间）";
  } else if (!STRICT_DECIMAL_RE.test(rawThreshold)) {
    errors.threshold = "相似度阈值必须是 0 到 1 之间的有效数字";
  } else {
    threshold = Number(rawThreshold);
    if (!Number.isFinite(threshold) || threshold < 0 || threshold > 1) {
      errors.threshold = "相似度阈值必须是 0 到 1 之间的有效数字";
    }
  }

  const rawDim = input.dimensions.trim();
  let dimensions: number | null = null;
  if (rawDim !== "") {
    if (!STRICT_INT_RE.test(rawDim)) {
      errors.dimensions = `向量维度必须是 ${KNOWLEDGE_DIMENSIONS_MIN} 到 ${KNOWLEDGE_DIMENSIONS_MAX} 之间的正整数（留空表示模型默认）`;
    } else {
      const parsedDim = Number(rawDim);
      if (
        !Number.isInteger(parsedDim) ||
        parsedDim < KNOWLEDGE_DIMENSIONS_MIN ||
        parsedDim > KNOWLEDGE_DIMENSIONS_MAX
      ) {
        errors.dimensions = `向量维度必须是 ${KNOWLEDGE_DIMENSIONS_MIN} 到 ${KNOWLEDGE_DIMENSIONS_MAX} 之间的正整数（留空表示模型默认）`;
      } else {
        dimensions = parsedDim;
      }
    }
  }

  const firstError = errors.name ?? errors.topK ?? errors.threshold ?? errors.dimensions;
  if (firstError) {
    return { ok: false, firstError, errors };
  }
  return {
    ok: true,
    values: { name, topK, threshold, dimensions },
    errors: {},
  };
}

/** 校验记忆文件名（禁止空名、超长、路径穿越、分隔符、盘符、前导点与控制字符，对齐 Rust `validate_memory_file_name`）。 */
export function validateMemoryFileName(raw: string): string | null {
  const trimmed = raw.trim();
  if (!trimmed) {
    return "请填写记忆文件名";
  }
  if (Array.from(trimmed).length > MEMORY_FILE_NAME_MAX_CHARS) {
    return `记忆文件名长度不能超过 ${MEMORY_FILE_NAME_MAX_CHARS} 个字符`;
  }
  if (CONTROL_CHAR_RE.test(trimmed)) {
    return "记忆文件名不能包含控制字符";
  }
  if (
    trimmed === "." ||
    trimmed === ".." ||
    trimmed.includes("..") ||
    trimmed.includes("/") ||
    trimmed.includes("\\") ||
    trimmed.includes(":")
  ) {
    return "记忆文件名非法：不能包含路径分隔符（/、\\）、盘符（:）或上级路径（..）";
  }
  if (trimmed.startsWith(".")) {
    return "记忆文件名不能以点号（.）开头";
  }
  return null;
}

/** 校验 Linux 容器当前目录下新建的单个文件或文件夹名（对齐 Rust `validate_container_entry_name`）。 */
export function validateContainerEntryName(
  raw: string,
  kind: "file" | "dir" = "file",
): string | null {
  const label = kind === "dir" ? "文件夹名" : "文件名";
  const trimmed = raw.trim();
  if (!trimmed) {
    return `请填写${label}`;
  }
  if (Array.from(trimmed).length > 255) {
    return `${label}长度不能超过 255 个字符`;
  }
  if (CONTROL_CHAR_RE.test(trimmed)) {
    return `${label}不能包含控制字符`;
  }
  if (
    trimmed === "." ||
    trimmed === ".." ||
    trimmed.includes("/") ||
    trimmed.includes("\\") ||
    trimmed.includes(":")
  ) {
    return `${label}非法：仅支持当前目录下的单个名称，不能包含 /、\\、: 或 ..`;
  }
  return null;
}

function validateCronField(raw: string, min: number, max: number): string | null {
  const segments = raw.split(",");
  let count = 0;
  for (const segment of segments) {
    const seg = segment.trim();
    if (!seg) {
      return `Cron 字段为空：${raw}`;
    }
    const slashParts = seg.split("/");
    if (slashParts.length > 2) {
      return `非法 Cron 步长：${seg}`;
    }
    const rangePart = slashParts[0];
    const hasStep = slashParts.length === 2;
    if (hasStep) {
      const stepStr = slashParts[1];
      if (!/^\d+$/.test(stepStr) || Number(stepStr) <= 0) {
        return `非法 Cron 步长：${seg}`;
      }
    }
    let start: number;
    let end: number;
    if (rangePart === "*") {
      start = min;
      end = max;
    } else if (rangePart.includes("-")) {
      const dashParts = rangePart.split("-");
      if (dashParts.length !== 2 || !/^\d+$/.test(dashParts[0]) || !/^\d+$/.test(dashParts[1])) {
        return `非法 Cron 范围值：${seg}`;
      }
      start = Number(dashParts[0]);
      end = Number(dashParts[1]);
    } else {
      if (!/^\d+$/.test(rangePart)) {
        return `非法 Cron 数值：${seg}`;
      }
      const val = Number(rangePart);
      start = val;
      end = hasStep ? max : val;
    }
    if (start < min || end > max || start > end) {
      return `Cron 值越界 [${min}..${max}]：${seg}`;
    }
    count += 1;
  }
  return count > 0 ? null : `Cron 字段为空：${raw}`;
}

/** 校验 5 段 Unix Cron 表达式（分 时 日 月 周，与 Rust `CronExpr::parse` 1:1 对齐）。 */
export function validateCronExpression(raw: string): string | null {
  const trimmed = raw.trim();
  if (!trimmed) {
    return "请填写 5 段 Cron 表达式（分 时 日 月 周）";
  }
  const parts = trimmed.split(/\s+/);
  if (parts.length !== 5) {
    return `Cron 表达式必须是 5 段（分 时 日 月 周）：${trimmed}`;
  }
  const bounds: readonly [number, number][] = [
    [0, 59],
    [0, 23],
    [1, 31],
    [1, 12],
    [0, 7],
  ];
  for (let i = 0; i < 5; i++) {
    const err = validateCronField(parts[i], bounds[i][0], bounds[i][1]);
    if (err) return err;
  }
  return null;
}
