import { getShellCapabilities } from "./capabilities";
import type * as Generated from "./generated/mioModel.generated";
import type { ServerEventEnvelope } from "./types";

const DEV_PROXY_PREFIX = "/__mio_proxy";
const MAX_SSE_BUFFER_CHARS = 8 * 1024 * 1024;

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

type ParsedApiErrorPayload = Pick<Generated.ApiError, "message"> &
  Partial<Pick<Generated.ApiError, "code" | "retryable">>;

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

function parseApiErrorPayload(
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

type UnauthorizedListener = () => void;
let unauthorizedListener: UnauthorizedListener | null = null;

/** 注册同源 Web 会话 401 失效监听（由 `AuthLockGate` 挂载，触发后立即锁屏清空内存态）。 */
export function setTransportUnauthorizedListener(listener: UnauthorizedListener | null) {
  unauthorizedListener = listener;
}

function isSameOriginUrl(url: string): boolean {
  if (typeof window === "undefined") return false;
  try {
    return new URL(url, window.location.origin).origin === window.location.origin;
  } catch {
    return false;
  }
}

/**
 * 桌面端唯一底层网络收发传输层（Single Transport）。
 * 铁律：全站除本文件外，严禁任何页面、Store 或组件直接调用 `fetch()`。
 */
export class HttpTransport {
  readonly baseUrl: string;
  private readonly token: string;

  constructor(baseUrl: string, token: string) {
    this.baseUrl = baseUrl.trim().replace(/\/+$/, "");
    this.token = token.trim();
  }

  private shouldUseDevProxy(): boolean {
    if (
      !import.meta.env?.DEV ||
      import.meta.env?.MODE === "test" ||
      getShellCapabilities().isTauri ||
      typeof window === "undefined"
    ) {
      return false;
    }
    try {
      return new URL(this.baseUrl).origin !== window.location.origin;
    } catch {
      return false;
    }
  }

  private resolveUrl(path: string): string {
    return this.shouldUseDevProxy()
      ? `${DEV_PROXY_PREFIX}/api/v1${path}`
      : `${this.baseUrl}/api/v1${path}`;
  }

  private headers(withAuth = true, contentType?: string, accept = "application/json"): Record<string, string> {
    const out: Record<string, string> = { Accept: accept };
    if (contentType) out["Content-Type"] = contentType;
    if (withAuth && this.token) out.Authorization = `Bearer ${this.token}`;
    if (this.shouldUseDevProxy()) out["X-Mio-Target"] = this.baseUrl;
    return out;
  }

  private notifyIfUnauthorized(url: string, status: number) {
    if (status === 401 && !getShellCapabilities().isTauri && isSameOriginUrl(url)) {
      unauthorizedListener?.();
    }
  }

  private async throwHttpError(url: string, resp: Response): Promise<never> {
    this.notifyIfUnauthorized(url, resp.status);
    const text = await resp.text().catch(() => "");
    const parsed = parseApiErrorPayload(resp.status, resp.statusText, text);
    throw new MioApiError(parsed.message, {
      status: resp.status,
      code: parsed.code,
      retryable: parsed.retryable,
    });
  }

  async requestJson<T>(
    method: string,
    path: string,
    body?: unknown,
    withAuth = true,
  ): Promise<T> {
    const url = this.resolveUrl(path);
    const resp = await fetch(url, {
      method,
      credentials: "same-origin",
      headers: this.headers(withAuth, body !== undefined ? "application/json" : undefined),
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp);
    return (await resp.json()) as T;
  }

  /** 对旧版/最小服务端返回 404/501 的可选域接口做可控降级，其余故障（500/401/403/网络超时等）必须透传。 */
  async getOptionalJson<T>(path: string, fallback: T): Promise<T> {
    try {
      return await this.requestJson<T>("GET", path);
    } catch (err) {
      if (err instanceof MioApiError && (err.status === 404 || err.status === 501)) {
        return fallback;
      }
      throw err;
    }
  }

  async postBinaryJson<T>(path: string, data: Blob | ArrayBuffer): Promise<T> {
    const url = this.resolveUrl(path);
    const resp = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      headers: this.headers(true, "application/octet-stream"),
      body: data,
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp);
    return (await resp.json()) as T;
  }

  async postDownloadBlob(path: string): Promise<Blob> {
    const url = this.resolveUrl(path);
    const resp = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      headers: this.headers(true, undefined, "*/*"),
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp);
    return await resp.blob();
  }

  async getBlob(path: string): Promise<Blob> {
    const url = this.resolveUrl(path);
    const resp = await fetch(url, {
      method: "GET",
      credentials: "same-origin",
      headers: this.headers(true, undefined, "*/*"),
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp);
    return await resp.blob();
  }

  async postJsonBlob(path: string, body: unknown): Promise<Blob> {
    const url = this.resolveUrl(path);
    const resp = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      headers: this.headers(true, "application/json", "*/*"),
      body: JSON.stringify(body),
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp);
    return await resp.blob();
  }

  async postJsonStream(
    path: string,
    body: unknown,
    signal?: AbortSignal,
  ): Promise<ReadableStream<Uint8Array> | null> {
    const url = this.resolveUrl(path);
    const resp = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      headers: this.headers(true, "application/json", "*/*"),
      body: JSON.stringify(body),
      signal,
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp);
    return resp.body;
  }

  subscribeSse(
    path: string,
    onEvent: (env: ServerEventEnvelope) => void,
    onError: (err: Error) => void,
  ): () => void {
    const controller = new AbortController();
    let lastSeq = 0;
    let backoffMs = 500;
    let hadConnectedOnce = false;

    (async () => {
      while (!controller.signal.aborted) {
        let reader: ReadableStreamDefaultReader<Uint8Array> | null = null;
        try {
          const headers = this.headers(true, undefined, "text/event-stream");
          if (lastSeq > 0) headers["Last-Event-ID"] = String(lastSeq);

          const url = this.resolveUrl(path);
          const resp = await fetch(url, {
            method: "GET",
            credentials: "same-origin",
            headers,
            signal: controller.signal,
          });
          if (!resp.ok || !resp.body) {
            this.notifyIfUnauthorized(url, resp.status);
            throw new Error(`SSE HTTP ${resp.status}`);
          }

          backoffMs = 500;
          if (hadConnectedOnce && lastSeq === 0) {
            // 断线前尚未收到有效 seq（如仅收到心跳）→ 重连补发一次全量对账，与 Android ServerEventStream 对齐。
            try {
              onEvent({ seq: 0, timestampMs: Date.now(), event: { type: "invalidate", scope: "all" } });
            } catch (err) {
              console.error("[SSE] 重连对账回调异常:", err);
            }
          }
          hadConnectedOnce = true;
          reader = resp.body.getReader();
          const decoder = new TextDecoder();
          let buffer = "";

          while (!controller.signal.aborted) {
            const { done, value } = await reader.read();
            if (done) {
              buffer += decoder.decode();
              break;
            }
            buffer += decoder.decode(value, { stream: true });
            if (buffer.length > MAX_SSE_BUFFER_CHARS) {
              throw new Error("SSE 事件流帧体积超过安全上限");
            }
            const frames = buffer.split(/\r?\n\r?\n/);
            buffer = frames.pop() ?? "";
            for (const frame of frames) {
              if (controller.signal.aborted) break;
              const nextSeq = dispatchSseFrame(frame, lastSeq, onEvent);
              if (nextSeq !== null) lastSeq = nextSeq;
            }
          }
          if (!controller.signal.aborted && buffer.trim().length > 0) {
            const nextSeq = dispatchSseFrame(buffer, lastSeq, onEvent);
            if (nextSeq !== null) lastSeq = nextSeq;
          }
        } catch (err) {
          if (controller.signal.aborted) return;
          onError(err instanceof Error ? err : new Error(String(err)));
        } finally {
          if (reader) {
            void reader.cancel().catch(() => {});
          }
        }

        if (!controller.signal.aborted) {
          await sleepAbortable(backoffMs, controller.signal);
          backoffMs = Math.min(backoffMs * 2, 8000);
        }
      }
    })();

    return () => controller.abort();
  }

  /**
   * 命名事件 SSE 订阅（用于 `/api/v1/flow/stream` 等按 `event:` 区分帧类型的外挂示波器通道）：
   * 完整解析 `event:`、`id:` 与多行 `data:`，断开时立即中止底层连接，确保服务端订阅计数归零。
   */
  subscribeNamedSse(
    path: string,
    onFrame: (eventName: string, data: string, id?: string) => void,
    onError: (err: Error) => void,
  ): () => void {
    const controller = new AbortController();
    let backoffMs = 500;

    (async () => {
      while (!controller.signal.aborted) {
        let reader: ReadableStreamDefaultReader<Uint8Array> | null = null;
        try {
          const url = this.resolveUrl(path);
          const resp = await fetch(url, {
            method: "GET",
            credentials: "same-origin",
            headers: this.headers(true, undefined, "text/event-stream"),
            signal: controller.signal,
          });
          if (!resp.ok || !resp.body) {
            this.notifyIfUnauthorized(url, resp.status);
            throw new Error(`Flow SSE HTTP ${resp.status}`);
          }

          backoffMs = 500;
          reader = resp.body.getReader();
          const decoder = new TextDecoder();
          let buffer = "";

          while (!controller.signal.aborted) {
            const { done, value } = await reader.read();
            if (done) {
              buffer += decoder.decode();
              break;
            }
            buffer += decoder.decode(value, { stream: true });
            if (buffer.length > MAX_SSE_BUFFER_CHARS) {
              throw new Error("SSE 事件流帧体积超过安全上限");
            }
            const frames = buffer.split(/\r?\n\r?\n/);
            buffer = frames.pop() ?? "";
            for (const frame of frames) {
              if (controller.signal.aborted) break;
              dispatchNamedSseFrame(frame, onFrame);
            }
          }
          if (!controller.signal.aborted && buffer.trim().length > 0) {
            dispatchNamedSseFrame(buffer, onFrame);
          }
        } catch (err) {
          if (controller.signal.aborted) return;
          onError(err instanceof Error ? err : new Error(String(err)));
        } finally {
          if (reader) {
            void reader.cancel().catch(() => {});
          }
        }

        if (!controller.signal.aborted) {
          await sleepAbortable(backoffMs, controller.signal);
          backoffMs = Math.min(backoffMs * 2, 8000);
        }
      }
    })();

    return () => controller.abort();
  }
}

