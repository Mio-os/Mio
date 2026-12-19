import type * as Generated from "./generated/mioModel.generated";

export interface MioApiErrorMeta {
  status: number;
  code?: string;
  retryable?: boolean;
}

/**
 * 桌面端统一 HTTP 接口错误类：
 * - `message` 永远是面向用户的人类可读文本（严禁裸露原始 `HTTP 400: {"code":...}` JSON 或 HTML）；
 * - `status` / `code` / `retryable` 保留结构化元数据供业务层精确分支处理。
 */
export class MioApiError extends Error {
  readonly status: number;
  readonly code?: string;
  readonly retryable?: boolean;

  constructor(message: string, meta: MioApiErrorMeta) {
    super(message);
    this.name = "MioApiError";
    this.status = meta.status;
    this.code = meta.code;
    this.retryable = meta.retryable;
  }
}

export type ParsedApiErrorPayload = Pick<Generated.ApiError, "message"> &
  Partial<Pick<Generated.ApiError, "code" | "retryable">>;

function nonEmptyString(value: unknown): string | undefined {
  if (typeof value !== "string") return undefined;
  const trimmed = value.trim();
  return trimmed.length > 0 ? trimmed : undefined;
}

function fallbackHttpErrorMessage(status: number, statusText: string): string {
  switch (status) {
    case 400:
      return "请求参数无效，请检查后重试";
    case 401:
      return "认证已失效，请重新登录";
    case 403:
      return "没有权限执行此操作";
    case 404:
      return "请求的资源不存在";
    case 408:
      return "请求超时，请稍后重试";
    case 413:
      return "提交内容过大";
    case 429:
      return "请求过于频繁，请稍后重试";
    default:
      if (status >= 500 && status <= 599) {
        return `服务暂时不可用（${status}），请稍后重试`;
      }
      return statusText.trim()
        ? `请求失败（${status} ${statusText.trim()}）`
        : `请求失败（${status}）`;
  }
}

function looksLikeMarkup(text: string): boolean {
  return (
    /^<!doctype\s+html/i.test(text) ||
    /^<\?xml(?:[\s?>]|$)/i.test(text) ||
    /^<(?:html|head|body|div|p|h1|title)(?:[\s>/]|$)/i.test(text)
  );
}

function looksLikeTruncatedJson(text: string): boolean {
  if (text.startsWith("{")) {
    const inner = text.slice(1).trimStart();
    return inner === "" || inner.startsWith('"') || inner.startsWith("}");
  }
  if (text.startsWith("[")) {
    const inner = text.slice(1).trimStart();
    if (inner.startsWith("{")) {
      const objInner = inner.slice(1).trimStart();
      return objInner === "" || objInner.startsWith('"') || objInner.startsWith("}");
    }
    return inner === "" || inner.startsWith("]");
  }
  return false;
}

function parseFallbackErrorPayload(
  status: number,
  statusText: string,
  trimmed: string,
): ParsedApiErrorPayload {
  if (!trimmed || looksLikeMarkup(trimmed) || looksLikeTruncatedJson(trimmed)) {
    return { message: fallbackHttpErrorMessage(status, statusText) };
  }
  const singleLine = trimmed
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean)
    .join(" ");
  if (!singleLine) {
    return { message: fallbackHttpErrorMessage(status, statusText) };
  }
  return {
    message: singleLine.length > 240 ? `${singleLine.slice(0, 240)}…` : singleLine,
  };
}

function extractFromErrorObject(
  obj: Record<string, unknown>,
  status: number,
  statusText: string,
): ParsedApiErrorPayload {
  const nestedErr =
    obj.error && typeof obj.error === "object" && !Array.isArray(obj.error)
      ? (obj.error as Record<string, unknown>)
      : undefined;
  const code = nonEmptyString(obj.code) ?? nonEmptyString(nestedErr?.code);
  const retryable = typeof obj.retryable === "boolean" ? obj.retryable : undefined;
  if (status === 202 && code === "VOICE_UNCONFIRMED") {
    return {
      message:
        nonEmptyString(obj.message) ??
        "复刻结果尚未确认，请先点击「获取云端音色」核对是否已生成",
      code,
      retryable,
    };
  }
  const firstDetail =
    Array.isArray(obj.detail) &&
    obj.detail[0] &&
    typeof obj.detail[0] === "object" &&
    !Array.isArray(obj.detail[0])
      ? (obj.detail[0] as Record<string, unknown>)
      : undefined;
  const candidates = [
    nonEmptyString(nestedErr?.message),
    nonEmptyString(nestedErr?.detail),
    nonEmptyString(nestedErr?.msg),
    nonEmptyString(nestedErr?.error_description),
    nonEmptyString(obj.message),
    nonEmptyString(obj.detail),
    nonEmptyString(firstDetail?.msg),
    nonEmptyString(obj.error_description),
    nonEmptyString(obj.error_msg),
    nonEmptyString(obj.msg),
    nonEmptyString(obj.error),
  ];
  const extracted = candidates.find(
    (item) => item !== undefined && !looksLikeMarkup(item) && !looksLikeTruncatedJson(item),
  );
  return {
    message: extracted ?? fallbackHttpErrorMessage(status, statusText),
    code,
    retryable,
  };
}

export function parseApiErrorPayload(
  status: number,
  statusText: string,
  rawText: string,
): ParsedApiErrorPayload {
  const trimmed = rawText.trim();
  if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
    try {
      const parsed = JSON.parse(trimmed) as unknown;
      if (parsed && typeof parsed === "object") {
        if (Array.isArray(parsed)) {
          const first = parsed[0];
          if (first && typeof first === "object" && !Array.isArray(first)) {
            return extractFromErrorObject(first as Record<string, unknown>, status, statusText);
          }
          return { message: fallbackHttpErrorMessage(status, statusText) };
        }
        return extractFromErrorObject(parsed as Record<string, unknown>, status, statusText);
      }
      return { message: fallbackHttpErrorMessage(status, statusText) };
    } catch {
      return parseFallbackErrorPayload(status, statusText, trimmed);
    }
  }
  return parseFallbackErrorPayload(status, statusText, trimmed);
}

/** 纯函数：从 HTTP 非 2xx / 202 响应体提取人类可读错误文案（绝不裸露原始 JSON 或 HTML）。 */
export function extractApiErrorMessage(
  status: number,
  statusText: string,
  rawText: string,
): string {
  return parseApiErrorPayload(status, statusText, rawText).message;
}
