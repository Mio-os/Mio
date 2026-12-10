import type {
  Assistant,
  ChatSession,
  HealthResponse,
  ModelInfo,
  Provider,
  SendChatRequest,
  SendChatResponse,
  ServerEventEnvelope,
  ServerInfoResponse,
  SessionTimeline,
  Workspace,
} from "./types";

/** 桌面端单总插座接口（真实 HTTP/SSE 与离线预览插座共用同一契约）。 */
export interface MioBackendClient {
  readonly isPreview: boolean;
  health(): Promise<HealthResponse>;
  info(): Promise<ServerInfoResponse>;
  listWorkspaces(): Promise<Workspace[]>;
  createWorkspace(name: string, path: string): Promise<Workspace>;
  renameWorkspace(workspaceId: string, name: string): Promise<void>;
  deleteWorkspace(workspaceId: string): Promise<void>;
  listAssistants(): Promise<Assistant[]>;
  listSessions(): Promise<ChatSession[]>;
  listProviders(): Promise<Provider[]>;
  listModels(): Promise<ModelInfo[]>;
  getTimeline(sessionId: string): Promise<SessionTimeline>;
  createSession(workspaceId?: string, modelId?: string): Promise<ChatSession>;
  renameSession(sessionId: string, title: string): Promise<void>;
  setPinned(sessionId: string, pinned: boolean): Promise<void>;
  deleteSession(sessionId: string): Promise<void>;
  watchSession(sessionId: string): Promise<void>;
  unwatchSession(sessionId: string): Promise<void>;
  sendMessage(req: SendChatRequest): Promise<SendChatResponse>;
  stopSession(sessionId: string): Promise<void>;
  regenerateMessage(sessionId: string, messageId: string, replyId: string): Promise<void>;
  deleteMessage(sessionId: string, messageId: string): Promise<void>;
  selectVersion(sessionId: string, versionId: string): Promise<void>;
  subscribeEvents(
    onEvent: (env: ServerEventEnvelope) => void,
    onError: (err: Error) => void,
  ): () => void;
}

export class HttpMioClient implements MioBackendClient {
  readonly isPreview = false;
  private readonly baseUrl: string;
  private readonly token: string;

  constructor(baseUrl: string, token: string) {
    this.baseUrl = baseUrl.trim().replace(/\/+$/, "");
    this.token = token.trim();
  }

  private headers(withAuth = true, hasBody = false): Record<string, string> {
    const out: Record<string, string> = {
      Accept: "application/json",
    };
    if (hasBody) {
      out["Content-Type"] = "application/json";
    }
    if (withAuth && this.token) {
      out.Authorization = `Bearer ${this.token}`;
    }
    return out;
  }

