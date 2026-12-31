import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { BUILTIN_PRESET_ID, type TavernPreset } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatSession, SessionConfig } from "@/api/types";
import { ChatTopBarRightActions } from "@/features/chat/ChatTopBarActions";
import { ConfigBoxPopover } from "@/features/chat/composer/ConfigBoxPopover";
import { SessionBindingTab } from "@/features/chat/composer/sessionConfig/SessionBindingTab";
import { GlobalConfigSection } from "@/features/settings/GlobalConfigSection";
import {
  buildPresetSelectOptions,
  formatBindingSummary,
  resolveEffectivePresetId,
} from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

describe("Task 5 强制预设（BUILTIN_PRESET_ID）选择器与顶栏绑定摘要对齐", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    usePageCacheStore.getState().switchNode("n-mandatory-preset");
    useNavStore.setState({ chatTopPopover: null });
    useChatStore.getState().resetForNodeSwitch();
  });

  it("纯函数：resolveEffectivePresetId / buildPresetSelectOptions / formatBindingSummary 恒非空且永不展示未绑定", () => {
    expect(BUILTIN_PRESET_ID).toBe("builtin_default");
    expect(resolveEffectivePresetId(undefined)).toBe(BUILTIN_PRESET_ID);
    expect(resolveEffectivePresetId(null)).toBe(BUILTIN_PRESET_ID);
    expect(resolveEffectivePresetId("")).toBe(BUILTIN_PRESET_ID);
    expect(resolveEffectivePresetId("   ")).toBe(BUILTIN_PRESET_ID);
    expect(resolveEffectivePresetId(" custom-1 ")).toBe("custom-1");

    // 预设列表尚未加载时兜底包含 builtin_default -> 默认预设，绝无 value=""
    const fallbackOpts = buildPresetSelectOptions([], "");
    expect(fallbackOpts).toEqual([{ value: BUILTIN_PRESET_ID, label: "默认预设" }]);
    expect(fallbackOpts.some((o) => o.value === "")).toBe(false);

    // 预设列表已加载时按真实名称展示，无空选项
    const loadedPresets: TavernPreset[] = [
      { id: BUILTIN_PRESET_ID, name: "默认预设", squashSystemMessages: false, entries: [] },
      { id: "p-code", name: "深度编码", squashSystemMessages: false, entries: [] },
    ];
    const loadedOpts = buildPresetSelectOptions(loadedPresets, "p-code");
    expect(loadedOpts).toEqual([
      { value: BUILTIN_PRESET_ID, label: "默认预设" },
      { value: "p-code", label: "深度编码" },
    ]);
    expect(loadedOpts.some((o) => o.value === "")).toBe(false);

    // bindingSummary 各类组合均正确且永不返回「未绑定」
    expect(formatBindingSummary({ presetId: "", presets: [] })).toBe("默认预设");
    expect(formatBindingSummary({ presetId: BUILTIN_PRESET_ID, presets: loadedPresets })).toBe(
      "默认预设",
    );
    expect(
      formatBindingSummary({
        assistantName: "助手名",
        presetId: BUILTIN_PRESET_ID,
        presets: loadedPresets,
      }),
    ).toBe("助手名 · 默认预设");
    expect(
      formatBindingSummary({
        assistantName: "助手名",
        presetId: "p-code",
        presets: loadedPresets,
      }),
    ).toBe("助手名 · 深度编码");
    expect(formatBindingSummary({ presetId: "p-code", presets: [] })).toBe("已绑定预设");
    expect(formatBindingSummary({ assistantName: "助手名", presetId: "p-code", presets: [] })).toBe(
      "助手名 · 已绑定预设",
    );
  });

  it("GlobalConfigSection 预设选择器默认选中 builtin_default、无空项/未绑定、且助手仍保持可选", async () => {
    const updateGlobalConfig = vi.fn().mockImplementation(async (next: SessionConfig) => next);
    const client = {
      getGlobalConfig: vi.fn().mockResolvedValue({ presetId: "" }),
      updateGlobalConfig,
      listModels: vi.fn().mockResolvedValue([]),
      listAssistants: vi.fn().mockResolvedValue([
        { id: "a-1", name: "测试助手", systemPrompt: "", isDefault: false },
      ]),
      listPresets: vi.fn().mockResolvedValue([
        { id: BUILTIN_PRESET_ID, name: "默认预设", squashSystemMessages: false, entries: [] },
        { id: "p-code", name: "深度编码", squashSystemMessages: false, entries: [] },
      ]),
      listKnowledgeBases: vi.fn().mockResolvedValue([]),
      listContainers: vi.fn().mockResolvedValue([]),
      listImageProfiles: vi.fn().mockResolvedValue([]),
      listVideoProfiles: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      listRegexScripts: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-mandatory-preset" });
    render(<GlobalConfigSection />);

    const presetTrigger = await screen.findByRole("combobox", { name: "默认提示预设" });
    await waitFor(() => expect(presetTrigger).toHaveTextContent("默认预设"));

    fireEvent.click(presetTrigger);
    const options = screen.getAllByRole("option");
    expect(options.map((el) => el.getAttribute("data-value"))).toEqual([
      BUILTIN_PRESET_ID,
      "p-code",
    ]);
    expect(options.some((el) => el.getAttribute("data-value") === "")).toBe(false);
    expect(options.some((el) => el.textContent?.includes("未绑定"))).toBe(false);

    // 切换为自定义预设后提交非空 presetId
    const codeOption = options.find((el) => el.getAttribute("data-value") === "p-code")!;
    fireEvent.click(codeOption);
    await waitFor(() =>
      expect(updateGlobalConfig).toHaveBeenCalledWith(
        expect.objectContaining({ presetId: "p-code" }),
      ),
    );

    // 助手选择器仍保留可选「无（纯 Agent）」
    const assistantTrigger = screen.getByRole("combobox", { name: "默认挂载助手" });
    fireEvent.click(assistantTrigger);
    const assistantOptions = screen.getAllByRole("option");
    expect(assistantOptions.some((el) => el.getAttribute("data-value") === "")).toBe(true);
    expect(assistantOptions.some((el) => el.textContent?.includes("无（纯 Agent）"))).toBe(true);
  });

  it("SessionBindingTab 预设选择器兜底默认预设、绝无空选项，且始终写入非空 presetId", async () => {
    const updateSessionConfig = vi.fn().mockImplementation(async (_sid: string, cfg: SessionConfig) => cfg);
    const session: ChatSession = {
      id: "s-preset",
      title: "预设会话",
      assistantId: "",
      createdAt: 1,
      updatedAt: 1,
      pinned: false,
      config: { presetId: "" },
    };
    const client = {
      listAssistants: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([
        { id: "p-code", name: "深度编码", squashSystemMessages: false, entries: [] },
      ]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      listRegexScripts: vi.fn().mockResolvedValue([]),
      listKnowledgeBases: vi.fn().mockResolvedValue([]),
      listContainers: vi.fn().mockResolvedValue([]),
      listImageProfiles: vi.fn().mockResolvedValue([]),
      listVideoProfiles: vi.fn().mockResolvedValue([]),
      updateSessionConfig,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-mandatory-preset" });
    useChatStore.setState({
      activeSessionId: "s-preset",
      sessions: [session],
      globalConfig: { presetId: "" },
      models: [],
      assistants: [],
    });

    render(<SessionBindingTab onStatus={vi.fn()} />);

    const presetTrigger = await screen.findByRole("combobox", { name: "提示预设" });
    expect(presetTrigger).toHaveTextContent("默认预设");

    fireEvent.click(presetTrigger);
    const options = screen.getAllByRole("option");
    // 即使后端列表暂时缺少 builtin_default，仍自动补全默认预设且不包含 ""
    expect(options.map((el) => el.getAttribute("data-value"))).toEqual([
      BUILTIN_PRESET_ID,
      "p-code",
    ]);
    expect(options.some((el) => el.textContent?.includes("未绑定"))).toBe(false);

    fireEvent.click(options.find((el) => el.getAttribute("data-value") === "p-code")!);
    await waitFor(() =>
      expect(updateSessionConfig).toHaveBeenCalledWith(
        "s-preset",
        expect.objectContaining({ presetId: "p-code" }),
      ),
    );
  });

  it("ChatTopBarRightActions 与 ConfigBoxPopover 展示真实预设名与可选助手名，永不展示未绑定", () => {
    const loadedPresets: TavernPreset[] = [
      { id: BUILTIN_PRESET_ID, name: "默认预设", squashSystemMessages: false, entries: [] },
      { id: "p-code", name: "深度编码", squashSystemMessages: false, entries: [] },
    ];
    useNodeStore.setState({ client: null, activeNodeId: "n-mandatory-preset" });
    useNavStore.setState({ chatTopPopover: "config" });

    // 1. 默认配置无助手 -> 默认预设
    useChatStore.setState({
      activeSessionId: null,
      sessions: [],
      globalConfig: { presetId: BUILTIN_PRESET_ID },
      assistants: [{ id: "a-1", name: "助手名", systemPrompt: "", isDefault: false }],
      presets: loadedPresets,
      models: [],
      providers: [],
      workspaces: [],
    });
    const { rerender } = render(<ChatTopBarRightActions connected={true} />);
    expect(screen.getByText("默认预设")).toBeInTheDocument();
    expect(screen.queryByText("未绑定")).not.toBeInTheDocument();

    // 2. 助手 + 默认预设 -> 助手名 · 默认预设
    useChatStore.setState({
      activeSessionId: "s-1",
      sessions: [
        {
          id: "s-1",
          title: "S1",
          assistantId: "a-1",
          createdAt: 1,
          updatedAt: 1,
          pinned: false,
          config: { presetId: BUILTIN_PRESET_ID },
        },
      ],
    });
    rerender(<ChatTopBarRightActions connected={true} />);
    expect(screen.getByText("助手名 · 默认预设")).toBeInTheDocument();

    // 3. 助手 + 自定义预设 -> 助手名 · 深度编码
    useChatStore.setState({
      sessions: [
        {
          id: "s-1",
          title: "S1",
          assistantId: "a-1",
          createdAt: 1,
          updatedAt: 1,
          pinned: false,
          config: { presetId: "p-code" },
        },
      ],
    });
    rerender(<ChatTopBarRightActions connected={true} />);
    expect(screen.getByText("助手名 · 深度编码")).toBeInTheDocument();

    // 4. ConfigBoxPopover 缺省 bindingSummary 时兜底「默认预设」而非「未绑定」
    const { unmount } = render(
      <ConfigBoxPopover
        open={true}
        onClose={vi.fn()}
        hasActiveSession={true}
        thinkingLabel="关闭"
        enabledLocalToolCount={0}
        permissionMode="GUARDED"
        permissionChallengeId={null}
        onChangePermission={vi.fn()}
        onConfirmPermission={vi.fn()}
        workspaceName="默认工作区"
        onOpenSessionTab={vi.fn()}
        onCompressNow={vi.fn()}
      />,
    );
    expect(screen.queryByText("未绑定")).not.toBeInTheDocument();
    expect(screen.getAllByText("默认预设").length).toBeGreaterThanOrEqual(1);
    unmount();
  });

  it("chatStore.hydrateFromClient 拉取 presets、SSE presets 失效同步刷新，且 updateSessionConfig 永不提交空 presetId", async () => {
    let remotePresets: TavernPreset[] = [
      { id: BUILTIN_PRESET_ID, name: "默认预设", squashSystemMessages: false, entries: [] },
    ];
    const updateSessionConfig = vi.fn().mockImplementation(async (_sid: string, cfg: SessionConfig) => cfg);
    const client = {
      listWorkspaces: vi.fn().mockResolvedValue([]),
      listAssistants: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockImplementation(async () => remotePresets),
      listSessions: vi.fn().mockResolvedValue([
        {
          id: "s-1",
          title: "S1",
          assistantId: "",
          createdAt: 1,
          updatedAt: 1,
          pinned: false,
          config: { presetId: "" },
        },
      ]),
      listProviders: vi.fn().mockResolvedValue([]),
      listModels: vi.fn().mockResolvedValue([]),
      getSelection: vi.fn().mockResolvedValue({
        modelId: "",
        assistantId: "",
        sessionId: "s-1",
        restoreLastSession: true,
      }),
      getGlobalConfig: vi.fn().mockResolvedValue({ presetId: BUILTIN_PRESET_ID }),
      listRuns: vi.fn().mockResolvedValue([]),
      getTimeline: vi.fn().mockResolvedValue({ messages: [], versions: {} }),
      listTimelineWindow: vi.fn().mockResolvedValue({
        timeline: { messages: [], versions: {} },
        hasOlder: false,
        newerCount: 0,
      }),
      watchSession: vi.fn().mockResolvedValue({
        sessionId: "s-1",
        running: false,
        permission: { mode: "GUARDED" },
        live: null,
        liveView: null,
        liveStats: null,
        pendingQueue: [],
        pendingApprovals: [],
        pendingQuestions: [],
        todos: [],
        goal: null,
      }),
      listSubagentSessions: vi.fn().mockResolvedValue([]),
      updateSessionConfig,
    } as unknown as MioBackendClient;

    await useChatStore.getState().hydrateFromClient(client);
    expect(useChatStore.getState().presets).toEqual(remotePresets);

    // 即使调用方误传 presetId: ""，updateSessionConfig 也会归一化为 builtin_default 而不发送空串
    await useChatStore.getState().updateSessionConfig(client, { presetId: "" });
    expect(updateSessionConfig).toHaveBeenCalledWith(
      "s-1",
      expect.objectContaining({ presetId: BUILTIN_PRESET_ID }),
    );

    // 草稿模式同样归一化，绝不写入 presetId: ""
    useChatStore.setState({ activeSessionId: null, activeWorkspaceId: "ws-1" });
    await useChatStore.getState().updateSessionConfig(client, { presetId: "   " });
    expect(useChatStore.getState().draftConfigByWorkspace["ws-1"]?.presetId).toBe(
      BUILTIN_PRESET_ID,
    );

    // SSE presets 域失效自动刷新 chatStore.presets
    remotePresets = [
      ...remotePresets,
      { id: "p-code", name: "深度编码", squashSystemMessages: false, entries: [] },
    ];
    useChatStore.getState().handleServerEvent(
      client,
      {
        seq: 1,
        timestampMs: Date.now(),
        event: { type: "invalidate", scope: "presets" },
      },
      vi.fn(),
    );
    await waitFor(() =>
      expect(useChatStore.getState().presets.map((p) => p.id)).toEqual([
        BUILTIN_PRESET_ID,
        "p-code",
      ]),
    );
  });
});
