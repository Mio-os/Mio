import type { MioBackendClient } from "./mioClient";
import {
  createInitialModels,
  createInitialProviders,
  createInitialSessions,
  createInitialTimelines,
  createInitialWorkspaces,
} from "./previewFixtures";
import type {
  Assistant,
  ChatMessage,
  ChatMessagePart,
  ChatSession,
  HealthResponse,
  ModelInfo,
  Provider,
  SendChatRequest,
  SendChatResponse,
  ServerEvent,
  ServerEventEnvelope,
  ServerInfoResponse,
  SessionTimeline,
  Workspace,
} from "./types";

/**
 * 纯 UI 离线预览插座（仅在用户主动切换至「离线预览」模式时启用）。
 * 不依赖任何后端进程，模拟多工作区隔离、PartPatch 流式吐字、思考折叠、工具调用与 A2UI 卡片。
 */
export class PreviewMioClient implements MioBackendClient {
  readonly isPreview = true;
  private listeners = new Set<(env: ServerEventEnvelope) => void>();
  private seq = 1;
  private activeTimers = new Map<string, number>();

  private workspaces: Workspace[] = createInitialWorkspaces();
  private assistants: Assistant[] = [];
  private providers: Provider[] = createInitialProviders();
  private models: ModelInfo[] = createInitialModels();
  private sessions: ChatSession[] = createInitialSessions();
  private timelines = createInitialTimelines();

  private emit(event: ServerEvent) {
    const env: ServerEventEnvelope = {
      seq: this.seq++,
      timestampMs: Date.now(),
      event,
    };
    for (const fn of this.listeners) {
      fn(env);
    }
  }

  async health(): Promise<HealthResponse> {
    return { ok: true, protocolVersion: 1 };
  }

  async info(): Promise<ServerInfoResponse> {
    return {
      nodeId: "preview-local",
      name: "离线预览（无后端）",
      osName: "windows",
      arch: "x86_64",
      protocolVersion: 1,
      capabilities: ["core.chat", "core.workspaces"],
      platform: "windows",
      runtimeMode: "preview",
    };
  }

  async listWorkspaces(): Promise<Workspace[]> {
    return [...this.workspaces];
  }

  async createWorkspace(name: string, path: string): Promise<Workspace> {
    const now = Date.now();
    const ws: Workspace = {
      id: `ws-${now}`,
      name: name.trim(),
      path: path.trim(),
      avatar: "",
      createdAt: now,
      updatedAt: now,
    };
    this.workspaces = [ws, ...this.workspaces];
    this.emit({ type: "invalidate", scope: "workspace", id: ws.id });
    return ws;
  }

  async renameWorkspace(workspaceId: string, name: string): Promise<void> {
    const ws = this.workspaces.find((w) => w.id === workspaceId);
    if (ws) {
      ws.name = name.trim();
      ws.updatedAt = Date.now();
    }
  }

  async deleteWorkspace(workspaceId: string): Promise<void> {
    this.workspaces = this.workspaces.filter((w) => w.id !== workspaceId);
  }

  async listAssistants(): Promise<Assistant[]> {
    return [...this.assistants];
  }

  async listSessions(): Promise<ChatSession[]> {
    return [...this.sessions].sort(
      (a, b) => Number(b.pinned) - Number(a.pinned) || b.updatedAt - a.updatedAt,
    );
  }

  async listProviders(): Promise<Provider[]> {
    return [...this.providers];
  }

  async listModels(): Promise<ModelInfo[]> {
    return [...this.models];
  }

  async getTimeline(sessionId: string): Promise<SessionTimeline> {
    const tl = this.timelines.get(sessionId);
    if (!tl) return { messages: [], versions: {} };
    return {
      messages: tl.messages.map((m) => ({ ...m, parts: [...m.parts] })),
      versions: { ...tl.versions },
    };
  }

  async createSession(workspaceId?: string, modelId = "m1"): Promise<ChatSession> {
    const now = Date.now();
    const ws =
      this.workspaces.find((w) => w.id === workspaceId) ?? this.workspaces[0] ?? null;
    const s: ChatSession = {
      id: `preview-${now}`,
      title: "新对话",
      assistantId: "",
      modelId: modelId || "m1",
      createdAt: now,
      updatedAt: now,
      pinned: false,
      config: ws ? { workspaceId: ws.id, workDir: ws.path } : null,
      sessionType: "MAIN",
      depth: 0,
    };
    this.sessions.unshift(s);
    this.timelines.set(s.id, { messages: [], versions: {} });
    return s;
  }

