import type { ServerEventEnvelope } from "./types";

const DEV_PROXY_PREFIX = "/__mio_proxy";

function isTauriRuntime(): boolean {
  return typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;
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
      isTauriRuntime() ||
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
    if (status === 401 && !isTauriRuntime() && isSameOriginUrl(url)) {
      unauthorizedListener?.();
    }
  }

  private async throwHttpError(url: string, resp: Response): Promise<never> {
    this.notifyIfUnauthorized(url, resp.status);
    const text = await resp.text().catch(() => "");
    if (resp.status === 202) {
      try {
        const parsed = JSON.parse(text) as { code?: string; message?: string };
        if (parsed?.code === "VOICE_UNCONFIRMED") {
          throw new Error(
            parsed.message || "复刻结果尚未确认，请先点击「获取云端音色」核对是否已生成",
          );
        }
        if (parsed?.message) throw new Error(parsed.message);
      } catch (err) {
        if (err instanceof Error && !err.message.includes("JSON")) throw err;
      }
    }
    throw new Error(`HTTP ${resp.status}: ${text || resp.statusText}`);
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

  /** 对旧版/最小服务端返回 404/501 的可选域接口做可控降级，不打断界面渲染。 */
  async getOptionalJson<T>(path: string, fallback: T): Promise<T> {
    try {
      return await this.requestJson<T>("GET", path);
    } catch {
      return fallback;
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

    (async () => {
      while (!controller.signal.aborted) {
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

          const reader = resp.body.getReader();
          const decoder = new TextDecoder();
          let buffer = "";

          while (true) {
            const { done, value } = await reader.read();
            if (done) break;
            buffer += decoder.decode(value, { stream: true });
            const frames = buffer.split(/\r?\n\r?\n/);
            buffer = frames.pop() ?? "";
            for (const frame of frames) {
              const lines = frame.split(/\r?\n/);
              const idLine = lines.find((line) => line.startsWith("id:"));
              const dataLines = lines
                .filter((line) => line.startsWith("data:"))
                .map((line) => line.slice(5).trim());
              if (dataLines.length === 0) continue;
              try {
                const env = JSON.parse(dataLines.join("\n")) as ServerEventEnvelope;
                const isHeartbeat = env.event?.type === "heartbeat";
                // 心跳帧（seq=0 且不带 id:）严禁覆写 lastSeq，避免每 15s 清零 Last-Event-ID 破坏断线续传；
                // 非心跳事件（含服务端重启后的 Invalidate(all)）按服务端 id:/seq 同步水位。
                if (!isHeartbeat) {
                  if (idLine) {
                    const parsedId = Number(idLine.slice(3).trim());
                    if (Number.isFinite(parsedId) && parsedId >= 0) {
                      lastSeq = parsedId;
                    }
                  } else if (typeof env.seq === "number" && env.seq >= 0) {
                    lastSeq = env.seq;
                  }
                }
                onEvent(env);
              } catch {
                // 忽略非 JSON 心跳或注释帧
              }
            }
          }
        } catch (err) {
          if (controller.signal.aborted) return;
          onError(err instanceof Error ? err : new Error(String(err)));
        }

        if (!controller.signal.aborted) {
          await new Promise((r) => setTimeout(r, 2500));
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

    (async () => {
      while (!controller.signal.aborted) {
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

          const reader = resp.body.getReader();
          const decoder = new TextDecoder();
          let buffer = "";

          while (true) {
            const { done, value } = await reader.read();
            if (done) break;
            buffer += decoder.decode(value, { stream: true });
            const frames = buffer.split(/\r?\n\r?\n/);
            buffer = frames.pop() ?? "";
            for (const frame of frames) {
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
          }
        } catch (err) {
          if (controller.signal.aborted) return;
          onError(err instanceof Error ? err : new Error(String(err)));
        }

        if (!controller.signal.aborted) {
          await new Promise((r) => setTimeout(r, 2000));
        }
      }
    })();

    return () => controller.abort();
  }
}
