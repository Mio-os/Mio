import fs from "node:fs";
import path from "node:path";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { HttpMioClient } from "@/api/httpMioClient";
import type { MioBackendClient } from "@/api/mioClient";
import type { Assistant } from "@/api/types";
import {
  Button,
  ButtonLabel,
  EmptyState,
  EntityIcon,
  ModelBrandIcon,
  modelFallbackLetter,
  resolveProviderBrandAsset,
  type ButtonVariant,
} from "@/designsystem";
import { AssistantsSection } from "@/features/assistant/AssistantsSection";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { PetBehaviorEngine } from "@/features/pets/core/petBehaviorEngine";
import { PreferencesSection } from "@/features/settings/PreferencesSection";
import { PluginsSection } from "@/features/tools/PluginsSection";
import { ToolsHubSection } from "@/features/tools/ToolsHubSection";
import { SETTINGS_ROUTE_TREE } from "@/shell/routeRegistry";
import { SettingsPage } from "@/shell/SettingsPage";
import { hasUploadedAssistantAvatar } from "@/shared/media/assistantAvatar";
import { useChatStore } from "@/store/chatStore";
import { mergeCommittedMessage, shouldClearLiveReplyOnCommit } from "@/store/chatTimelineMerge";
import { useFlowTapStore } from "@/store/flowTapStore";
import { SETTINGS_NAV_DEFAULT_W, SETTINGS_NAV_MIN_W, useLayoutStore } from "@/store/layoutStore";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

