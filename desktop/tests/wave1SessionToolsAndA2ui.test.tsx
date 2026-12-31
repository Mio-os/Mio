import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { ToolCatalogItem } from "@/api/configTypes";
import { HttpMioClient } from "@/api/httpMioClient";
import { MioApiError } from "@/api/httpTransport";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatSession, SessionConfig } from "@/api/types";
import { SessionBindingTab } from "@/features/chat/composer/sessionConfig/SessionBindingTab";
import { SessionCompressTab } from "@/features/chat/composer/sessionConfig/SessionCompressTab";
import { SessionConfigModal } from "@/features/chat/composer/sessionConfig/SessionConfigModal";
import { SessionMemoryTab } from "@/features/chat/composer/sessionConfig/SessionMemoryTab";
import { SessionToolsTab } from "@/features/chat/composer/sessionConfig/SessionToolsTab";
import { computeWindowFluid } from "@/shell/useWindowTier";
import {
  A2UI_MAX_ARRAY_LENGTH,
  A2UI_MAX_NESTING_DEPTH,
  A2UI_MAX_PAYLOAD_BYTES,
  A2uiCard,
  parseA2uiEnvelopes,
} from "@/shared";
import { findActiveSession, resolveEffectiveSessionConfig, useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

function deferred<T>() {
  let resolve!: (val: T) => void;
  let reject!: (err?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  useChatStore.getState().resetForNodeSwitch();
  useNodeStore.setState({ client: null, status: "disconnected" });
});

describe("Wave 1 Cluster 5 [P1/P2]: HttpMioClient.listToolCatalog, SessionToolsTab, subagent config & serialized rollback", () => {
  it("正反例：HttpMioClient.listToolCatalog 仅在 404/501 降级为 []，真实 500/401/网络异常必须透传", async () => {
    const client = new HttpMioClient("http://127.0.0.1:8787", "tok");

    // 正例 200
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify([{ name: "shell", group: "workspace", source: "LOCAL" }]), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }),
      ),
    );
    const items = await client.listToolCatalog();
    expect(items).toHaveLength(1);
    expect(items[0].name).toBe("shell");

    // 404 / 501 兼容降级 []
    for (const status of [404, 501]) {
      vi.stubGlobal(
        "fetch",
        vi.fn().mockResolvedValue(
          new Response(JSON.stringify({ message: "not supported" }), {
            status,
            headers: { "Content-Type": "application/json" },
          }),
        ),
      );
      await expect(client.listToolCatalog()).resolves.toEqual([]);
    }

    // 反例：500 / 401 必须透传 MioApiError
    for (const status of [500, 401]) {
      vi.stubGlobal(
        "fetch",
        vi.fn().mockResolvedValue(
          new Response(JSON.stringify({ message: `err-${status}` }), {
            status,
            headers: { "Content-Type": "application/json" },
          }),
        ),
      );
      await expect(client.listToolCatalog()).rejects.toSatisfy(
        (err: unknown) => err instanceof MioApiError && err.status === status,
      );
    }

    // 反例：网络异常必须透传
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new TypeError("Failed to fetch")));
    await expect(client.listToolCatalog()).rejects.toThrow("Failed to fetch");
  });

  it("正反例：SessionToolsTab 在 !client/切节点/报错时清旧目录、离线禁用已有会话开关、保存失败回报 onStatus、角标统计含插件组且去重", async () => {
    const catalogA: ToolCatalogItem[] = [
      { name: "shell", description: "shell", group: "workspace", source: "LOCAL" },
      { name: "plugin_echo", description: "plugin", group: "acme_plugin", source: "LOCAL" },
      { name: "mcp_tool", description: "mcp", group: "mcp-server-1", source: "MCP" },
    ];
    const onStatus = vi.fn();
    const clientA = {
      listToolCatalog: vi.fn().mockResolvedValue(catalogA),
      updateSessionConfig: vi.fn().mockRejectedValue(new Error("HTTP 500 保存失败")),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: clientA, status: "connected" });
    useChatStore.setState({
      activeSessionId: "s-1",
      activeWorkspaceId: "ws-1",
      sessions: [
        {
          id: "s-1",
          title: "S1",
          assistantId: "",
          createdAt: 1,
          updatedAt: 1,
          pinned: false,
          sessionType: "MAIN",
          depth: 0,
          dispatchedByAutomation: false,
          // 含重复项、插件扩展组、以及不应计入本地工具组的 MCP ID
          config: { localTools: ["workspace", "workspace", "acme_plugin", "mcp-server-1"] },
        },
      ],
    });

    const { rerender } = render(<SessionToolsTab onStatus={onStatus} />);
    await waitFor(() => {
      expect(screen.getByText("acme_plugin")).toBeInTheDocument();
    });
    // 角标应统计已渲染全部分区（含插件组 acme_plugin）的去重数 = 2（workspace + acme_plugin），排除重复与 mcp-server-1
    expect(screen.getByText("已启用 2 组")).toBeInTheDocument();

    // 切换开关失败必须把错误通过 onStatus 回报给弹窗 StatusBanner
    const workspaceSwitch = screen.getByRole("switch", { name: "文件与终端" });
    expect(workspaceSwitch).toBeEnabled();
    fireEvent.click(workspaceSwitch);
    await waitFor(() => {
      expect(onStatus).toHaveBeenCalledWith(null, expect.stringContaining("HTTP 500 保存失败"));
    });

    // 切到报错的 clientB -> 必须先清空旧 catalog（acme_plugin 消失）并上报错误
    const clientErr = {
      listToolCatalog: vi.fn().mockRejectedValue(new Error("catalog-500")),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: clientErr, status: "connected" });
    rerender(<SessionToolsTab onStatus={onStatus} />);
    await waitFor(() => {
      expect(onStatus).toHaveBeenCalledWith(null, "catalog-500");
    });
    expect(screen.queryByText("acme_plugin")).not.toBeInTheDocument();

    // 断开连接 (!client) 且当前为已有会话 -> 清空目录并禁用全部开关（含已开启开关）
    useNodeStore.setState({ client: null, status: "disconnected" });
    rerender(<SessionToolsTab onStatus={onStatus} />);
    await waitFor(() => {
      expect(screen.getByRole("switch", { name: "文件与终端" })).toBeDisabled();
    });
  });

  it("正反例：runUpdateSessionConfig 按 sid 串行排队基于最新状态计算，报错仅回滚目标会话 config 不伤其他会话", async () => {
    const gate1 = deferred<SessionConfig>();
    const gate2 = deferred<SessionConfig>();
    const receivedConfigs: SessionConfig[] = [];

    const client = {
      updateSessionConfig: vi.fn((_sid: string, cfg: SessionConfig) => {
        receivedConfigs.push({ ...cfg });
        return receivedConfigs.length === 1 ? gate1.promise : gate2.promise;
      }),
    } as unknown as MioBackendClient;

    useChatStore.setState({
      activeSessionId: "s-1",
      globalConfig: { sandboxMode: "off", localTools: [] },
      sessions: [
        {
          id: "s-1",
          title: "S1",
          assistantId: "",
          createdAt: 1,
          updatedAt: 1,
          pinned: false,
          sessionType: "MAIN",
          depth: 0,
          dispatchedByAutomation: false,
          config: { sandboxMode: "off", localTools: ["tool_search"] },
        },
        {
          id: "s-2",
          title: "S2-Original",
          assistantId: "",
          createdAt: 2,
          updatedAt: 2,
          pinned: false,
          sessionType: "MAIN",
          depth: 0,
          dispatchedByAutomation: false,
          config: { localTools: ["memory"] },
        },
      ],
    });

    // 并发提交两个不同字段的补丁 -> 必须串行执行，且第二个基于第一个的结果合并
    const p1 = useChatStore.getState().updateSessionConfig(client, { localTools: ["tool_search", "workspace"] });
    const p2 = useChatStore.getState().updateSessionConfig(client, { sandboxMode: "strict" });
    expect(client.updateSessionConfig).toHaveBeenCalledTimes(1);

    // 在途期间其他会话 s-2 被重命名
    useChatStore.setState((s) => ({
      sessions: s.sessions.map((item) => (item.id === "s-2" ? { ...item, title: "S2-Renamed" } : item)),
    }));

    gate1.resolve({ sandboxMode: "off", localTools: ["tool_search", "workspace"] });
    await p1;
    await waitFor(() => {
      expect(client.updateSessionConfig).toHaveBeenCalledTimes(2);
    });
    // 第二次提交必须保留第一次写入的 localTools
    expect(receivedConfigs[1].localTools).toEqual(["tool_search", "workspace"]);
    expect(receivedConfigs[1].sandboxMode).toBe("strict");

    // 第二次提交失败 -> 仅回滚 s-1 到第一次保存后的 config，绝不能抹掉 s-2 的新标题！
    gate2.reject(new Error("save-conflict"));
    const res2 = await p2;
    expect(res2).toBeNull();
    const finalSessions = useChatStore.getState().sessions;
    expect(finalSessions.find((s) => s.id === "s-1")?.config).toEqual({
      sandboxMode: "off",
      localTools: ["tool_search", "workspace"],
    });
    expect(finalSessions.find((s) => s.id === "s-2")?.title).toBe("S2-Renamed");
  });

  it("正反例：查看子代理会话时 resolveEffectiveSessionConfig 与 SessionToolsTab 读取并更新子代理独立配置，绝不误覆盖为工作区默认", async () => {
    const subSession: ChatSession = {
      id: "sub-1",
      title: "Worker Subagent",
      assistantId: "",
      parentSessionId: "s-main",
      createdAt: 10,
      updatedAt: 10,
      pinned: false,
      sessionType: "SUBAGENT",
      depth: 1,
      dispatchedByAutomation: false,
      config: { localTools: ["workspace"], sandboxMode: "strict", presetId: "sub-preset" },
    };

    const client = {
      listToolCatalog: vi.fn().mockResolvedValue([
        { name: "shell", description: "shell", group: "workspace", source: "LOCAL" },
        { name: "memory_read", description: "mem", group: "memory", source: "LOCAL" },
      ]),
      updateSessionConfig: vi.fn(async (_sid: string, cfg: SessionConfig) => cfg),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, status: "connected" });
    useChatStore.setState({
      activeSessionId: "sub-1",
      activeWorkspaceId: "ws-1",
      sessions: [
        {
          id: "s-main",
          title: "Main",
          assistantId: "",
          createdAt: 1,
          updatedAt: 1,
          pinned: false,
          sessionType: "MAIN",
          depth: 0,
          dispatchedByAutomation: false,
          config: { localTools: [] },
        },
      ],
      activeSubagents: [subSession],
      viewedSubagent: subSession,
      globalConfig: { localTools: [], presetId: "global-p", sandboxMode: "off" },
      workspaceConfigs: {
        "ws-1": {
          effective: { workspaceId: "ws-1", localTools: ["browser"], presetId: "ws-default-p", sandboxMode: "off" },
          overrides: {},
        },
      },
    });

    // resolveEffectiveSessionConfig 必须读取 sub-1 自己的配置而非 ws-1 默认
    const resolved = resolveEffectiveSessionConfig(useChatStore.getState());
    expect(resolved.presetId).toBe("sub-preset");
    expect(resolved.sandboxMode).toBe("strict");
    expect(resolved.localTools).toEqual(["workspace"]);

    render(<SessionToolsTab onStatus={() => {}} />);
    await waitFor(() => {
      expect(screen.getByText("已启用 1 组")).toBeInTheDocument();
    });

    // 勾选 memory -> 必须叠加到 sub-1 的 ["workspace"] 之上并保留 sub-preset/strict
    fireEvent.click(screen.getByRole("switch", { name: "记忆" }));
    await waitFor(() => {
      expect(client.updateSessionConfig).toHaveBeenCalledWith(
        "sub-1",
        expect.objectContaining({
          presetId: "sub-preset",
          sandboxMode: "strict",
          localTools: ["workspace", "memory"],
        }),
      );
    });
    expect(useChatStore.getState().viewedSubagent?.config?.localTools).toEqual(["workspace", "memory"]);
    expect(useChatStore.getState().activeSubagents[0].config?.localTools).toEqual(["workspace", "memory"]);
  });

  it("正反例 [Wave2 P2-1 & P3]：setSessionAssistant 仅回滚目标会话且受 epoch 保护；compressSession 受 epoch/seq/对账保护；SessionToolsTab 切节点不弹假失败提示", async () => {
    // 1) setSessionAssistant 失败仅回滚目标会话 assistantId，保留兄弟会话并发修改
    const setAsstGate = deferred<void>();
    const clientA = {
      listToolCatalog: vi.fn().mockResolvedValue([
        { name: "shell", description: "shell", group: "workspace", source: "LOCAL" },
      ]),
      setSessionAssistant: vi.fn(() => setAsstGate.promise),
      compressSession: vi.fn().mockResolvedValue({ foldedCount: 2, chain: [] }),
      getTimeline: vi.fn().mockResolvedValue({
        messages: [
          {
            id: "u1",
            role: "User",
            parts: [{ type: "text", content: "hi" }],
            slotOrder: 1000,
            versionIndex: 0,
            isSelected: true,
            source: "user",
            createdAt: 1000,
          },
        ],
        versions: { u1: ["u1"] },
      }),
      updateSessionConfig: vi.fn(),
    } as unknown as MioBackendClient;

    useChatStore.setState({
      activeSessionId: "s-a",
      sessions: [
        { id: "s-a", title: "A", assistantId: "asst-orig", createdAt: 1, updatedAt: 1, pinned: false, sessionType: "MAIN", depth: 0, dispatchedByAutomation: false },
        { id: "s-b", title: "B-Orig", assistantId: "", createdAt: 2, updatedAt: 2, pinned: false, sessionType: "MAIN", depth: 0, dispatchedByAutomation: false },
      ],
    });
    const pAsst = useChatStore.getState().setSessionAssistant(clientA, "asst-new");
    useChatStore.setState((s) => ({
      sessions: s.sessions.map((item) => (item.id === "s-b" ? { ...item, title: "B-Renamed" } : item)),
    }));
    setAsstGate.reject(new Error("asst-500"));
    await pAsst;
    expect(useChatStore.getState().sessions.find((s) => s.id === "s-a")?.assistantId).toBe("asst-orig");
    expect(useChatStore.getState().sessions.find((s) => s.id === "s-b")?.title).toBe("B-Renamed");

    // 2) compressSession 跨节点切换时中止回写，不污染新节点
    const compGate = deferred<{ foldedCount: number; chain: [] }>();
    const compClient = {
      compressSession: vi.fn(() => compGate.promise),
      getTimeline: vi.fn(),
    } as unknown as MioBackendClient;
    const pComp = useChatStore.getState().compressSession(compClient);
    useChatStore.getState().resetForNodeSwitch();
    compGate.reject(new Error("stale-compress-err"));
    expect(await pComp).toBeNull();
    expect(useChatStore.getState().bannerError).toBeNull();

    // 3) SessionToolsTab 在保存配置期间切换节点 -> 不得对新节点误报“保存本地工具配置失败”
    const saveGate = deferred<SessionConfig>();
    const clientNode1 = {
      listToolCatalog: vi.fn().mockResolvedValue([
        { name: "shell", description: "shell", group: "workspace", source: "LOCAL" },
      ]),
      updateSessionConfig: vi.fn(() => saveGate.promise),
    } as unknown as MioBackendClient;
    const clientNode2 = {
      listToolCatalog: vi.fn().mockResolvedValue([]),
      updateSessionConfig: vi.fn(),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: clientNode1, status: "connected" });
    useChatStore.setState({
      activeSessionId: "s-node1",
      sessions: [
        { id: "s-node1", title: "N1", assistantId: "", createdAt: 1, updatedAt: 1, pinned: false, sessionType: "MAIN", depth: 0, dispatchedByAutomation: false, config: { localTools: [] } },
      ],
    });
    const onStatus = vi.fn();
    const { rerender } = render(<SessionToolsTab onStatus={onStatus} />);
    await waitFor(() => {
      expect(screen.getByRole("switch", { name: "文件与终端" })).toBeEnabled();
    });
    onStatus.mockClear();

    fireEvent.click(screen.getByRole("switch", { name: "文件与终端" }));
    // 保存尚未返回时切换节点
    useChatStore.getState().resetForNodeSwitch();
    useNodeStore.setState({ client: clientNode2, status: "connected" });
    rerender(<SessionToolsTab onStatus={onStatus} />);
    saveGate.resolve({ localTools: ["workspace"] });
    await Promise.resolve();
    await Promise.resolve();

    const errorCalls = onStatus.mock.calls.filter((call) => Boolean(call[1]));
    expect(errorCalls).toEqual([]);
  });
});