function sleepAbortable(ms: number, signal: AbortSignal): Promise<void> {
  if (signal.aborted) return Promise.resolve();
  return new Promise((resolve) => {
    const onAbort = () => {
      clearTimeout(timer);
      resolve();
    };
    const timer = setTimeout(() => {
      signal.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    signal.addEventListener("abort", onAbort, { once: true });
  });
}

function dispatchNamedSseFrame(
  frame: string,
  onFrame: (eventName: string, data: string, id?: string) => void,
) {
  let eventName = "";
  let eventId: string | undefined;
  const dataLines: string[] = [];
  for (const rawLine of frame.split(/\r?\n/)) {
    if (rawLine.startsWith("event:")) {
      eventName = rawLine.slice(6).trim();
    } else if (rawLine.startsWith("id:")) {
      eventId = rawLine.slice(3).trim();
    } else if (rawLine.startsWith("data:")) {
      dataLines.push(rawLine.slice(5).trimStart());
    }
  }
  if (dataLines.length > 0) {
    onFrame(eventName, dataLines.join("\n"), eventId);
  }
}

function dispatchSseFrame(
  frame: string,
  lastSeq: number,
  onEvent: (env: ServerEventEnvelope) => void,
): number | null {
  const lines = frame.split(/\r?\n/);
  const idLine = lines.find((line) => line.startsWith("id:"));
  const dataLines = lines
    .filter((line) => line.startsWith("data:"))
    .map((line) => line.slice(5).trim());
  if (dataLines.length === 0) return null;
  let env: ServerEventEnvelope;
  try {
    env = JSON.parse(dataLines.join("\n")) as ServerEventEnvelope;
  } catch {
    // 忽略非 JSON 心跳或注释帧
    return null;
  }
  let nextSeq: number | null = null;
  // 心跳帧（seq=0 且不带 id:）严禁覆写 lastSeq，避免每 15s 清零 Last-Event-ID 破坏断线续传；
  // 非心跳事件（含服务端重启后的 Invalidate(all)）按服务端 id:/seq 同步水位。
  if (env.event?.type !== "heartbeat") {
    if (idLine) {
      const parsedId = Number(idLine.slice(3).trim());
      if (Number.isFinite(parsedId) && parsedId >= 0) nextSeq = parsedId;
    } else if (typeof env.seq === "number" && env.seq >= 0) {
      nextSeq = env.seq;
    }
  }
  try {
    onEvent(env);
  } catch (err) {
    console.error("[SSE] 事件回调执行异常:", err);
  }
  return nextSeq ?? lastSeq;
}
