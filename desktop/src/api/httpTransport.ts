import { getShellCapabilities } from "./capabilities";
import {
  extractApiErrorMessage,
  MioApiError,
  parseApiErrorPayload,
  type MioApiErrorMeta,
} from "./httpErrorParser";
import type { ServerEventEnvelope } from "./types";

export { extractApiErrorMessage, MioApiError, type MioApiErrorMeta };

const DEV_PROXY_PREFIX = "/__mio_proxy";
const MAX_SSE_BUFFER_CHARS = 8 * 1024 * 1024;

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