describe("Wave 1 Cluster 6 [P2]: A2uiCard payload byte-size, nesting depth & array length DoS guards", () => {
  it("正例：合法 v0.9 A2UI 载荷正常通过守卫并渲染官方 A2uiSurface 卡片", async () => {
    const validRaw = `<a2ui-json>
[
  {"version":"v0.9","createSurface":{"surfaceId":"card-1","catalogId":"https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
  {"version":"v0.9","updateComponents":{"surfaceId":"card-1","components":[
    {"id":"root","component":"Card","child":"summary"},
    {"id":"summary","component":"Text","text":"Meeting at 10:00 tomorrow."}
  ]}}
]
</a2ui-json>`;

    const parsed = parseA2uiEnvelopes(validRaw);
    expect(parsed.closed).toBe(true);
    expect(parsed.guardBlocked).toBeUndefined();
    expect(parsed.envelopes).toHaveLength(2);

    render(<A2uiCard raw={validRaw} />);
    await waitFor(() => {
      expect(screen.getByText("Meeting at 10:00 tomorrow.")).toBeInTheDocument();
    });
    expect(screen.queryByText(/卡片解析降级/)).not.toBeInTheDocument();
  });

  it("反例：超过 256 KB 体积（含多字节 UTF-8 与流式未闭合）立即拒绝，绝不交给 @a2ui/web_core 解析", async () => {
    const oversizedAscii = `<a2ui-json>{"text":"${"a".repeat(A2UI_MAX_PAYLOAD_BYTES + 64)}"}</a2ui-json>`;
    const resAscii = parseA2uiEnvelopes(oversizedAscii);
    expect(resAscii.guardBlocked).toBe(true);
    expect(resAscii.envelopes).toEqual([]);
    expect(resAscii.error).toContain("256 KB");

    // 90,000 个中文字符（UTF-16 长度 90k < 256k，但 UTF-8 字节数 270k > 256k）同样被精确拦截
    const oversizedUtf8 = `<a2ui-json>{"text":"${"测".repeat(90_000)}"}</a2ui-json>`;
    const resUtf8 = parseA2uiEnvelopes(oversizedUtf8);
    expect(resUtf8.guardBlocked).toBe(true);
    expect(resUtf8.envelopes).toEqual([]);

    // 流式未闭合超限载荷也立即展示降级提示，不死转圈
    const streamingOversized = `<a2ui-json>{"text":"${"b".repeat(A2UI_MAX_PAYLOAD_BYTES + 10)}`;
    render(<A2uiCard raw={streamingOversized} streaming />);
    await waitFor(() => {
      expect(screen.getByText(/卡片解析降级：.*256 KB/)).toBeInTheDocument();
    });
  });

  it("反例：超深 JSON 嵌套（> 32 层）与超长数组（> 512 项）在进入 Zod 校验前即被结构守卫拦截", async () => {
    const deepDepth = A2UI_MAX_NESTING_DEPTH + 10;
    const deepJson = `${'{"a":'.repeat(deepDepth)}1${"}".repeat(deepDepth)}`;
    const deepRaw = `<a2ui-json>${deepJson}</a2ui-json>`;
    const deepParsed = parseA2uiEnvelopes(deepRaw);
    expect(deepParsed.guardBlocked).toBe(true);
    expect(deepParsed.envelopes).toEqual([]);
    expect(deepParsed.error).toContain("嵌套深度");

    const hugeArr = JSON.stringify({ items: Array.from({ length: A2UI_MAX_ARRAY_LENGTH + 50 }, (_, i) => i) });
    const arrRaw = `<a2ui-json>${hugeArr}</a2ui-json>`;
    const arrParsed = parseA2uiEnvelopes(arrRaw);
    expect(arrParsed.guardBlocked).toBe(true);
    expect(arrParsed.envelopes).toEqual([]);
    expect(arrParsed.error).toContain("数组长度");

    render(<A2uiCard raw={deepRaw} />);
    await waitFor(() => {
      expect(screen.getByText(/卡片解析降级：.*嵌套深度/)).toBeInTheDocument();
    });
  });
});

