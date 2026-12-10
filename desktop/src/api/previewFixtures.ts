import type { ChatSession, ModelInfo, Provider, SessionTimeline, Workspace } from "./types";

const DAY_MS = 86_400_000;

export function createInitialWorkspaces(): Workspace[] {
  return [
    {
      id: "ws-minechat",
      name: "MineChat",
      path: "D:\\Mine\\MineChat",
      avatar: "",
      createdAt: Date.now() - 10 * DAY_MS,
      updatedAt: Date.now() - 60_000,
    },
    {
      id: "ws-default",
      name: "日常工作区",
      path: "D:\\Mine\\Workspaces\\Default",
      avatar: "",
      createdAt: Date.now() - 20 * DAY_MS,
      updatedAt: Date.now() - DAY_MS,
    },
  ];
}

export function createInitialProviders(): Provider[] {
  return [
    { id: "p1", name: "Preview Provider", type: "OpenAI", enabled: true, kind: "MODEL" },
  ];
}

export function createInitialModels(): ModelInfo[] {
  return [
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
}

export function createInitialSessions(): ChatSession[] {
  return [
    {
      id: "preview-s1",
      title: "桌面端流式渲染与 A2UI 验收",
      assistantId: "",
      modelId: "m1",
      createdAt: Date.now() - 600_000,
      updatedAt: Date.now() - 60_000,
      pinned: true,
      config: { workspaceId: "ws-minechat", workspaceCwd: "D:\\Mine\\MineChat" },
      sessionType: "MAIN",
      depth: 0,
    },
    {
      id: "preview-s2",
      title: "Rust 内核协议对齐清单",
      assistantId: "",
      modelId: "m2",
      createdAt: Date.now() - DAY_MS - 120_000,
      updatedAt: Date.now() - DAY_MS,
      pinned: false,
      config: { workspaceId: "ws-minechat", workspaceCwd: "D:\\Mine\\MineChat" },
      sessionType: "MAIN",
      depth: 0,
    },
    {
      id: "preview-s3",
      title: "跨平台发布检查记录",
      assistantId: "",
      modelId: "m1",
      createdAt: Date.now() - 3 * DAY_MS,
      updatedAt: Date.now() - 3 * DAY_MS,
      pinned: false,
      config: { workspaceId: "ws-default", workspaceCwd: "D:\\Mine\\Workspaces\\Default" },
      sessionType: "MAIN",
      depth: 0,
    },
  ];
}

export function createInitialTimelines(): Map<string, SessionTimeline> {
  return new Map<string, SessionTimeline>([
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
    [
      "preview-s2",
      {
        messages: [
          {
            id: "u-2",
            role: "User",
            parts: [{ type: "text", content: "工作区切换后，会话列表会按当前工作区隔离吗？" }],
            createdAt: Date.now() - DAY_MS - 60_000,
          },
          {
            id: "r-2",
            role: "Assistant",
            modelId: "m2",
            createdAt: Date.now() - DAY_MS - 50_000,
            finishedAt: Date.now() - DAY_MS - 48_000,
            parts: [
              {
                type: "text",
                content:
                  "会严格按 `workspaceId` 隔离。你可以点击左上角工作区名称，切换到「日常工作区」或新建一个工作区查看效果。",
              },
            ],
          },
        ],
        versions: { "r-2": ["r-2"] },
      },
    ],
    [
      "preview-s3",
      {
        messages: [
          {
            id: "u-3",
            role: "User",
            parts: [{ type: "text", content: "这是「日常工作区」下的独立会话。" }],
            createdAt: Date.now() - 3 * DAY_MS,
          },
        ],
        versions: {},
      },
    ],
  ]);
}
