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
/** 对齐 Android OkHttp sseClient 45s 空闲读超时（服务端 15s 心跳，超 45s 无字节视为半开死连接触发重连）。 */
const DEFAULT_SSE_IDLE_TIMEOUT_MS = 45_000;

function drainSseFrames(
  buffer: string,
  scanFrom: number,
  aborted: () => boolean,
  onFrame: (frame: string) => void,
): { remainder: string; nextScanFrom: number } {
  // 每次调用使用独立局部 /g 正则实例，杜绝模块级可变 lastIndex 在同步 onFrame 重入时互相污染。
  const frameSepRe = /\r?\n\r?\n/g;
  frameSepRe.lastIndex = Math.max(0, scanFrom - 3);
  let frameStart = 0;
  let match: RegExpExecArray | null;
  while ((match = frameSepRe.exec(buffer)) !== null) {
    if (aborted()) break;
    onFrame(buffer.slice(frameStart, match.index));
    frameStart = match.index + match[0].length;
  }
  if (frameStart > 0) {
    const remainder = buffer.slice(frameStart);
    return { remainder, nextScanFrom: remainder.length };
  }
  return { remainder: buffer, nextScanFrom: buffer.length };
}

type UnauthorizedListener = () => void;
let unauthorizedListener: UnauthorizedListener | null = null;
let sessionEpochProvider: (() => number) | null = null;