describe("Round 15 modal error propagation & boolean action returns", () => {
  it("SessionMemoryTab renders delete errors inline inside ConfirmDialog and forwards config write errors to onStatus", async () => {
    const fakeClient = {
      listMemoryFiles: vi.fn().mockResolvedValue([
        { name: "note.md", category: "PROFILE", content: "hello", pinned: false, updatedAt: 1 },
      ]),
      listPresets: vi.fn().mockResolvedValue([]),
      deleteMemoryFile: vi.fn().mockRejectedValue(new Error("permission denied")),
      updateSessionConfig: vi.fn().mockRejectedValue(new Error("config write 500")),
      deleteSession: vi.fn().mockRejectedValue(new Error("delete 500")),
      setSessionAssistant: vi.fn().mockRejectedValue(new Error("assistant 500")),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: fakeClient, status: "connected" });
    useChatStore.setState({
      activeSessionId: "s-mem",
      sessions: [
        {
          id: "s-mem",
          title: "Mem",
          assistantId: "",
          createdAt: 1,
          updatedAt: 1,
          pinned: false,
          sessionType: "MAIN",
          depth: 0,
          dispatchedByAutomation: false,
          config: { memoryAutoExtract: false },
        },
      ],
    });

    const onStatus = vi.fn();
    render(
      <SessionMemoryTab workspaceId="ws-1" workspaceName="Workspace 1" onStatus={onStatus} />,
    );
    await waitFor(() => {
      expect(screen.getByText("note.md")).toBeInTheDocument();
    });

    // 1. Delete failure renders inline inside ConfirmDialog instead of disappearing behind backdrop
    fireEvent.click(screen.getByRole("button", { name: "删除记忆" }));
    const confirmBtn = await screen.findByRole("button", { name: "删除" });
    fireEvent.click(confirmBtn);
    await waitFor(() => {
      expect(screen.getByText("permission denied")).toBeInTheDocument();
    });
    expect(screen.getByText("删除工作区记忆？")).toBeInTheDocument();

    // 2. Toggle failure forwards bannerError into modal onStatus
    onStatus.mockClear();
    fireEvent.click(screen.getByRole("switch", { name: "每轮自动提取记忆" }));
    await waitFor(() => {
      expect(onStatus).toHaveBeenCalledWith(null, expect.stringContaining("config write 500"));
    });

    // 3. Store boolean returns surface failure to modal callers
    expect(await useChatStore.getState().deleteSession(fakeClient, "s-mem")).toBe(false);
    expect(await useChatStore.getState().setSessionAssistant(fakeClient, "a-1")).toBe(false);
  });

  it("SessionCompressTab forwards compress failure bannerError into modal onStatus", async () => {
    const fakeClient = {
      compressSession: vi.fn().mockRejectedValue(new Error("compress failed 503")),
      updateSessionConfig: vi.fn().mockRejectedValue(new Error("save compress 500")),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: fakeClient, status: "connected" });
    useChatStore.setState({
      activeSessionId: "s-cmp",
      sessions: [
        {
          id: "s-cmp",
          title: "Cmp",
          assistantId: "",
          createdAt: 1,
          updatedAt: 1,
          pinned: false,
          sessionType: "MAIN",
          depth: 0,
          dispatchedByAutomation: false,
          config: {},
        },
      ],
    });

    const onStatus = vi.fn();
    render(<SessionCompressTab onStatus={onStatus} />);
    fireEvent.click(screen.getByRole("button", { name: "立即压缩" }));
    await waitFor(() => {
      expect(onStatus).toHaveBeenCalledWith(null, expect.stringContaining("compress failed 503"));
    });

    onStatus.mockClear();
    fireEvent.click(screen.getByRole("button", { name: "保存本会话参数" }));
    await waitFor(() => {
      expect(onStatus).toHaveBeenCalledWith(null, expect.stringContaining("save compress 500"));
    });
  });
});