  private async requestJson<T>(
    method: string,
    path: string,
    body?: unknown,
    withAuth = true,
  ): Promise<T> {
    const resp = await fetch(`${this.baseUrl}/api/v1${path}`, {
      method,
      headers: this.headers(withAuth, body !== undefined),
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
    if (!resp.ok) {
      const text = await resp.text().catch(() => "");
      throw new Error(`HTTP ${resp.status}: ${text || resp.statusText}`);
    }
    return (await resp.json()) as T;
  }

  health(): Promise<HealthResponse> {
    return this.requestJson("GET", "/health", undefined, false);
  }

  info(): Promise<ServerInfoResponse> {
    return this.requestJson("GET", "/info");
  }

  async listWorkspaces(): Promise<Workspace[]> {
    try {
      return await this.requestJson<Workspace[]>("GET", "/workspaces");
    } catch {
      return [];
    }
  }

  createWorkspace(name: string, path: string): Promise<Workspace> {
    return this.requestJson("POST", "/workspaces", { name, path });
  }

  async renameWorkspace(workspaceId: string, name: string): Promise<void> {
    await this.requestJson("PATCH", `/workspaces/${encodeURIComponent(workspaceId)}/name`, {
      name,
    });
  }

  async deleteWorkspace(workspaceId: string): Promise<void> {
    await this.requestJson("DELETE", `/workspaces/${encodeURIComponent(workspaceId)}`);
  }

  listAssistants(): Promise<Assistant[]> {
    return this.requestJson("GET", "/assistants");
  }

  listSessions(): Promise<ChatSession[]> {
    return this.requestJson("GET", "/sessions");
  }

  listProviders(): Promise<Provider[]> {
    return this.requestJson("GET", "/providers");
  }

  listModels(): Promise<ModelInfo[]> {
    return this.requestJson("GET", "/models");
  }

  getTimeline(sessionId: string): Promise<SessionTimeline> {
    return this.requestJson("GET", `/sessions/${encodeURIComponent(sessionId)}/messages`);
  }

  createSession(workspaceId?: string, modelId = ""): Promise<ChatSession> {
    return this.requestJson("POST", "/sessions/new", {
      assistantId: "",
      modelId,
      ...(workspaceId ? { workspaceId } : {}),
    });
  }

  async renameSession(sessionId: string, title: string): Promise<void> {
    await this.requestJson("PATCH", `/sessions/${encodeURIComponent(sessionId)}/title`, {
      title,
    });
  }

  async setPinned(sessionId: string, pinned: boolean): Promise<void> {
    await this.requestJson("PATCH", `/sessions/${encodeURIComponent(sessionId)}/pinned`, {
      pinned,
    });
  }

  async deleteSession(sessionId: string): Promise<void> {
    await this.requestJson("DELETE", `/sessions/${encodeURIComponent(sessionId)}`);
  }

  async watchSession(sessionId: string): Promise<void> {
    await this.requestJson("POST", `/sessions/${encodeURIComponent(sessionId)}/watch`, {});
  }

  async unwatchSession(sessionId: string): Promise<void> {
    await this.requestJson("POST", `/sessions/${encodeURIComponent(sessionId)}/unwatch`, {});
  }

  sendMessage(req: SendChatRequest): Promise<SendChatResponse> {
    return this.requestJson("POST", "/sessions/send", {
      sessionId: req.sessionId,
      newChat: {
        assistantId: req.assistantId ?? "",
        modelId: req.modelId,
        ...(req.workspaceId ? { workspaceId: req.workspaceId } : {}),
      },
      parts: [{ type: "text", content: req.text }],
      requestId: req.requestId,
    });
  }

  async stopSession(sessionId: string): Promise<void> {
    await this.requestJson("POST", `/sessions/${encodeURIComponent(sessionId)}/stop`, {});
  }

  async regenerateMessage(
    sessionId: string,
    messageId: string,
    replyId: string,
  ): Promise<void> {
    await this.requestJson("POST", `/sessions/${encodeURIComponent(sessionId)}/regenerate`, {
      messageId,
      replyId,
    });
  }

  async deleteMessage(sessionId: string, messageId: string): Promise<void> {
    await this.requestJson(
      "POST",
      `/sessions/${encodeURIComponent(sessionId)}/delete-message`,
      { messageId },
    );
  }

  async selectVersion(sessionId: string, versionId: string): Promise<void> {
    await this.requestJson(
      "POST",
      `/sessions/${encodeURIComponent(sessionId)}/select-version`,
      { versionId },
    );
  }

  subscribeEvents(
    onEvent: (env: ServerEventEnvelope) => void,
    onError: (err: Error) => void,
  ): () => void {
    const controller = new AbortController();
    let lastSeq = 0;

    (async () => {
      while (!controller.signal.aborted) {
        try {
          const headers: Record<string, string> = {
            Accept: "text/event-stream",
          };
          if (this.token) {
            headers.Authorization = `Bearer ${this.token}`;
          }
          if (lastSeq > 0) {
            headers["Last-Event-ID"] = String(lastSeq);
          }

          const resp = await fetch(`${this.baseUrl}/api/v1/events`, {
            method: "GET",
            headers,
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
              try {
                const env = JSON.parse(dataLines.join("\n")) as ServerEventEnvelope;
                if (typeof env.seq === "number" && env.seq > lastSeq) {
                  lastSeq = env.seq;
                }
                onEvent(env);
              } catch {
                // 忽略非 JSON 帧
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
}
