import { beforeEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import { resolveEffectiveSessionConfig, useChatStore } from "@/store/chatStore";

function createMockClient(overrides: Partial<MioBackendClient> = {}): MioBackendClient {
  return {
    listWorkspaces: vi.fn().mockResolvedValue([
      { id: "default", name: "默认工作区", path: "/ws1", avatar: "", createdAt: 1, updatedAt: 1 },
    ]),
    createWorkspace: vi.fn().mockResolvedValue({
      id: "ws-2",
      name: "WS2",
      path: "/ws2",
      avatar: "",
      createdAt: 2,
      updatedAt: 2,
    }),
    getWorkspaceConfig: vi.fn().mockImplementation(async (wsId: string) => ({
      effective: { workspaceId: wsId, localTools: [], sandboxMode: "off" },
      overrides: {},
    })),
    updateWorkspaceConfig: vi.fn().mockImplementation(async (wsId: string, patch: Record<string, unknown>) => ({
      effective: { workspaceId: wsId, localTools: [], sandboxMode: "off", ...patch },
      overrides: patch,
    })),
    updateGlobalConfig: vi.fn().mockResolvedValue({}),
    unwatchSession: vi.fn().mockResolvedValue(undefined),
    watchSession: vi.fn().mockResolvedValue(null),
    listSessions: vi.fn().mockResolvedValue([]),
    getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
    sendMessage: vi.fn().mockResolvedValue({
      accepted: true,
      sessionId: "s-new",
      runId: "r-new",
      queued: false,
    }),
    ...overrides,
  } as unknown as MioBackendClient;
}

describe("workspace three-tier config, draft isolation, and createWorkspace cleanup", () => {
  beforeEach(() => {
    useChatStore.getState().resetForNodeSwitch();
  });

  it("createWorkspace delegates to selectSession(null), unwatches previous session, and clears leaked UI state", async () => {
    const client = createMockClient({
      listWorkspaces: vi.fn().mockResolvedValue([
        { id: "default", name: "默认工作区", path: "/ws1", avatar: "", createdAt: 1, updatedAt: 1 },
        { id: "ws-2", name: "WS2", path: "/ws2", avatar: "", createdAt: 2, updatedAt: 2 },
      ]),
    });

    useChatStore.setState({
      activeWorkspaceId: "default",
      activeSessionId: "s-ws1-3",
      selectedModelId: "model-qwen",
      sessionPermission: "FULL",
      permissionChallengeId: "ch-1",
      todos: [{ text: "leaked todo", status: "IN_PROGRESS", priority: "HIGH" }],
      pendingQueue: [{ id: "q1", preview: "leaked", kind: "text", source: "user", texts: [] }],
      pendingApprovals: [{ id: "a1", sessionId: "s-ws1-3", toolName: "shell", displayText: "echo hi" }],
      pendingQuestions: [{ id: "pq1", sessionId: "s-ws1-3", rootSessionId: "s-ws1-3", header: "h", question: "q", options: [], multiSelect: false, createdAt: 1 }],
    });

    const err = await useChatStore.getState().createWorkspace(client, "WS2", "/ws2");
    expect(err).toBeNull();

    const state = useChatStore.getState();
    expect(client.unwatchSession).toHaveBeenCalledWith("s-ws1-3");
    expect(state.activeWorkspaceId).toBe("ws-2");
    expect(state.activeSessionId).toBeNull();
    expect(state.selectedModelId).toBe("model-qwen");
    expect(state.sessionPermission).toBe("GUARDED");
    expect(state.permissionChallengeId).toBeNull();
    expect(state.todos).toEqual([]);
    expect(state.pendingQueue).toEqual([]);
    expect(state.pendingApprovals).toEqual([]);
    expect(state.pendingQuestions).toEqual([]);
  });

  it("editing tools in unsent new chat updates ONLY workspace draft, never mutates global, and supports explicit promote", async () => {
    const client = createMockClient();
    useChatStore.setState({
      activeWorkspaceId: "default",
      activeSessionId: null,
      selectedModelId: "model-qwen",
      globalConfig: { localTools: [], presetId: "global-p", sandboxMode: "off" },
      workspaceConfigs: {
        default: {
          effective: { workspaceId: "default", localTools: [], presetId: "global-p", sandboxMode: "off" },
          overrides: {},
        },
        "ws-2": {
          effective: { workspaceId: "ws-2", localTools: [], presetId: "global-p", sandboxMode: "off" },
          overrides: {},
        },
      },
    });

    // WS1 空白草稿勾选 4 个工具 → 绝不触碰 GLOBAL 或 WORKSPACE 后端
    await useChatStore.getState().updateSessionConfig(client, {
      localTools: ["workspace", "skill", "browser", "tool_search"],
    });
    expect(client.updateGlobalConfig).not.toHaveBeenCalled();
    expect(client.updateWorkspaceConfig).not.toHaveBeenCalled();
    expect(resolveEffectiveSessionConfig(useChatStore.getState()).localTools).toEqual([
      "workspace",
      "skill",
      "browser",
      "tool_search",
    ]);

    // 切到 WS2：完全干净，零 WS1 工具泄露！
    await useChatStore.getState().selectWorkspace(client, "ws-2");
    expect(resolveEffectiveSessionConfig(useChatStore.getState()).localTools).toEqual([]);

    // 显式在 WS2 配工具并点「设为工作区默认」→ 只写 WS2 默认，不碰 GLOBAL 与 default
    await useChatStore.getState().updateSessionConfig(client, {
      localTools: ["workspace"],
      sandboxMode: "strict",
    });
    const promoted = await useChatStore.getState().promoteDraftToWorkspaceDefault(client);
    expect(promoted).toBe(true);
    expect(client.updateGlobalConfig).not.toHaveBeenCalled();
    expect(client.updateWorkspaceConfig).toHaveBeenCalledWith("ws-2", {
      localTools: ["workspace"],
      sandboxMode: "strict",
    });
    expect(useChatStore.getState().draftConfigByWorkspace["ws-2"]).toBeUndefined();
    expect(resolveEffectiveSessionConfig(useChatStore.getState()).localTools).toEqual(["workspace"]);
    expect(resolveEffectiveSessionConfig(useChatStore.getState()).sandboxMode).toBe("strict");
  });

  it("startNewChat clears draft while preserving selectedModelId, and sendMessage sends sparse draftConfig then clears", async () => {
    const client = createMockClient();
    useChatStore.setState({
      activeWorkspaceId: "ws-2",
      activeSessionId: null,
      selectedModelId: "model-qwen",
      models: [
        {
          id: "model-qwen",
          wireId: "qwen",
          name: "Qwen",
          providerId: "p1",
          providerName: "Test",
          type: "CHAT",
          inputModalities: ["TEXT"],
          outputModalities: ["TEXT"],
          contextTokens: 128000,
          capabilityConfig: "",
        },
      ],
      globalConfig: { localTools: [] },
      workspaceConfigs: {
        "ws-2": { effective: { workspaceId: "ws-2", localTools: [] }, overrides: {} },
      },
    });

    await useChatStore.getState().updateSessionConfig(client, { localTools: ["browser"] });
    useChatStore.getState().startNewChat();
    expect(useChatStore.getState().selectedModelId).toBe("model-qwen");
    expect(resolveEffectiveSessionConfig(useChatStore.getState()).localTools).toEqual([]);

    await useChatStore.getState().updateSessionConfig(client, { localTools: ["workspace", "skill"] });
    await useChatStore.getState().sendMessage(client, "hello ws2");
    expect(client.sendMessage).toHaveBeenCalledWith(
      expect.objectContaining({
        sessionId: null,
        workspaceId: "ws-2",
        modelId: "model-qwen",
        draftConfig: { localTools: ["workspace", "skill"] },
      }),
    );
    expect(useChatStore.getState().draftConfigByWorkspace["ws-2"]).toBeUndefined();
  });

  it("deleteWorkspace prunes deleted workspace draft/config caches and refreshes next active workspace config", async () => {
    const client = createMockClient({
      deleteWorkspace: vi.fn().mockResolvedValue(undefined),
      deleteMemoryScope: vi.fn().mockResolvedValue(undefined),
      getWorkspaceConfig: vi.fn().mockImplementation(async (wsId: string) => ({
        effective: { workspaceId: wsId, localTools: ["tool_search"], sandboxMode: "strict" },
        overrides: { localTools: ["tool_search"] },
      })),
    });
    useChatStore.setState({
      workspaces: [
        { id: "default", name: "默认工作区", path: "/ws1", avatar: "", createdAt: 1, updatedAt: 1 },
        { id: "ws-2", name: "WS2", path: "/ws2", avatar: "", createdAt: 2, updatedAt: 2 },
      ],
      activeWorkspaceId: "ws-2",
      activeSessionId: "s-ws2",
      sessions: [
        { id: "s-default", title: "Default", assistantId: "", createdAt: 2, updatedAt: 20, pinned: false, config: { workspaceId: "default" } },
        { id: "s-ws2", title: "WS2", assistantId: "", createdAt: 1, updatedAt: 10, pinned: false, config: { workspaceId: "ws-2" } },
      ],
      workspaceConfigs: {
        "ws-2": { effective: { workspaceId: "ws-2", localTools: ["workspace"] }, overrides: { localTools: ["workspace"] } },
      },
      draftConfigByWorkspace: {
        "ws-2": { presetId: "draft-only" },
      },
    });

    await useChatStore.getState().deleteWorkspace(client, "ws-2");
    const state = useChatStore.getState();
    expect(state.activeWorkspaceId).toBe("default");
    expect(state.activeSessionId).toBe("s-default");
    expect(state.draftConfigByWorkspace["ws-2"]).toBeUndefined();
    expect(state.workspaceConfigs["ws-2"]).toBeUndefined();
    expect(client.unwatchSession).toHaveBeenCalledWith("s-ws2");
    expect(client.getWorkspaceConfig).toHaveBeenCalledWith("default");
  });

  it("SSE remote workspace deletion unwatches stale session, prunes deleted caches, and never fetches deleted targetId", async () => {
    const client = createMockClient({
      listWorkspaces: vi.fn().mockResolvedValue([
        { id: "default", name: "默认工作区", path: "/ws1", avatar: "", createdAt: 1, updatedAt: 1 },
      ]),
      getWorkspaceConfig: vi.fn().mockResolvedValue({
        effective: { workspaceId: "default", localTools: [] },
        overrides: {},
      }),
    });
    useChatStore.setState({
      workspaces: [
        { id: "default", name: "默认工作区", path: "/ws1", avatar: "", createdAt: 1, updatedAt: 1 },
        { id: "ws-gone", name: "Gone", path: "/gone", avatar: "", createdAt: 2, updatedAt: 2 },
      ],
      activeWorkspaceId: "ws-gone",
      activeSessionId: "s-gone",
      sessions: [],
      todos: [{ text: "stale todo", status: "PENDING", priority: "MEDIUM" }],
      workspaceConfigs: {
        "ws-gone": { effective: { workspaceId: "ws-gone", localTools: ["browser"] }, overrides: {} },
      },
      draftConfigByWorkspace: { "ws-gone": { presetId: "stale" } },
    });

    useChatStore.getState().handleServerEvent(client, {
      seq: 1,
      timestampMs: 1,
      event: { type: "invalidate", scope: "workspace", id: "ws-gone" },
    });
    await new Promise((r) => setTimeout(r, 20));

    const state = useChatStore.getState();
    expect(state.activeWorkspaceId).toBe("default");
    expect(state.activeSessionId).toBeNull();
    expect(state.todos).toEqual([]);
    expect(state.workspaceConfigs["ws-gone"]).toBeUndefined();
    expect(state.draftConfigByWorkspace["ws-gone"]).toBeUndefined();
    expect(client.unwatchSession).toHaveBeenCalledWith("s-gone");
    expect(client.getWorkspaceConfig).not.toHaveBeenCalledWith("ws-gone");
    expect(client.getWorkspaceConfig).toHaveBeenCalledWith("default");
  });

  it("getWorkspaceConfig failure preserves globalConfig defaults without poisoning cache, and in-flight send across workspace switch avoids split-brain", async () => {
    let resolveSend!: (v: { accepted: boolean; sessionId: string; runId: string; queued: boolean }) => void;
    const sendPromise = new Promise<{ accepted: boolean; sessionId: string; runId: string; queued: boolean }>((r) => {
      resolveSend = r;
    });
    const client = createMockClient({
      getWorkspaceConfig: vi.fn().mockRejectedValue(new Error("HTTP 500")),
      sendMessage: vi.fn().mockReturnValue(sendPromise),
    });
    useChatStore.setState({
      activeWorkspaceId: "default",
      activeSessionId: null,
      selectedModelId: "model-qwen",
      models: [
        {
          id: "model-qwen",
          wireId: "qwen",
          name: "Qwen",
          providerId: "p1",
          providerName: "Test",
          type: "CHAT",
          inputModalities: ["TEXT"],
          outputModalities: ["TEXT"],
          contextTokens: 128000,
          capabilityConfig: "",
        },
      ],
      globalConfig: { localTools: ["tool_search"], presetId: "global-p", sandboxMode: "strict" },
      workspaces: [
        { id: "default", name: "默认工作区", path: "/ws1", avatar: "", createdAt: 1, updatedAt: 1 },
        { id: "ws-2", name: "WS2", path: "/ws2", avatar: "", createdAt: 2, updatedAt: 2 },
      ],
    });

    // 即使 getWorkspaceConfig 抛错，globalConfig 仍完好保留
    await useChatStore.getState().selectWorkspace(client, "ws-2");
    expect(useChatStore.getState().workspaceConfigs["ws-2"]).toBeUndefined();
    expect(resolveEffectiveSessionConfig(useChatStore.getState()).presetId).toBe("global-p");
    expect(resolveEffectiveSessionConfig(useChatStore.getState()).localTools).toEqual(["tool_search"]);

    // 从 default 发起新会话发送，在请求未返回时切到 ws-2 → 绝不得把 default 新建会话塞进 ws-2
    useChatStore.setState({
      activeWorkspaceId: "default",
      activeSessionId: null,
      draftConfigByWorkspace: { default: { localTools: ["workspace"] } },
    });
    const pendingSend = useChatStore.getState().sendMessage(client, "hello default");
    useChatStore.setState({ activeWorkspaceId: "ws-2", activeSessionId: null });
    resolveSend({ accepted: true, sessionId: "s-from-default", runId: "r-1", queued: false });
    await pendingSend;

    expect(useChatStore.getState().activeWorkspaceId).toBe("ws-2");
    expect(useChatStore.getState().activeSessionId).toBeNull();
    expect(useChatStore.getState().draftConfigByWorkspace["default"]).toBeUndefined();
  });
});