describe("过夜全量 UI 缺陷根治回归测试（Sweep A/B/C）", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    useNodeStore.setState({ client: null });
  });

  it("插件运行态接口返回对象字典 {} 或键值对时正确归一化为数组，插件页不再触发 statuses is not iterable", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.endsWith("/api/v1/plugins/runtime-status")) {
        return new Response(
          JSON.stringify({
            "demo.clock": { state: "RUNNING", detail: "ok", lastActivityAt: 1700000000000 },
          }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        );
      }
      return new Response(JSON.stringify({ plugins: [], broken: [] }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    });

    const client = new HttpMioClient("http://127.0.0.1:18765", "tok");
    const statuses = await client.listPluginRuntimeStatuses();
    expect(statuses).toEqual([
      {
        pluginId: "demo.clock",
        state: "RUNNING",
        detail: "ok",
        lastActivityAt: 1700000000000,
      },
    ]);

    // 空对象 {} 同样安全归一并渲染空态，无任何红色报错横幅
    const fetchSpy = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.endsWith("/api/v1/plugins/runtime-status")) {
        return new Response("{}", { status: 200, headers: { "Content-Type": "application/json" } });
      }
      return new Response(JSON.stringify({ plugins: [], broken: [] }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    });

    useNodeStore.setState({ client });
    render(<PluginsSection createSignal={0} />);
    await waitFor(() => {
      expect(fetchSpy.mock.calls.length).toBeGreaterThanOrEqual(2);
      expect(screen.getAllByText("暂无")).toHaveLength(1);
    });
    expect(screen.queryByText(/not iterable/i)).toBeNull();
  });

  it("默认角色卡单字头像（如「默」）不误判为已上传图片，零 404 请求且编辑弹窗不误显「清除」按钮", async () => {
    expect(hasUploadedAssistantAvatar("")).toBe(false);
    expect(hasUploadedAssistantAvatar("默")).toBe(false);
    expect(hasUploadedAssistantAvatar("🤖")).toBe(false);
    expect(hasUploadedAssistantAvatar("avatars/a1.png")).toBe(true);
    expect(hasUploadedAssistantAvatar("avatar.webp")).toBe(true);
    expect(hasUploadedAssistantAvatar("https://cdn.example.com/a.png")).toBe(true);
    expect(hasUploadedAssistantAvatar("data:image/png;base64,abc")).toBe(true);

    const fetchAvatar = vi.fn().mockRejectedValue(new Error("HTTP 404"));
    const defaultAssistant: Assistant = {
      id: "a1",
      name: "默认助手",
      avatar: "默",
      description: "",
      personality: "",
      scenario: "",
      firstMessage: "",
      mesExamples: "",
    };
    const mockClient = {
      listAssistants: vi.fn().mockResolvedValue([defaultAssistant]),
      fetchAssistantAvatarBlob: fetchAvatar,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "test-node" });
    render(<AssistantsSection createSignal={0} />);

    await waitFor(() => {
      expect(screen.getByText("未配置头像（默认首字徽章）")).toBeTruthy();
    });
    expect(screen.queryByText("清除")).toBeNull();
    expect(screen.queryByText(/mesExamples/)).toBeNull();
    expect(fetchAvatar).not.toHaveBeenCalled();
  });

  it("NVIDIA NIM / NV / 英伟达 确定性命中英伟达品牌图标，全站按钮统一防竖排换行", () => {
    expect(resolveProviderBrandAsset("NVIDIA NIM")?.file).toBe("nvidia-color.svg");
    expect(resolveProviderBrandAsset("NV")?.file).toBe("nvidia-color.svg");
    expect(resolveProviderBrandAsset("英伟达")?.file).toBe("nvidia-color.svg");

    const controlsCss = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/core/styles/controls.css"),
      "utf8",
    );
    const mioBtnRule = controlsCss.match(/\.mio-btn\s*\{[^}]*\}/)?.[0] ?? "";
    expect(mioBtnRule).toContain("flex-shrink: 0;");
    expect(mioBtnRule).toContain("white-space: nowrap;");

    const variants: readonly ButtonVariant[] = ["primary", "secondary", "ghost", "danger", "danger-solid"];
    for (const v of variants) {
      const { container, unmount } = render(<Button variant={v}>检索</Button>);
      const btn = container.querySelector("button");
      expect(btn?.className).toContain("mio-btn");
      unmount();
    }
    const labelView = render(<ButtonLabel variant="secondary">上传</ButtonLabel>);
    const lbl = labelView.container.querySelector("label");
    expect(lbl?.className).toContain("mio-btn");
    labelView.unmount();

    // 统一空态组件默认在气泡容器内上下左右双轴居中
    const empty = render(<EmptyState />);
    const emptyEl = empty.getByText("暂无");
    expect(emptyEl.className).toContain("items-center");
    expect(emptyEl.className).toContain("justify-center");
    expect(emptyEl.className).toContain("text-center");
    expect(emptyEl.className).toContain("w-full");
  });

  it("桌宠物理引擎避让 54px 顶部导航区且初始落点位于悬浮输入舱上方", () => {
    const engine = new PetBehaviorEngine(() => 0.5);
    engine.configure({
      viewW: 1280,
      viewH: 800,
      size: 148,
      autoRoam: true,
      hasClimbClip: false,
      hasPeekClip: false,
      insets: { left: 0.12, top: 0.12, right: 0.12, bottom: 0.08 },
      keepPosition: false,
      initialPosition: null,
      nowMs: 1000,
    });
    const initial = engine.snapshot();
    // 顶部不得侵入顶栏，底部初始位置高于输入舱
    expect(initial.y).toBeGreaterThanOrEqual(54 - 148 * 0.12);
    expect(initial.y).toBeLessThanOrEqual(800 - 148 - 90);

    // 即使拖到窗口最顶边，也被约束在顶栏下方
    engine.beginDrag();
    engine.moveDrag(500, -100, 0);
    const clamped = engine.snapshot();
    expect(clamped.y).toBeGreaterThanOrEqual(54 - 148 * 0.12 - 0.5);
  });

  it("单轨重新生成落库时原位替换并截断下游旧气泡，首条用户消息落库收口全版本映射", () => {
    const u1 = { id: "u1", role: "User" as const, parts: [{ type: "text" as const, content: "hi" }], createdAt: 1 };
    const a1 = { id: "a1", role: "Assistant" as const, parts: [{ type: "text" as const, content: "v1" }], createdAt: 2 };
    const u2 = { id: "u2", role: "User" as const, parts: [{ type: "text" as const, content: "next" }], createdAt: 3 };
    const a2 = { id: "a2", role: "Assistant" as const, parts: [{ type: "text" as const, content: "v2" }], createdAt: 4 };

    // 场景 1：单轨中段重新生成 a1 -> a1_v2，原位替换并截断其后的 u2 / a2，且版本全收口单元素
    const midRes = mergeCommittedMessage(
      [u1, a1, u2, a2],
      {},
      { ...a1, id: "a1_v2", parts: [{ type: "text", content: "v1-regen" }] },
      "reply-regen-1",
      ["a1_v2"],
      "a1",
    );
    expect(midRes.messages.map((m) => m.id)).toEqual(["u1", "a1_v2"]);
    expect(midRes.versions["a1_v2"]).toEqual(["a1_v2"]);
    expect(midRes.versions["u1"]).toEqual(["u1"]);
    expect(
      shouldClearLiveReplyOnCommit(
        { replyId: "reply-regen-1", replacingMessageId: "a1" },
        "a1_v2",
        "reply-regen-1",
        midRes.siblingIds,
      ),
    ).toBe(true);

    // 场景 2：尾部消息重新生成且 SSE replyId 与最终库 id 不同，仍通过 replacingMessageId 原位去重
    const tailRes = mergeCommittedMessage(
      [u1, a1],
      { a1: ["a1"] },
      { ...a1, id: "db-a1-v2", parts: [{ type: "text", content: "v2-tail" }] },
      null,
      ["db-a1-v2"],
      "a1",
    );
    expect(tailRes.messages.map((m) => m.id)).toEqual(["u1", "db-a1-v2"]);
    expect(
      shouldClearLiveReplyOnCommit(
        { replyId: "client-reply-99", replacingMessageId: "a1" },
        "db-a1-v2",
        null,
        tailRes.siblingIds,
      ),
    ).toBe(true);
  });

  it("多节点断开与 SSE 心跳恢复、display_parts_delta 重复 rev 帧去重严格生效", () => {
    // 1) 断开节点自动重置 chatStore / flowTapStore / pageCacheStore，即使 localStorage 存有 SWR 快照也不残留旧用量
    const activeId = useNodeStore.getState().activeNodeId || "node-a";
    localStorage.setItem(
      `mio.desktop.swr.usage.v1:${activeId}`,
      JSON.stringify({ total: { promptTokens: 999, completionTokens: 111 } }),
    );
    usePageCacheStore.getState().switchNode(activeId);
    expect(usePageCacheStore.getState().usageStats).not.toBeNull();
    useChatStore.setState({
      activeSessionId: "s-node-a",
      messages: [{ id: "m1", role: "User", parts: [{ type: "text", content: "old" }], createdAt: 1 }],
    });
    useFlowTapStore.setState({ error: "old-err", recentFlows: [{ flowId: "f1", from: "client", to: "llm", phase: "ok", label: "x", ts: 1 }] });
    useNodeStore.setState({ status: "connected", error: "事件流异常：临时断线" });

    // 心跳到达自动清除已恢复的临时 SSE 报错
    useNodeStore.getState().setHeartbeat(1700000001000);
    expect(useNodeStore.getState().error).toBeNull();

    // 手动断开即刻清零所有节点域 Store（含主页 SWR 用量缓存）
    useNodeStore.getState().disconnect();
    expect(useNodeStore.getState().client).toBeNull();
    expect(useChatStore.getState().activeSessionId).toBeNull();
    expect(useChatStore.getState().messages).toHaveLength(0);
    expect(useFlowTapStore.getState().recentFlows).toHaveLength(0);
    expect(useFlowTapStore.getState().error).toBeNull();
    expect(usePageCacheStore.getState().usageStats).toBeNull();
    expect(usePageCacheStore.getState().nodeId).toBe("");
    localStorage.removeItem(`mio.desktop.swr.usage.v1:${activeId}`);

    // 2) display_parts_delta 重复 rev <= liveReply.rev 帧必须丢弃，不重复拼接正文
    useChatStore.setState({
      activeSessionId: "s-dedupe",
      liveReply: {
        sessionId: "s-dedupe",
        replyId: "r1",
        parts: [{ type: "text", content: "Hello" }],
        rev: 5,
        startedAt: 1000,
      },
    });
    useChatStore.getState().handleServerEvent(
      null,
      {
        seq: 10,
        timestampMs: 2000,
        event: {
          type: "display_parts_delta",
          sessionId: "s-dedupe",
          replyId: "r1",
          rev: 5,
          baseRev: 4,
          ops: [{ type: "append_text", index: 0, delta: "Hello" }],
        },
      },
      () => {},
    );
    expect(useChatStore.getState().liveReply?.parts).toEqual([{ type: "text", content: "Hello" }]);
  });

  it("getUsageStats 附带本机 tzOffsetMinutes，且进入具体模型编辑页时隐藏顶栏新建提供商按钮", async () => {
    const fetchSpy = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify({ total: { promptTokens: 1 } }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      }),
    );
    const httpClient = new HttpMioClient("http://127.0.0.1:18765", "tok");
    await httpClient.getUsageStats();
    const expectedOffset = -new Date().getTimezoneOffset() || 0;
    expect(String(fetchSpy.mock.calls[0]?.[0])).toContain(
      `/api/v1/stats/usage?tzOffsetMinutes=${expectedOffset}`,
    );

    const mockClient = {
      listProviders: vi.fn().mockResolvedValue([
        {
          id: "p1",
          name: "NVIDIA",
          type: "OpenAI",
          baseUrl: "https://integrate.api.nvidia.com/v1",
          apiKey: "",
          enabled: true,
          kind: "MODEL",
        },
      ]),
      listModels: vi.fn().mockResolvedValue([
        {
          id: "m1",
          wireId: "nvidia/nemotron-3.5-super-vl-120b-a12b",
          name: "Nemotron 3.5",
          providerId: "p1",
          providerName: "NVIDIA",
          type: "CHAT",
        },
      ]),
    } as unknown as MioBackendClient;

    useNavStore.setState({ settingsSection: "providers", settingsSubTab: "general" });
    useNodeStore.setState({ client: mockClient, activeNodeId: "n1" });
    render(<SettingsPage onConnect={() => {}} />);

    await waitFor(() =>
      expect(screen.getByRole("button", { name: "新建通用模型提供商" })).toBeInTheDocument(),
    );
    await waitFor(() => expect(screen.getByRole("tab", { name: "模型列表" })).toBeInTheDocument());
    fireEvent.click(screen.getByRole("tab", { name: "模型列表" }));

    await waitFor(() => expect(screen.getByText("Nemotron 3.5")).toBeInTheDocument());
    fireEvent.click(screen.getByText("Nemotron 3.5"));

    await waitFor(() =>
      expect(screen.queryByRole("button", { name: "新建通用模型提供商" })).not.toBeInTheDocument(),
    );
    fireEvent.click(screen.getByRole("button", { name: /返回/ }));
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "新建通用模型提供商" })).toBeInTheDocument(),
    );
  });

  it("设置路由树严格保持安卓 5 大顶层分组且深度 ≤ 2，通用设置精炼收口为偏好设置与全局配置", () => {
    expect(SETTINGS_ROUTE_TREE.map((g) => g.label)).toEqual([
      "通用设置",
      "服务配置",
      "功能配置",
      "应用数据",
      "功能调试",
    ]);
    expect(SETTINGS_ROUTE_TREE[0]?.children?.[0]?.label).toBe("偏好设置");
    expect(SETTINGS_ROUTE_TREE[0]?.children?.[0]?.section).toBe("preferences");
    expect(SETTINGS_ROUTE_TREE[0]?.children?.[1]?.label).toBe("全局配置");
    expect(SETTINGS_ROUTE_TREE[1]?.children?.some((c) => c.label === "助手")).toBe(true);
    expect(SETTINGS_ROUTE_TREE[2]?.children?.[0]?.label).toBe("工具集合");

    // 严禁任何三级 children 嵌套
    for (const group of SETTINGS_ROUTE_TREE) {
      for (const child of group.children ?? []) {
        expect(child.children).toBeUndefined();
      }
    }
  });

  it("偏好设置收口为 3 栏（外观/聊天/通用与布局），UI 风格与外置主题配色层次分明且零弹窗", async () => {
    useNavStore.setState({ settingsSection: "preferences", settingsSubTab: null });
    const { container } = render(<PreferencesSection />);

    for (const label of ["外观", "聊天", "通用与布局"]) {
      expect(screen.getByRole("tab", { name: label })).toBeInTheDocument();
    }
    expect(screen.queryByRole("tab", { name: "调试" })).not.toBeInTheDocument();
    expect(screen.getByText("UI 风格")).toBeInTheDocument();
    expect(screen.getByText("Mio 流体画框")).toBeInTheDocument();
    expect(screen.getByText("主题配色")).toBeInTheDocument();
    expect(screen.getByText("文字墨水")).toBeInTheDocument();
    expect(screen.getByText("聊天背景")).toBeInTheDocument();
    expect(screen.getByText("字体排版")).toBeInTheDocument();

    // 顶部分段栏保持纯净，新建配色按钮就近位于外置「我的配色」小节旁
    const tablist = screen.getAllByRole("tablist")[0];
    expect(tablist.parentElement?.querySelector("button[aria-label='新建配色']")).toBeNull();

    const createColorBtn = screen.getByRole("button", { name: "新建配色" });
    expect(createColorBtn).toBeInTheDocument();
    fireEvent.click(createColorBtn);

    await waitFor(() => expect(screen.getByText("种子颜色（Google M3 HCT）")).toBeInTheDocument());
    expect(container.querySelector(".mio-modal-backdrop")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "返回外观" }));
    await waitFor(() =>
      expect(screen.queryByText("种子颜色（Google M3 HCT）")).not.toBeInTheDocument(),
    );

    // 0.0.2：气泡与头像涌动已升格为 OS 自治微调参数，聊天页保留通用展示项（如「显示用户头像」）
    fireEvent.click(screen.getByRole("tab", { name: "聊天" }));
    await waitFor(() => expect(screen.getByText("显示用户头像")).toBeInTheDocument());
    expect(screen.queryByText("消息生成时的头像涌动")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("tab", { name: "通用与布局" }));
    await waitFor(() => expect(screen.getByText("颜色模式")).toBeInTheDocument());
    expect(screen.getByText("启动默认打开页面")).toBeInTheDocument();
    expect(screen.getByText("桌面版面宽距")).toBeInTheDocument();
  });

  it("设置侧边栏支持一键收折为极简图标窄条，窄条内可直接切换分组与二级页", async () => {
    useNavStore.setState({ settingsSection: "preferences", settingsSubTab: null });
    render(<SettingsPage onConnect={() => {}} />);

    const nav = screen.getByRole("navigation", { name: "设置导航" });
    expect(nav.getAttribute("data-collapsed")).toBe("false");

    fireEvent.click(screen.getByRole("button", { name: "收起设置导航" }));
    await waitFor(() =>
      expect(
        screen.getByRole("navigation", { name: "设置导航" }).getAttribute("data-collapsed"),
      ).toBe("true"),
    );

    // 窄条态点击当前分组下的二级图标「全局配置」可直接切换
    fireEvent.click(screen.getByRole("button", { name: "全局配置" }));
    await waitFor(() => expect(useNavStore.getState().settingsSection).toBe("global_config"));

    // 窄条态点击其他顶层分组「服务配置」自动进入其首个二级页「服务器节点」
    fireEvent.click(screen.getByRole("button", { name: "服务配置" }));
    await waitFor(() => expect(useNavStore.getState().settingsSection).toBe("nodes"));

    // 再次展开回完整树形目录
    fireEvent.click(screen.getByRole("button", { name: "展开设置导航" }));
    await waitFor(() =>
      expect(
        screen.getByRole("navigation", { name: "设置导航" }).getAttribute("data-collapsed"),
      ).toBe("false"),
    );
  });

  it("工具集合 4 大分段均在右侧二次分栏（左可选列表 + 右主工作区），零弹窗切换", async () => {
    const mockClient = {
      listToolCatalog: vi.fn().mockResolvedValue([
        {
          name: "read_file",
          group: "workspace",
          description: "读取文件",
          source: "LOCAL",
        },
      ]),
      getToolDescriptions: vi.fn().mockResolvedValue({}),
      getToolSettings: vi.fn().mockResolvedValue({
        disabledGroups: [],
        toolDescOverrides: {},
        mcpLongTaskServerIds: [],
      }),
      listMcpServers: vi.fn().mockResolvedValue([]),
      getMcpRuntimeSnapshot: vi.fn().mockResolvedValue({
        connectionStates: {},
        serverStatuses: {},
        cachedToolCounts: {},
        cachedTools: [],
      }),
      getMcpOAuthState: vi.fn().mockResolvedValue({ authorizedServerIds: [] }),
      getWebSearchSettings: vi.fn().mockResolvedValue({ services: [] }),
      listPlugins: vi.fn().mockResolvedValue([]),
      listPluginRuntimeStatuses: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    useNavStore.setState({ settingsSection: "tools", settingsSubTab: null });
    useNodeStore.setState({
      client: mockClient,
      activeNodeId: "n-tools",
      serverInfo: {
        name: "mio",
        version: "1.0",
        capabilities: ["web_search", "plugins"],
      } as never,
    });
    const onCreateLabelChange = vi.fn();
    const { rerender } = render(
      <ToolsHubSection createSignal={0} onCreateLabelChange={onCreateLabelChange} />,
    );

    // 1:1 对齐安卓三源结构：顶部分段仅有本地工具 / MCP 服务 / 插件管理，严禁割裂出独立「联网搜索」顶栏
    for (const label of ["本地工具", "MCP 服务", "插件管理"]) {
      expect(screen.getByRole("tab", { name: label })).toBeInTheDocument();
    }
    expect(screen.queryByRole("tab", { name: "联网搜索" })).not.toBeInTheDocument();

    // 默认落于「搜索 → 网络搜索」分组，支持在「已注册工具 / 搜索服务」间切换
    await waitFor(() => expect(screen.getByRole("tab", { name: "搜索服务" })).toBeInTheDocument());
    fireEvent.click(screen.getByRole("tab", { name: "搜索服务" }));
    await waitFor(() => expect(screen.getByRole("button", { name: "新建搜索引擎" })).toBeInTheDocument());

    await waitFor(() => expect(screen.getAllByText("文件与终端").length).toBeGreaterThan(0));
    fireEvent.click(screen.getByRole("button", { name: /文件与终端/ }));
    await waitFor(() => expect(screen.getByText("read_file")).toBeInTheDocument());
    expect(onCreateLabelChange).toHaveBeenLastCalledWith(null);

    // 列表为空时自动收拢为单一空态画布（仅 1 个「暂无」，杜绝左右双空箱）
    fireEvent.click(screen.getByRole("tab", { name: "MCP 服务" }));
    await waitFor(() => expect(screen.getAllByText("暂无")).toHaveLength(1));
    expect(screen.queryByText("MCP 服务（0）")).not.toBeInTheDocument();
    expect(onCreateLabelChange).toHaveBeenLastCalledWith("新建 MCP 服务");

    // 空态下触发新建：自动收起左空箱，直接铺开新建表单
    rerender(<ToolsHubSection createSignal={1} onCreateLabelChange={onCreateLabelChange} />);
    await waitFor(() => expect(screen.getByText("新建 MCP 服务")).toBeInTheDocument());
    expect(screen.queryByText("暂无")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("tab", { name: "插件管理" }));
    await waitFor(() => expect(screen.getAllByText("暂无")).toHaveLength(1));
    expect(onCreateLabelChange).toHaveBeenLastCalledWith("安装插件");
  });

  it("页面内容宽距与设置侧边栏宽度支持动态拖拽调整、CSS 变量同步与一键复位", () => {
    const store = useLayoutStore.getState();
    store.setPageColumnWidth(1360);
    expect(useLayoutStore.getState().pageColumnWidth).toBe(1360);
    expect(document.documentElement.style.getPropertyValue("--mio-page-column")).toBe(
      "min(100%, 1360px)",
    );

    store.resetPageColumnWidth();
    expect(useLayoutStore.getState().pageColumnWidth).toBeNull();
    expect(document.documentElement.style.getPropertyValue("--mio-page-column")).toBe("");

    store.setSettingsNavWidth(280);
    expect(useLayoutStore.getState().settingsNavWidth).toBe(280);
    store.setSettingsNavWidth(50);
    expect(useLayoutStore.getState().settingsNavWidth).toBe(SETTINGS_NAV_MIN_W);
    store.resetSettingsNavWidth();
    expect(useLayoutStore.getState().settingsNavWidth).toBe(SETTINGS_NAV_DEFAULT_W);
  });

  it("未匹配品牌 SVG 的模型回落安卓同款首字图标，思考折叠透明融入气泡，工具间隙展示尾部等待响应态", () => {
    expect(modelFallbackLetter("org/custom-llm-7b", "org/custom-llm-7b")).toBe("C");
    expect(modelFallbackLetter("provider/极速模型", "极速模型")).toBe("极");

    const { container: iconContainer } = render(
      <>
        <ModelBrandIcon wireId="acme/zeta-9b" name="zeta-9b" />
        <EntityIcon name="zeta-9b" brandType="model" modelWireId="acme/zeta-9b" size={24} />
      </>,
    );
    expect(iconContainer.querySelectorAll("svg")).toHaveLength(0);
    expect(screen.getAllByText("Z")).toHaveLength(2);

    const { container: bubbleContainer } = render(
      <MessageBubble
        message={{
          id: "live-1",
          role: "Assistant",
          parts: [
            { type: "thinking", content: "先查一下目录", createdAt: 1000, finishedAt: 2200 },
            { type: "tool", name: "list_files", content: "ok", running: false },
          ],
          createdAt: 1000,
        }}
        modelLabel="zeta-9b"
        modelWireId="acme/zeta-9b"
        streaming
        liveView={{ phase: "WAITING" }}
      />,
    );
    // 思考折叠零独立嵌套底色盒
    expect(bubbleContainer.querySelector(".mio-slot-thinking")).toBeNull();
    // 工具完成等下一轮模型响应时，底部清晰显示「等待模型响应…」
    expect(screen.getByText("等待模型响应…")).toBeInTheDocument();
  });
});