  async renameSession(sessionId: string, title: string): Promise<void> {
    const s = this.sessions.find((x) => x.id === sessionId);
    if (s) s.title = title;
  }

  async setPinned(sessionId: string, pinned: boolean): Promise<void> {
    const s = this.sessions.find((x) => x.id === sessionId);
    if (s) s.pinned = pinned;
  }

  async deleteSession(sessionId: string): Promise<void> {
    this.sessions = this.sessions.filter((x) => x.id !== sessionId);
    this.timelines.delete(sessionId);
  }

  async watchSession(): Promise<void> {}
  async unwatchSession(): Promise<void> {}

  async sendMessage(req: SendChatRequest): Promise<SendChatResponse> {
    let sid = req.sessionId;
    if (!sid || !this.timelines.has(sid)) {
      const created = await this.createSession(req.workspaceId, req.modelId);
      created.title = req.text.slice(0, 18) || "新对话";
      sid = created.id;
    }
    const tl = this.timelines.get(sid)!;
    const now = Date.now();
    const userMsg: ChatMessage = {
      id: `u-${now}`,
      role: "User",
      parts: [{ type: "text", content: req.text }],
      createdAt: now,
    };
    tl.messages.push(userMsg);
    const session = this.sessions.find((x) => x.id === sid);
    if (session) session.updatedAt = now;

    const replyId = `r-${now + 1}`;
    this.startMockStream(sid, replyId, req.text, req.modelId || "m1");

    return {
      accepted: true,
      sessionId: sid,
      runId: `run-${now}`,
      queued: false,
    };
  }

  async stopSession(sessionId: string): Promise<void> {
    const timer = this.activeTimers.get(sessionId);
    if (timer !== undefined) {
      window.clearInterval(timer);
      this.activeTimers.delete(sessionId);
      this.emit({ type: "display_ended", sessionId });
    }
  }

  async regenerateMessage(
    sessionId: string,
    messageId: string,
    replyId: string,
  ): Promise<void> {
    const tl = this.timelines.get(sessionId);
    if (!tl) return;
    const idx = tl.messages.findIndex((m) => m.id === messageId);
    const prompt =
      idx > 0 && tl.messages[idx - 1].parts[0]?.type === "text"
        ? String((tl.messages[idx - 1].parts[0] as { content: string }).content)
        : "重新生成演示";
    this.startMockStream(sessionId, replyId, prompt, "m1");
  }

  async deleteMessage(sessionId: string, messageId: string): Promise<void> {
    const tl = this.timelines.get(sessionId);
    if (!tl) return;
    tl.messages = tl.messages.filter((m) => m.id !== messageId);
  }

  async selectVersion(): Promise<void> {}

  subscribeEvents(
    onEvent: (env: ServerEventEnvelope) => void,
    _onError: (err: Error) => void,
  ): () => void {
    this.listeners.add(onEvent);
    onEvent({
      seq: 0,
      timestampMs: Date.now(),
      event: { type: "heartbeat", serverTimeMs: Date.now(), resumed: false },
    });
    const hb = window.setInterval(() => {
      onEvent({
        seq: 0,
        timestampMs: Date.now(),
        event: { type: "heartbeat", serverTimeMs: Date.now(), resumed: false },
      });
    }, 15_000);
    return () => {
      window.clearInterval(hb);
      this.listeners.delete(onEvent);
    };
  }