/** 注册同源 Web 会话 401 失效监听（可选提供会话代次，避免旧会话迟到 401 误踢新登录会话）。 */
export function setTransportUnauthorizedListener(
  listener: UnauthorizedListener | null,
  getSessionEpoch?: () => number,
) {
  unauthorizedListener = listener;
  sessionEpochProvider = listener && getSessionEpoch ? getSessionEpoch : null;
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
  private readonly sseIdleTimeoutMs: number;

  constructor(baseUrl: string, token: string, opts?: { sseIdleTimeoutMs?: number }) {
    this.baseUrl = baseUrl.trim().replace(/\/+$/, "");
    this.token = token.trim();
    this.sseIdleTimeoutMs =
      opts?.sseIdleTimeoutMs && opts.sseIdleTimeoutMs > 0
        ? opts.sseIdleTimeoutMs
        : DEFAULT_SSE_IDLE_TIMEOUT_MS;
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

  private notifyIfUnauthorized(_url: string, status: number, reqEpoch?: number) {
    if (
      status === 401 &&
      !getShellCapabilities().isTauri &&
      !this.shouldUseDevProxy() &&
      isSameOriginUrl(this.baseUrl) &&
      (reqEpoch === undefined || sessionEpochProvider?.() === reqEpoch)
    ) {
      unauthorizedListener?.();
    }
  }

  private async throwHttpError(url: string, resp: Response, reqEpoch?: number): Promise<never> {
    this.notifyIfUnauthorized(url, resp.status, reqEpoch);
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
    const reqEpoch = sessionEpochProvider?.();
    const resp = await fetch(url, {
      method,
      credentials: "same-origin",
      headers: this.headers(withAuth, body !== undefined ? "application/json" : undefined),
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp, reqEpoch);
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
    const reqEpoch = sessionEpochProvider?.();
    const resp = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      headers: this.headers(true, "application/octet-stream"),
      body: data,
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp, reqEpoch);
    return (await resp.json()) as T;
  }

  async postDownloadBlob(path: string): Promise<Blob> {
    const url = this.resolveUrl(path);
    const reqEpoch = sessionEpochProvider?.();
    const resp = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      headers: this.headers(true, undefined, "*/*"),
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp, reqEpoch);
    return await resp.blob();
  }

  async getBlob(path: string): Promise<Blob> {
    const url = this.resolveUrl(path);
    const reqEpoch = sessionEpochProvider?.();
    const resp = await fetch(url, {
      method: "GET",
      credentials: "same-origin",
      headers: this.headers(true, undefined, "*/*"),
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp, reqEpoch);
    return await resp.blob();
  }

  async postJsonBlob(path: string, body: unknown): Promise<Blob> {
    const url = this.resolveUrl(path);
    const reqEpoch = sessionEpochProvider?.();
    const resp = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      headers: this.headers(true, "application/json", "*/*"),
      body: JSON.stringify(body),
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp, reqEpoch);
    return await resp.blob();
  }

  async postJsonStream(
    path: string,
    body: unknown,
    signal?: AbortSignal,
  ): Promise<ReadableStream<Uint8Array> | null> {
    const url = this.resolveUrl(path);
    const reqEpoch = sessionEpochProvider?.();
    const resp = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      headers: this.headers(true, "application/json", "*/*"),
      body: JSON.stringify(body),
      signal,
    });
    if (!resp.ok || resp.status === 202) await this.throwHttpError(url, resp, reqEpoch);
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
        const resumeState: SseResumeState = {
          lastSeq,
          pendingResume: hadConnectedOnce && lastSeq > 0 ? lastSeq : null,
        };
        try {
          const headers = this.headers(true, undefined, "text/event-stream");
          if (resumeState.pendingResume !== null) {
            headers["Last-Event-ID"] = String(resumeState.pendingResume);
          }

          const url = this.resolveUrl(path);
          const reqEpoch = sessionEpochProvider?.();
          const resp = await fetch(url, {
            method: "GET",
            credentials: "same-origin",
            headers,
            signal: controller.signal,
          });
          if (!resp.ok || !resp.body) {
            this.notifyIfUnauthorized(url, resp.status, reqEpoch);
            throw new Error(`SSE HTTP ${resp.status}`);
          }

          backoffMs = 500;
          if (hadConnectedOnce && resumeState.pendingResume === null) {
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
          let scanFrom = 0;

          while (!controller.signal.aborted) {
            const { done, value } = await readChunkWithIdleTimeout(
              reader,
              this.sseIdleTimeoutMs,
              controller.signal,
            );
            if (done) {
              buffer += decoder.decode();
              break;
            }
            buffer += decoder.decode(value, { stream: true });
            if (buffer.length > MAX_SSE_BUFFER_CHARS) {
              throw new Error("SSE 事件流帧体积超过安全上限");
            }
            const drained = drainSseFrames(
              buffer,
              scanFrom,
              () => controller.signal.aborted,
              (frame) => dispatchSseFrame(frame, resumeState, onEvent),
            );
            buffer = drained.remainder;
            scanFrom = drained.nextScanFrom;
          }
          if (!controller.signal.aborted && buffer.trim().length > 0) {
            dispatchSseFrame(buffer, resumeState, onEvent);
          }
        } catch (err) {
          if (controller.signal.aborted) return;
          onError(err instanceof Error ? err : new Error(String(err)));
        } finally {
          lastSeq = resumeState.lastSeq;
          if (reader) {
            void reader.cancel().catch(() => { /* stream reader teardown */ });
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
          const reqEpoch = sessionEpochProvider?.();
          const resp = await fetch(url, {
            method: "GET",
            credentials: "same-origin",
            headers: this.headers(true, undefined, "text/event-stream"),
            signal: controller.signal,
          });
          if (!resp.ok || !resp.body) {
            this.notifyIfUnauthorized(url, resp.status, reqEpoch);
            throw new Error(`Flow SSE HTTP ${resp.status}`);
          }

          backoffMs = 500;
          reader = resp.body.getReader();
          const decoder = new TextDecoder();
          let buffer = "";
          let scanFrom = 0;

          while (!controller.signal.aborted) {
            const { done, value } = await readChunkWithIdleTimeout(
              reader,
              this.sseIdleTimeoutMs,
              controller.signal,
            );
            if (done) {
              buffer += decoder.decode();
              break;
            }
            buffer += decoder.decode(value, { stream: true });
            if (buffer.length > MAX_SSE_BUFFER_CHARS) {
              throw new Error("SSE 事件流帧体积超过安全上限");
            }
            const drained = drainSseFrames(
              buffer,
              scanFrom,
              () => controller.signal.aborted,
              (frame) => dispatchNamedSseFrame(frame, onFrame),
            );
            buffer = drained.remainder;
            scanFrom = drained.nextScanFrom;
          }
          if (!controller.signal.aborted && buffer.trim().length > 0) {
            dispatchNamedSseFrame(buffer, onFrame);
          }
        } catch (err) {
          if (controller.signal.aborted) return;
          onError(err instanceof Error ? err : new Error(String(err)));
        } finally {
          if (reader) {
            void reader.cancel().catch(() => { /* stream reader teardown */ });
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

interface SseResumeState {
  lastSeq: number;
  pendingResume: number | null;
}

/** 为 SSE 单次 reader.read() 增加空闲超时看门狗，休眠唤醒或 NAT 半开死连接时主动断开重连。 */
function readChunkWithIdleTimeout(
  reader: ReadableStreamDefaultReader<Uint8Array>,
  timeoutMs: number,
  signal: AbortSignal,
): Promise<ReadableStreamReadResult<Uint8Array>> {
  return new Promise((resolve, reject) => {
    let settled = false;
    const finish = (fn: () => void) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      signal.removeEventListener("abort", onAbort);
      fn();
    };
    const onAbort = () => {
      void reader.cancel().catch(() => { /* stream reader teardown */ });
      finish(() => reject(new Error("SSE aborted")));
    };
    const timer = setTimeout(() => {
      void reader.cancel().catch(() => { /* stream reader teardown */ });
      finish(() => reject(new Error("SSE 空闲读超时，准备重连")));
    }, timeoutMs);
    if (signal.aborted) {
      onAbort();
      return;
    }
    signal.addEventListener("abort", onAbort, { once: true });
    reader.read().then(
      (res) => finish(() => resolve(res)),
      (err) => finish(() => reject(err)),
    );
  });
}

function dispatchSseFrame(
  frame: string,
  state: SseResumeState,
  onEvent: (env: ServerEventEnvelope) => void,
): void {
  const lines = frame.split(/\r?\n/);
  const idLine = lines.find((line) => line.startsWith("id:"));
  const dataLines = lines
    .filter((line) => line.startsWith("data:"))
    .map((line) => line.slice(5).trim());
  if (dataLines.length === 0) return;
  let env: ServerEventEnvelope;
  try {
    env = JSON.parse(dataLines.join("\n")) as ServerEventEnvelope;
  } catch {
    // 忽略非 JSON 心跳或注释帧
    return;
  }
  const evType = env.event?.type;
  const isInvalidateAll = evType === "invalidate" && env.event?.scope === "all";
  let frameSeq: number | null = null;
  if (idLine) {
    const parsedId = Number(idLine.slice(3).trim());
    if (Number.isFinite(parsedId) && parsedId >= 0) frameSeq = parsedId;
  } else if (typeof env.seq === "number" && Number.isFinite(env.seq) && env.seq >= 0) {
    frameSeq = env.seq;
  }

  // 与 Android ServerEventStream.dispatchFromNetwork 对齐：
  // - 服务端首帧 heartbeat(resumed=true) 或 invalidate(all) 已接管权威续传；
  // - 若连到重启后序号回卷或跳号的老服务端，先补发一次 invalidate(all) 触发全量快照对账。
  if (state.pendingResume !== null) {
    if (evType === "heartbeat" && Boolean((env.event as { resumed?: unknown }).resumed)) {
      state.pendingResume = null;
    } else if (isInvalidateAll) {
      state.pendingResume = null;
    } else if (frameSeq !== null && frameSeq > 0) {
      if (frameSeq <= state.pendingResume || frameSeq > state.pendingResume + 1) {
        // 对齐 Android ServerEventStream.dispatch(Invalidate(ALL))：先归零水位再让同帧推进至新 frameSeq，防止重启回卷后 lastSeq 永久卡高位。
        state.lastSeq = 0;
        try {
          onEvent({
            seq: 0,
            timestampMs: Date.now(),
            event: { type: "invalidate", scope: "all" },
          });
        } catch (err) {
          console.error("[SSE] 重连补发对账回调异常:", err);
        }
      }
      state.pendingResume = null;
    }
  }

  // 仅 invalidate(all) 可重置 lastSeq（应对服务端重启回卷）；其余非心跳事件严格单调递增，防止 seq=0 回退水位。
  if (isInvalidateAll) {
    state.lastSeq = Math.max(0, frameSeq ?? 0);
  } else if (evType !== "heartbeat" && frameSeq !== null && frameSeq > state.lastSeq) {
    state.lastSeq = frameSeq;
  }

  try {
    onEvent(env);
  } catch (err) {
    console.error("[SSE] 事件回调执行异常:", err);
  }
}
