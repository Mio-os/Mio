import type {
  Assistant,
  ChatSession,
  HealthResponse,
  ModelInfo,
  Provider,
  ServerEventEnvelope,
  ServerInfoResponse,
} from "./types";

export class MioApiClient {
  private readonly baseUrl: string;
  private readonly token: string;

  constructor(baseUrl: string, token: string) {
    this.baseUrl = baseUrl.trim().replace(/\/+$/, "");
    this.token = token.trim();
  }

  private headers(withAuth = true): HeadersInit {
    const out: Record<string, string> = {
      Accept: "application/json",
    };
    if (withAuth && this.token) {
      out.Authorization = `Bearer ${this.token}`;
    }
    return out;
  }

  private async getJson<T>(path: string, withAuth = true): Promise<T> {
    const resp = await fetch(`${this.baseUrl}/api/v1${path}`, {
      method: "GET",
      headers: this.headers(withAuth),
    });
    if (!resp.ok) {
      const text = await resp.text().catch(() => "");
      throw new Error(`HTTP ${resp.status}: ${text || resp.statusText}`);
    }
    return (await resp.json()) as T;
  }

  health(): Promise<HealthResponse> {
    return this.getJson<HealthResponse>("/health", false);
  }

  info(): Promise<ServerInfoResponse> {
    return this.getJson<ServerInfoResponse>("/info", true);
  }

  listAssistants(): Promise<Assistant[]> {
    return this.getJson<Assistant[]>("/assistants", true);
  }

  listSessions(assistantId?: string): Promise<ChatSession[]> {
    const query = assistantId ? `?assistantId=${encodeURIComponent(assistantId)}` : "";
    return this.getJson<ChatSession[]>(`/sessions${query}`, true);
  }

  listProviders(): Promise<Provider[]> {
    return this.getJson<Provider[]>("/providers", true);
  }

  listModels(): Promise<ModelInfo[]> {
    return this.getJson<ModelInfo[]>("/models", true);
  }

  /**
   * 订阅 /api/v1/events 单条 SSE 长连接（支持 Bearer Token 认证头）。
   */
  subscribeEvents(
    onEvent: (env: ServerEventEnvelope) => void,
    onError: (err: Error) => void,
  ): () => void {
    const controller = new AbortController();

    (async () => {
      try {
        const resp = await fetch(`${this.baseUrl}/api/v1/events`, {
          method: "GET",
          headers: {
            Accept: "text/event-stream",
            ...(this.token ? { Authorization: `Bearer ${this.token}` } : {}),
          },
          signal: controller.signal,
        });
        if (!resp.ok || !resp.body) {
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
            const dataLines = frame
              .split(/\r?\n/)
              .filter((line) => line.startsWith("data:"))
              .map((line) => line.slice(5).trim());
            if (dataLines.length === 0) continue;
            const raw = dataLines.join("\n");
            try {
              onEvent(JSON.parse(raw) as ServerEventEnvelope);
            } catch {
              // 忽略非 JSON 注释帧
            }
          }
        }
      } catch (err) {
        if (!controller.signal.aborted) {
          onError(err instanceof Error ? err : new Error(String(err)));
        }
      }
    })();

    return () => controller.abort();
  }
}
