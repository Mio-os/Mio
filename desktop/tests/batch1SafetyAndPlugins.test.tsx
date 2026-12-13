import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { InstalledPlugin, MemoryFile, MemoryScope, TavernPreset } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import { parsePluginManifestJson } from "@/api/pluginAdapter";
import type { Assistant } from "@/api/types";
import { AssistantsSection } from "@/features/assistant/AssistantsSection";
import { MemorySection } from "@/features/memory/MemorySection";
import { PromptsSection } from "@/features/prompts/PromptsSection";
import { PluginsSection } from "@/features/tools/PluginsSection";
import { useNodeStore } from "@/store/nodeStore";

describe("插件清单 Schema/UI 解析与按钮门控（Batch 1）", () => {
  it("parsePluginManifestJson 完整保留 settings / ui / runtime 字段", () => {
    const raw = JSON.stringify({
      id: "demo.plugin",
      name: "演示插件",
      version: "1.2.0",
      entry: "main.js",
      permissions: ["network"],
      tools: [],
      hooks: [],
      ui: { title: "面板", entry: "ui/index.html" },
      runtime: { onPoll: "tick", pollIntervalMs: 5000 },
      settings: [
        { key: "apiKey", label: "密钥", type: "secret", required: true },
        { key: "autoRun", label: "自动运行", type: "boolean", default: "true" },
        { key: "region", label: "区域", type: "select", options: ["cn", "us"] },
      ],
    });
    const m = parsePluginManifestJson(raw);
    expect(m.ui).toEqual({ title: "面板", entry: "ui/index.html" });
    expect(m.runtime?.pollIntervalMs).toBe(5000);
    expect(m.settings?.map((s) => s.type)).toEqual(["secret", "boolean", "select"]);
  });

  it("无 ui 字段的插件绝不渲染假「界面」与「UI开/关」按钮；有 settings 时按 Schema 渲染", async () => {
    const noUiPlugin: InstalledPlugin = {
      manifestJson: "{}",
      manifest: parsePluginManifestJson(
        JSON.stringify({
          id: "headless.tool",
          name: "无界面工具插件",
          version: "1.0.0",
          entry: "main.js",
          settings: [
            { key: "secretToken", label: "访问令牌", type: "secret" },
            { key: "enableCache", label: "开启缓存", type: "boolean", default: "false" },
          ],
        }),
      ),
      enabled: true,
      uiEnabled: true,
      dirPath: "/plugins/headless",
      risk: { tier: "TIER1_ROUTINE", requiresSecondConfirm: false, warnings: [] },
    };
    const withUiDisabled: InstalledPlugin = {
      manifestJson: "{}",
      manifest: parsePluginManifestJson(
        JSON.stringify({
          id: "panel.app",
          name: "带界面插件",
          version: "1.0.0",
          entry: "main.js",
          ui: { title: "面板", entry: "ui/index.html" },
        }),
      ),
      enabled: true,
      uiEnabled: false,
      dirPath: "/plugins/panel",
      risk: { tier: "TIER1_ROUTINE", requiresSecondConfirm: false, warnings: [] },
    };

    const mockClient = {
      listPlugins: vi.fn().mockResolvedValue([noUiPlugin, withUiDisabled]),
      listPluginRuntimeStatuses: vi.fn().mockResolvedValue([]),
      getPluginConfig: vi.fn().mockResolvedValue({ secretToken: "abc", enableCache: "true" }),
      setPluginConfig: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n1" });
    render(<PluginsSection createSignal={0} />);

    await waitFor(() => expect(screen.getAllByText("无界面工具插件").length).toBeGreaterThan(0));

    // 默认选中无界面插件：绝不渲染「界面」页签或「打开界面」按钮
    expect(screen.queryByRole("tab", { name: "界面" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "打开界面" })).not.toBeInTheDocument();

    // 切换到「插件配置」内联页签，应按 Schema 渲染密码框与开关，而非退化成裸新增键名表单
    fireEvent.click(screen.getByRole("tab", { name: "插件配置" }));
    await waitFor(() => expect(screen.getByText("访问令牌")).toBeInTheDocument());
    expect(screen.getByText("开启缓存")).toBeInTheDocument();
    expect(screen.queryByText("新增键名")).not.toBeInTheDocument();

    // 切换到带界面但 uiEnabled=false 的插件：展示「界面」页签且「打开界面」按钮禁用
    fireEvent.click(screen.getByText("带界面插件"));
    await waitFor(() => expect(screen.getByRole("tab", { name: "界面" })).toBeInTheDocument());
    expect(screen.getByRole("button", { name: "打开界面" })).toBeDisabled();
  });
});

describe("全站破坏性删除二次确认与内置预设保护（Batch 1）", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("三套内置预设禁止删除，自定义预设删除必先弹 ConfirmDialog 确认", async () => {
    const presets: TavernPreset[] = [
      { id: "builtin_default", name: "默认预设", squashSystemMessages: false, entries: [] },
      { id: "builtin_zcode", name: "Code", squashSystemMessages: false, entries: [] },
      { id: "builtin_memory", name: "整理记忆", squashSystemMessages: false, entries: [] },
      { id: "custom-1", name: "我的预设", squashSystemMessages: false, entries: [] },
    ];
    const deletePreset = vi.fn().mockResolvedValue(undefined);
    const mockClient = {
      listPresets: vi.fn().mockResolvedValue(presets),
      listRegexScripts: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      deletePreset,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n1" });
    render(<PromptsSection mode="presets" createSignal={0} />);

    await waitFor(() => expect(screen.getByText("我的预设")).toBeInTheDocument());
    // 默认选中第一条内置预设时不允许删除
    expect(screen.queryByRole("button", { name: "删除预设" })).not.toBeInTheDocument();

    // 切到自定义预设，右侧详情区显示删除按钮，点击必先弹 ConfirmDialog
    fireEvent.click(screen.getByText("我的预设"));
    const delBtn = await screen.findByRole("button", { name: "删除预设" });
    fireEvent.click(delBtn);
    expect(deletePreset).not.toHaveBeenCalled();
    expect(screen.getByText("删除提示预设？")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "删除" }));
    await waitFor(() => expect(deletePreset).toHaveBeenCalledWith("custom-1"));
  });

  it("记忆管理清空工作区作用域必先弹 ConfirmDialog，未确认绝不删库", async () => {
    const wsScope: MemoryScope = { type: "WORKSPACE", id: "ws-1" };
    const memFile: MemoryFile = {
      category: "PROFILE",
      name: "notes.md",
      content: "hello",
      description: "",
      aliases: [],
      body: "hello",
      updatedAt: Date.now(),
      pinned: false,
      sortOrder: 0,
    };
    const deleteMemoryScope = vi.fn().mockResolvedValue(undefined);
    const mockClient = {
      listMemoryFiles: vi.fn().mockResolvedValue([memFile]),
      listNonGlobalMemoryScopes: vi.fn().mockResolvedValue([wsScope]),
      getGlobalConfig: vi.fn().mockResolvedValue({}),
      listModels: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      deleteMemoryScope,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n1" });
    render(<MemorySection createSignal={0} />);

    await waitFor(() => expect(screen.getByText(/工作区 · ws-1/)).toBeInTheDocument());
    fireEvent.click(screen.getByText(/工作区 · ws-1/));

    const clearBtn = await screen.findByRole("button", { name: "清空此作用域" });
    fireEvent.click(clearBtn);
    expect(deleteMemoryScope).not.toHaveBeenCalled();
    expect(screen.getByText("清空整个作用域记忆？")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "确认清空" }));
    await waitFor(() => expect(deleteMemoryScope).toHaveBeenCalledWith(wsScope));
  });

  it("角色卡列表自动经 fetchAssistantAvatarBlob 加载相对路径头像，且删除需二次确认", async () => {
    const list: Assistant[] = [
      { id: "a1", name: "默认助手", avatar: "avatars/a1.jpg", description: "测试" },
    ];
    const fetchAssistantAvatarBlob = vi
      .fn()
      .mockResolvedValue(new Blob(["avatar"], { type: "image/jpeg" }));
    const deleteAssistant = vi.fn().mockResolvedValue(undefined);
    const mockClient = {
      listAssistants: vi.fn().mockResolvedValue(list),
      fetchAssistantAvatarBlob,
      deleteAssistant,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n-avatar" });
    render(<AssistantsSection createSignal={0} />);

    await waitFor(() => expect(fetchAssistantAvatarBlob).toHaveBeenCalledWith("a1"));

    fireEvent.click(screen.getByRole("button", { name: "删除助手" }));
    expect(deleteAssistant).not.toHaveBeenCalled();
    expect(screen.getByText("删除助手？")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "删除" }));
    await waitFor(() => expect(deleteAssistant).toHaveBeenCalledWith("a1"));
  });
});
