import type { MioBackendClient } from "./mioClient";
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
} from "./types";

/**
 * 纯 UI 离线预览插座（仅在用户主动切换至「离线预览」模式时启用）。
 * 不依赖任何后端进程，模拟完整的 PartPatch 流式吐字、思考折叠、工具调用、表格、代码高亮与公式。
 */
export class PreviewMioClient implements MioBackendClient {
  readonly isPreview = true;
  private listeners = new Set<(env: ServerEventEnvelope) => void>();
  private seq = 1;
  private activeTimers = new Map<string, number>();

  private assistants: Assistant[] = [
    { id: "a1", name: "Mio 助手", avatar: "", description: "通用桌面工作台预览" },
    { id: "a2", name: "架构评审", avatar: "", description: "Rust 与跨端架构讨论" },
  ];

  private providers: Provider[] = [
    { id: "p1", name: "Preview Provider", type: "OpenAI", enabled: true, kind: "MODEL" },
  ];

  private models: ModelInfo[] = [
    {
      id: "m1",
      wireId: "gpt-5-preview",
      name: "GPT-5 Preview",
      providerId: "p1",
      providerName: "Preview Provider",
      type: "CHAT",
      contextTokens: 256000,
    },
    {
      id: "m2",
      wireId: "claude-sonnet-preview",
      name: "Claude Sonnet Preview",
      providerId: "p1",
      providerName: "Preview Provider",
      type: "CHAT",
      contextTokens: 200000,
    },
  ];

  private sessions: ChatSession[] = [
    {
      id: "preview-s1",
      title: "桌面端流式渲染与工具过程验收",
      assistantId: "a1",
      modelId: "m1",
      createdAt: Date.now() - 600_000,
      updatedAt: Date.now() - 60_000,
      pinned: true,
      sessionType: "MAIN",
      depth: 0,
    },
  ];

  private timelines = new Map<string, SessionTimeline>([
    [
      "preview-s1",
      {
        messages: [
          {
            id: "u-1",
            role: "User",
            parts: [{ type: "text", content: "演示一下思考折叠、工具调用、代码高亮、表格和数学公式。" }],
            createdAt: Date.now() - 500_000,
          },
          {
            id: "r-1",
            role: "Assistant",
            modelId: "m1",
            createdAt: Date.now() - 480_000,
            finishedAt: Date.now() - 475_000,
            parts: [
              {
                type: "thinking",
                content:
                  "先整理桌面端 M1 验收入口：\n1. 过程折叠条需要合并思考和工具调用；\n2. 正文需验证 GFM 表格、Shiki 代码块与 KaTeX 块级/行内公式。",
                createdAt: Date.now() - 480_000,
                finishedAt: Date.now() - 478_000,
              },
              {
                type: "tool",
                name: "workenv_read_file",
                arguments: '{"path":"core-rs/Cargo.toml"}',
                content: "[workspace]\nmembers = [\"crates/mio-model\", \"crates/mio-server\"]",
                running: false,
                toolCallId: "call-1",
              },
              {
                type: "text",
                content: [
                  "### 离线预览已就绪",
                  "",
                  "你可以在**不启动任何后端**的情况下，直接检验以下桌面渲染能力：",
                  "",
                  "| 模块 | 底座 | 作用 |",
                  "|---|---|---|",
                  "| 流式 Markdown | `streamdown` | 块级记忆化，前序段落零重绘 |",
                  "| 长列表 | `TanStack Virtual` | 正向虚拟化与智能追底 |",
                  "| 状态仓 | `Zustand` | 精确局部订阅，无陪跑重绘 |",
                  "",
                  "#### Rust 增量归约示例",
                  "",
                  "```rust",
                  "pub fn apply_delta(buf: &mut String, delta: &str) {",
                  "    buf.push_str(delta);",
                  "}",
                  "```",
                  "",
                  "#### 数学公式测试",
                  "",
                  "行内公式 $E = mc^2$ 与块级过阻尼弹簧方程：",
                  "",
                  "$$",
                  "m \\ddot{x} + c \\dot{x} + k x = 0, \\quad \\zeta = \\frac{c}{2\\sqrt{mk}}",
                  "$$",
                  "",
                  "试着在下方输入框发送任意消息，观察 **SSE `PartPatch` 逐字流式推送** 与「停止」按钮效果。",
                ].join("\n"),
              },
              {
                type: "a2ui",
                raw: `<a2ui-json>${JSON.stringify([
                  {
                    version: "v0.9",
                    createSurface: {
                      surfaceId: "preview-card-1",
                      catalogId: "https://a2ui.org/specification/v0_9/basic_catalog.json",
                    },
                  },
                  {
                    version: "v0.9",
                    updateComponents: {
                      surfaceId: "preview-card-1",
                      components: [
                        {
                          id: "root",
                          component: "Column",
                          children: ["title", "desc", "btn"],
                        },
                        {
                          id: "title",
                          component: "Text",
                          text: "官方 @a2ui/react 卡片渲染已接通",
                          usageHint: "h3",
                        },
                        {
                          id: "desc",
                          component: "Text",
                          text: "点击下方按钮将触发真实 [a2ui-action] 回传链路，模拟模型收到卡片交互后的续轮回复。",
                        },
                        {
                          id: "btn",
                          component: "Button",
                          child: "btn-label",
                          primary: true,
                          action: {
                            name: "confirm_preview_action",
                            context: [{ key: "source", value: { literalString: "desktop-m1" } }],
                          },
                        },
                        {
                          id: "btn-label",
                          component: "Text",
                          text: "测试触发 A2UI Action",
                        },
                      ],
                    },
                  },
                ])}</a2ui-json>`,
              },
            ],
          },
        ],
        versions: { "r-1": ["r-1"] },
      },
    ],
  ]);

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
      capabilities: ["core.chat"],
      platform: "windows",
      runtimeMode: "preview",
    };
  }

  async listAssistants(): Promise<Assistant[]> {
    return [...this.assistants];
  }

  async listSessions(assistantId?: string): Promise<ChatSession[]> {
    return this.sessions
      .filter((s) => !assistantId || s.assistantId === assistantId)
      .sort((a, b) => Number(b.pinned) - Number(a.pinned) || b.updatedAt - a.updatedAt);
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

  async createSession(assistantId: string, modelId = "m1"): Promise<ChatSession> {
    const now = Date.now();
    const s: ChatSession = {
      id: `preview-${now}`,
      title: "新对话",
      assistantId: assistantId || "a1",
      modelId: modelId || "m1",
      createdAt: now,
      updatedAt: now,
      pinned: false,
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
      const created = await this.createSession(req.assistantId, req.modelId);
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