  private startMockStream(sessionId: string, replyId: string, prompt: string, modelId: string) {
    this.stopSession(sessionId);
    this.emit({ type: "display_started", sessionId, replyId });

    const createdAt = Date.now();
    const thinkChunks = [
      "收到离线预览输入，正在构造模拟流式分片……\n",
      `用户内容摘要：「${prompt.slice(0, 32)}」\n`,
      "准备模拟一次工具调用，再输出带代码和公式的 Markdown 正文。",
    ];
    const bodyText = [
      `已收到你在离线预览中发送的消息：**${prompt}**`,
      "",
      "这是一条通过 `display_parts_delta`（`PartPatch`）逐片推送的流式回复，验证以下交互：",
      "- 过程折叠条实时显示思考与工具运行态；",
      "- 正文按块级记忆化渲染，滚动跟随无抖动；",
      "- 点击输入区「停止」可随时中断流式输出。",
      "",
      "```ts",
      "export function verifyDeltaStream(chunks: string[]): number {",
      "  return chunks.reduce((acc, c) => acc + c.length, 0);",
      "}",
      "```",
      "",
      "行内公式验证：$\\sum_{i=1}^{n} i = \\frac{n(n+1)}{2}$。",
    ].join("\n");

    const bodyChunks = bodyText.match(/.{1,14}/gs) ?? [bodyText];
    let step = 0;
    let rev = 0;
    const accParts: ChatMessagePart[] = [];

    const timer = window.setInterval(() => {
      const nextRev = rev + 1;
      if (step === 0) {
        const part: ChatMessagePart = {
          type: "thinking",
          content: thinkChunks[0],
          createdAt,
          finishedAt: null,
        };
        accParts.push(part);
        this.emit({
          type: "display_parts_delta",
          sessionId,
          replyId,
          baseRev: rev,
          rev: nextRev,
          ops: [{ type: "append_part", part }],
        });
      } else if (step < thinkChunks.length) {
        const delta = thinkChunks[step];
        const t = accParts[0];
        if (t.type === "thinking") t.content += delta;
        this.emit({
          type: "display_parts_delta",
          sessionId,
          replyId,
          baseRev: rev,
          rev: nextRev,
          ops: [
            {
              type: "append_thinking",
              index: 0,
              delta,
              finishedAt: step === thinkChunks.length - 1 ? Date.now() : null,
            },
          ],
        });
      } else if (step === thinkChunks.length) {
        const toolPart: ChatMessagePart = {
          type: "tool",
          name: "search_workspace",
          arguments: '{"query":"desktop"}',
          content: "",
          running: true,
          toolCallId: `tool-${replyId}`,
        };
        accParts.push(toolPart);
        this.emit({
          type: "display_parts_delta",
          sessionId,
          replyId,
          baseRev: rev,
          rev: nextRev,
          ops: [{ type: "append_part", part: toolPart }],
        });
      } else if (step === thinkChunks.length + 1) {
        const doneTool: ChatMessagePart = {
          type: "tool",
          name: "search_workspace",
          arguments: '{"query":"desktop"}',
          content: "命中 12 个文件（desktop/src/features/chat/*）",
          running: false,
          toolCallId: `tool-${replyId}`,
        };
        accParts[1] = doneTool;
        this.emit({
          type: "display_parts_delta",
          sessionId,
          replyId,
          baseRev: rev,
          rev: nextRev,
          ops: [{ type: "replace_part", index: 1, part: doneTool }],
        });
      } else {
        const bodyIdx = step - (thinkChunks.length + 2);
        if (bodyIdx === 0) {
          const textPart: ChatMessagePart = { type: "text", content: bodyChunks[0] };
          accParts.push(textPart);
          this.emit({
            type: "display_parts_delta",
            sessionId,
            replyId,
            baseRev: rev,
            rev: nextRev,
            ops: [{ type: "append_part", part: textPart }],
          });
        } else if (bodyIdx < bodyChunks.length) {
          const delta = bodyChunks[bodyIdx];
          const p = accParts[2];
          if (p.type === "text") p.content += delta;
          this.emit({
            type: "display_parts_delta",
            sessionId,
            replyId,
            baseRev: rev,
            rev: nextRev,
            ops: [{ type: "append_text", index: 2, delta }],
          });
        } else {
          window.clearInterval(timer);
          this.activeTimers.delete(sessionId);
          const finalMsg: ChatMessage = {
            id: replyId,
            role: "Assistant",
            modelId,
            parts: accParts.map((p) =>
              p.type === "thinking" ? { ...p, finishedAt: p.finishedAt ?? Date.now() } : p,
            ),
            createdAt,
            finishedAt: Date.now(),
          };
          const tl = this.timelines.get(sessionId);
          if (tl) {
            tl.messages.push(finalMsg);
            tl.versions[replyId] = [replyId];
          }
          this.emit({
            type: "invalidate",
            scope: "messages",
            id: sessionId,
            replyId,
            message: finalMsg,
            versions: [replyId],
          });
          this.emit({ type: "display_ended", sessionId, replyId });
          return;
        }
      }
      rev = nextRev;
      step += 1;
    }, 45);

    this.activeTimers.set(sessionId, timer);
  }
}