describe("Round 16 pending enqueue, subagent assistant lookup, thinking error & left windowControls fluid ear", () => {
  it("runEnqueueMessage returning false surfaces bannerError and findActiveSession resolves viewedSubagent", async () => {
    const fakeClient = {
      enqueueMessage: vi.fn().mockResolvedValue(false),
      listPendingQueue: vi.fn().mockResolvedValue([]),
      deleteWorkspace: vi.fn().mockRejectedValue(new Error("ws delete failed")),
    } as unknown as MioBackendClient;

    const subSession: ChatSession = {
      id: "sub-1",
      title: "Subagent 1",
      assistantId: "asst-sub",
      createdAt: 1,
      updatedAt: 1,
      pinned: false,
      sessionType: "SUBAGENT",
      depth: 1,
      dispatchedByAutomation: false,
      config: {},
    };
    useNodeStore.setState({ client: fakeClient, status: "connected" });
    useChatStore.setState({
      activeSessionId: "sub-1",
      sessions: [],
      viewedSubagent: subSession,
      assistants: [{ id: "asst-sub", name: "子代理角色" } as never],
    });

    expect(findActiveSession(useChatStore.getState())?.assistantId).toBe("asst-sub");

    const ok = await useChatStore.getState().enqueueMessage(fakeClient, [{ type: "text", content: "hi" }]);
    expect(ok).toBe(false);
    expect(useChatStore.getState().bannerError).toContain("排队发送失败");

    const wsErr = await useChatStore.getState().deleteWorkspace(fakeClient, "ws-1");
    expect(wsErr).toContain("ws delete failed");
  });

  it("SessionConfigModal thinking tab displays error when onChangeThinking fails and macOS left ear fits controls", async () => {
    const fakeClient = {} as MioBackendClient;
    useNodeStore.setState({ client: fakeClient, status: "connected" });
    useChatStore.setState({ bannerError: "思考档位保存失败 500" });

    render(
      <SessionConfigModal
        openTab="thinking"
        onChangeTab={() => {}}
        workspaceId="ws-1"
        workspaceName="WS"
        thinkingLevels={[
          { label: "关闭", value: "off" },
          { label: "高", value: "high" },
        ]}
        thinkingIndex={0}
        onChangeThinking={async () => false}
      />,
    );
    fireEvent.click(screen.getByRole("option", { name: "高" }));
    await waitFor(() => {
      expect(screen.getByText("思考档位保存失败 500")).toBeInTheDocument();
    });

    // macOS windowControlsSide === "left" reserves heavy ear floor on leftEarWidth at 800/960/1050px
    const f800 = computeWindowFluid(800, "left");
    const f960 = computeWindowFluid(960, "left");
    expect(f800.leftEarWidth).toBeGreaterThanOrEqual(275);
    expect(f800.leftEarWidth + f800.rightEarWidth + f800.curveWidth * 2).toBeLessThan(800 - 200);
    expect(f960.leftEarWidth).toBeGreaterThanOrEqual(300);
    expect(f960.leftEarWidth + f960.rightEarWidth + f960.curveWidth * 2).toBeLessThan(960 - 200);
  });

  it("SessionBindingTab renders subagent bound assistant instead of falling back to main sessions only", async () => {
    const fakeClient = {
      listAssistants: vi.fn().mockResolvedValue([{ id: "asst-sub", name: "子代理角色" }]),
      listPresets: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      listRegexScripts: vi.fn().mockResolvedValue([]),
      listKnowledgeBases: vi.fn().mockResolvedValue([]),
      listContainers: vi.fn().mockResolvedValue([]),
      listImageProfiles: vi.fn().mockResolvedValue([]),
      listVideoProfiles: vi.fn().mockResolvedValue([]),
      getWorkspaceHooks: vi.fn().mockResolvedValue({ exists: false, trusted: false, hooks: [] }),
      getWorkspaceProjectSkills: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: fakeClient, status: "connected" });
    useChatStore.setState({
      activeSessionId: "sub-2",
      sessions: [],
      viewedSubagent: {
        id: "sub-2",
        title: "Sub 2",
        assistantId: "asst-sub",
        createdAt: 1,
        updatedAt: 1,
        pinned: false,
        sessionType: "SUBAGENT",
        depth: 1,
        dispatchedByAutomation: false,
        config: {},
      },
      assistants: [{ id: "asst-sub", name: "子代理角色" } as never],
    });

    render(<SessionBindingTab onStatus={() => {}} />);
    await waitFor(() => {
      expect(screen.getByText("子代理角色")).toBeInTheDocument();
    });
  });

  it("Round 17: stopSession clears stale generatingSessions on false, selectModel updates viewedSubagent, and sendMessage returns false on rejection", async () => {
    const fakeClient = {
      stopSession: vi.fn().mockResolvedValue(false),
      chooseModel: vi.fn().mockResolvedValue(undefined),
      updateSelection: vi.fn().mockResolvedValue(undefined),
      sendMessage: vi.fn().mockResolvedValue({ accepted: false, message: "session busy" }),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: fakeClient, status: "connected" });
    useChatStore.setState({
      activeSessionId: "sub-r17",
      selectedModelId: "m-1",
      models: [
        { id: "m-1", wireId: "gpt-4o", name: "GPT-4o", providerId: "p1", type: "CHAT" } as never,
        { id: "m-2", wireId: "claude", name: "Claude", providerId: "p1", type: "CHAT" } as never,
      ],
      sessions: [],
      activeSubagents: [
        {
          id: "sub-r17",
          title: "Sub R17",
          assistantId: "asst-1",
          modelId: "m-1",
          createdAt: 1,
          updatedAt: 1,
          pinned: false,
          sessionType: "SUBAGENT",
          depth: 1,
          dispatchedByAutomation: false,
          config: {},
        },
      ],
      viewedSubagent: {
        id: "sub-r17",
        title: "Sub R17",
        assistantId: "asst-1",
        modelId: "m-1",
        createdAt: 1,
        updatedAt: 1,
        pinned: false,
        sessionType: "SUBAGENT",
        depth: 1,
        dispatchedByAutomation: false,
        config: {},
      },
      generatingSessions: { "sub-r17": true },
    });

    // 1. selectModel patches viewedSubagent and activeSubagents so reconnect never reverts modelId
    await useChatStore.getState().selectModel(fakeClient, "m-2");
    expect(useChatStore.getState().viewedSubagent?.modelId).toBe("m-2");
    expect(useChatStore.getState().activeSubagents[0]?.modelId).toBe("m-2");
    expect(fakeClient.chooseModel).toHaveBeenCalledWith("sub-r17", "asst-1", "m-2");

    // 2. stopSession returning false clears stale generatingSessions[sid]
    const stoppedOk = await useChatStore.getState().stopSession(fakeClient, "sub-r17");
    expect(stoppedOk).toBe(true);
    expect(useChatStore.getState().generatingSessions["sub-r17"]).toBeUndefined();

    // 3. sendMessage returning accepted: false resolves to false with bannerError populated
    const sentOk = await useChatStore.getState().sendMessage(fakeClient, "hello");
    expect(sentOk).toBe(false);
    expect(useChatStore.getState().bannerError).toContain("session busy");
  });
});
