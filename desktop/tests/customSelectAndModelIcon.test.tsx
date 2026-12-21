import fs from "node:fs";
import path from "node:path";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ModelInfo, SessionConfig } from "@/api/types";
import { Badge, Button, Select, SettingRow, StatusBanner, SwitchRow, TextInput } from "@/designsystem";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { ListAnchorProvider } from "@/features/chat/timeline/ListAnchorContext";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { GlobalConfigSection } from "@/features/settings/GlobalConfigSection";
import { LocalToolsCatalogPanel } from "@/features/tools/LocalToolsCatalogPanel";
import { McpToolsTab } from "@/features/tools/McpToolsTab";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

const NOOP_ANCHOR = {
  enterReading: () => {},
  onManualExpand: () => {},
  onManualCollapse: () => {},
};

const SAMPLE_MODELS: ModelInfo[] = [
  {
    id: "m-claude",
    wireId: "claude-sonnet-4",
    name: "Claude Sonnet 4",
    providerId: "p-anth",
    providerName: "Anthropic",
    type: "CHAT",
  },
  {
    id: "m-custom",
    wireId: "my-local-vllm",
    name: "My Local LLM",
    providerId: "p-local",
    providerName: "Local",
    type: "CHAT",
  },
];

describe("方案 A+C 自定义 Select、模型图标去双层底盘与全局配置重组", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useNodeStore.setState({ client: null, activeNodeId: "n-ui", serverInfo: null });
    usePageCacheStore.getState().switchNode("n-ui");
  });

  it("自定义 Select 零原生 <select>：支持 inline/field、分组、超 8 项自动搜索、键盘导航与外部关闭", () => {
    const onValueChange = vi.fn();
    const manyOptions = Array.from({ length: 10 }, (_, i) => ({
      value: `opt-${i + 1}`,
      label: `模型选项 ${i + 1}`,
      description: `wire-id-${i + 1}`,
      group: i < 5 ? "第一组" : "第二组",
    }));

    const { container } = render(
      <div>
        <button type="button">外部区域</button>
        <Select
          aria-label="测试下拉"
          variant="inline"
          value="opt-2"
          options={manyOptions}
          onValueChange={onValueChange}
        />
      </div>,
    );

    // 绝对不渲染任何浏览器原生 <select>
    expect(container.querySelector("select")).toBeNull();

    const trigger = screen.getByRole("combobox", { name: "测试下拉" });
    expect(trigger).toHaveAttribute("data-select-variant", "inline");
    expect(trigger.textContent).toContain("模型选项 2");

    // 打开浮层，超过 8 项自动出现搜索框并展示分组标题
    fireEvent.click(trigger);
    expect(screen.getByRole("listbox")).toBeInTheDocument();
    expect(screen.getByText("第一组")).toBeInTheDocument();
    expect(screen.getByText("第二组")).toBeInTheDocument();

    const searchInput = screen.getByPlaceholderText("搜索选项…");
    fireEvent.change(searchInput, { target: { value: "wire-id-9" } });
    expect(screen.getAllByRole("option")).toHaveLength(1);
    expect(screen.getByText("模型选项 9")).toBeInTheDocument();

    // 空匹配回落「暂无匹配项」
    fireEvent.change(searchInput, { target: { value: "not-exist-xyz" } });
    expect(screen.getByText("暂无匹配项")).toBeInTheDocument();

    // 清空并用键盘选定
    fireEvent.change(searchInput, { target: { value: "" } });
    fireEvent.keyDown(searchInput, { key: "End" });
    fireEvent.keyDown(searchInput, { key: "Enter" });
    expect(onValueChange).toHaveBeenCalledWith("opt-10");
    expect(screen.queryByRole("listbox")).not.toBeInTheDocument();

    // 点外部自动关闭
    fireEvent.click(trigger);
    expect(screen.getByRole("listbox")).toBeInTheDocument();
    fireEvent.mouseDown(screen.getByRole("button", { name: "外部区域" }));
    expect(screen.queryByRole("listbox")).not.toBeInTheDocument();
  });

  it("自定义 Select 无缝兼容既有 <option> / <optgroup> JSX 子节点与合成 onChange", () => {
    const onChange = vi.fn();
    render(
      <Select aria-label="兼容下拉" defaultValue="b" onChange={onChange}>
        <optgroup label="协议族">
          <option value="a">协议 A</option>
          <option value="b">协议 B</option>
        </optgroup>
      </Select>,
    );

    const trigger = screen.getByRole("combobox", { name: "兼容下拉" });
    expect(trigger.textContent).toContain("协议 B");

    fireEvent.click(trigger);
    expect(screen.getByText("协议族")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("option", { name: "协议 A" }));

    expect(onChange).toHaveBeenCalledWith(
      expect.objectContaining({ target: expect.objectContaining({ value: "a" }) }),
    );
    expect(trigger.textContent).toContain("协议 A");
  });

  it("主聊天界面模型图标：命中品牌 SVG 去底座裸显；无图标文字回落仅单层底盘不叠加", () => {
    const { rerender } = render(
      <ComposerBar
        models={SAMPLE_MODELS}
        selectedModelId="m-claude"
        generating={false}
        disabled={false}
        onSelectModel={vi.fn()}
        onSend={vi.fn().mockResolvedValue(undefined)}
        onStop={vi.fn().mockResolvedValue(undefined)}
      />,
    );

    // 1. ComposerBar 命中 Claude 彩色品牌 SVG：bare-brand 裸显，不加实体底色圈
    const claudeBtn = screen.getByRole("button", { name: "切换模型（Claude Sonnet 4）" });
    expect(claudeBtn).toHaveAttribute("data-model-trigger-mode", "bare-brand");
    expect(claudeBtn.className).not.toContain("bg-[var(--mio-surface-elevated)]");
    expect(claudeBtn.querySelector("img")).not.toBeNull();

    // 2. ComposerBar 无图标回落文字：外层单圆 + 内层 bareFallback 纯字母，绝不双圆叠加
    rerender(
      <ComposerBar
        models={SAMPLE_MODELS}
        selectedModelId="m-custom"
        generating={false}
        disabled={false}
        onSelectModel={vi.fn()}
        onSend={vi.fn().mockResolvedValue(undefined)}
        onStop={vi.fn().mockResolvedValue(undefined)}
      />,
    );
    const customBtn = screen.getByRole("button", { name: "切换模型（My Local LLM）" });
    expect(customBtn).toHaveAttribute("data-model-trigger-mode", "single-fallback");
    const innerLetter = customBtn.querySelector("[data-model-icon-fallback='bare']");
    expect(innerLetter).not.toBeNull();
    expect(innerLetter?.textContent).toBe("M");
    expect(innerLetter?.className).not.toContain("rounded-full");

    // 3. MessageBubble 模型头像：命中品牌 SVG 走 bare-brand，无图标走 single-fallback
    const msg: ChatMessage = {
      id: "m-1",
      role: "Assistant",
      parts: [{ type: "text", content: "Hello" }],
      createdAt: 1000,
    };
    const { container: bubbleContainer, rerender: rerenderBubble } = render(
      <ListAnchorProvider value={NOOP_ANCHOR}>
        <MessageBubble
          message={msg}
          assistantHeaderMode="model"
          modelLabel="Claude Sonnet 4"
          modelWireId="claude-sonnet-4"
        />
      </ListAnchorProvider>,
    );
    expect(bubbleContainer.querySelector("[data-entity-icon-mode='bare-brand']")).not.toBeNull();

    rerenderBubble(
      <ListAnchorProvider value={NOOP_ANCHOR}>
        <MessageBubble
          message={msg}
          assistantHeaderMode="model"
          modelLabel="My Local LLM"
          modelWireId="my-local-vllm"
        />
      </ListAnchorProvider>,
    );
    expect(
      bubbleContainer.querySelector("[data-entity-icon-mode='single-fallback']"),
    ).not.toBeNull();
  });

  it("GlobalConfigSection 移除重复的「每轮自动提取记忆」、聚合上下文压缩与预算条、零原生 <select>", async () => {
    let savedCfg: SessionConfig = {
      chatModelId: "",
      compressModelId: "",
      compressPrecompactPercent: 50,
      compressTriggerPercent: 75,
      compressKeepPercent: 30,
      compressRatio: 4,
      regexEnabled: true,
      regexGroupIds: [],
    };
    const mockClient = {
      getGlobalConfig: vi.fn().mockResolvedValue(savedCfg),
      updateGlobalConfig: vi.fn().mockImplementation(async (next: SessionConfig) => {
        savedCfg = next;
        return next;
      }),
      listModels: vi.fn().mockResolvedValue(SAMPLE_MODELS),
      listAssistants: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      listKnowledgeBases: vi.fn().mockResolvedValue([]),
      listWorkEnvs: vi.fn().mockResolvedValue([]),
      listImageProfiles: vi.fn().mockResolvedValue([]),
      listVideoProfiles: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      listRegexScripts: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n-ui" });
    const { container } = render(<GlobalConfigSection />);

    // 清晰的作用域说明与上下文预算条均出现
    expect(
      await screen.findByText(/作为新建工作区与会话的默认基线/),
    ).toBeInTheDocument();
    expect(container.querySelector("[data-context-budget-bar='true']")).not.toBeNull();

    // 彻底移除重复的「每轮自动提取记忆」开关（已归口记忆页）
    expect(screen.queryByRole("switch", { name: "每轮自动提取记忆" })).not.toBeInTheDocument();

    // 整页零原生 <select>
    expect(container.querySelectorAll("select")).toHaveLength(0);

    // 使用 inline 富模型选择器切换默认聊天模型并自动保存
    const chatModelTrigger = screen.getByRole("combobox", { name: "默认聊天模型" });
    expect(chatModelTrigger).toHaveAttribute("data-select-variant", "inline");
    fireEvent.click(chatModelTrigger);
    expect(screen.getByText("Anthropic")).toBeInTheDocument();
    const claudeOpt = screen
      .getAllByRole("option")
      .find((el) => el.getAttribute("data-value") === "m-claude");
    expect(claudeOpt).toBeDefined();
    fireEvent.click(claudeOpt!);

    await waitFor(() => {
      expect(mockClient.updateGlobalConfig).toHaveBeenCalled();
      expect(savedCfg.chatModelId).toBe("m-claude");
    });
  });

  it("Tailwind v4 字号变量防呆：SettingRow / SwitchRow / Badge / Button / TextInput / StatusBanner 统一携带 length: 前缀且字阶一致", () => {
    const { container } = render(
      <div>
        <SettingRow label="设置行标题" description="设置行说明">
          <TextInput aria-label="输入框" defaultValue="abc" />
        </SettingRow>
        <SwitchRow label="开关行标题" description="开关行说明" checked={false} onChange={vi.fn()} />
        <Badge size="sm">状态徽标</Badge>
        <Button size="md">确定</Button>
        <StatusBanner notice="提示横幅" />
      </div>,
    );

    const html = container.innerHTML;
    // 反例：绝不能出现无 length: 前缀的 text-[var(--mio-text-*)]（Tailwind v4 会误编译为 color: 导致掉回 16px）
    expect(html).not.toMatch(/text-\[var\(--mio-text-(?:2xs|xs|sm|base|md|lg|xl)\)\]/);

    // 正例：SettingRow 与 SwitchRow 标题/说明严格对齐同一字阶 Token
    expect(screen.getByText("设置行标题").className).toContain("text-[length:var(--mio-text-base)]");
    expect(screen.getByText("开关行标题").className).toContain("text-[length:var(--mio-text-base)]");
    expect(screen.getByText("设置行说明").className).toContain("text-[length:var(--mio-text-xs)]");
    expect(screen.getByText("开关行说明").className).toContain("text-[length:var(--mio-text-xs)]");
    expect(screen.getByText("状态徽标").className).toContain("text-[length:var(--mio-text-xs)]");
    expect(screen.getByRole("button", { name: "确定" }).className).toContain(
      "text-[length:var(--mio-text-sm)]",
    );
    expect(screen.getByLabelText("输入框").className).toContain("text-[length:var(--mio-text-base)]");
    expect(screen.getByRole("status").className).toContain("text-[length:var(--mio-text-sm)]");
  });

  it("全仓 CSS 变量防呆：所有引用的 --mio-* Token 必须在主题系统中真实定义，禁止未定义幽灵变量（如 --mio-warning）", () => {
    const srcRoot = path.resolve(__dirname, "../src");
    const files: string[] = [];
    const walk = (dir: string) => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const full = path.join(dir, entry.name);
        if (entry.isDirectory()) walk(full);
        else if (/\.(css|ts|tsx)$/.test(entry.name)) files.push(full);
      }
    };
    walk(srcRoot);

    const defined = new Set<string>();
    const used = new Map<string, string[]>();
    for (const file of files) {
      const txt = fs.readFileSync(file, "utf8");
      for (const m of txt.matchAll(/(--mio-[a-z0-9-]+)\s*:/g)) defined.add(m[1]);
      for (const m of txt.matchAll(/setProperty\(\s*["'](--mio-[a-z0-9-]+)["']/g)) {
        defined.add(m[1]);
      }
      for (const m of txt.matchAll(/["'](--mio-[a-z0-9-]+)["']\s*:/g)) defined.add(m[1]);
      for (const m of txt.matchAll(/var\(\s*(--mio-[a-z0-9-]+)/g)) {
        const key = m[1];
        // surfaceEngine / inkEngine 动态注入的槽位变量由运行期统一写入
        if (key.startsWith("--mio-slot-") || key.startsWith("--mio-ink-")) continue;
        const rel = path.relative(srcRoot, file).replace(/\\/g, "/");
        used.set(key, [...(used.get(key) ?? []), rel]);
      }
    }

    const undefinedTokens = [...used.entries()]
      .filter(([key]) => !defined.has(key))
      .map(([key, locs]) => `${key} (${[...new Set(locs)].join(", ")})`);
    expect(undefinedTokens).toEqual([]);
  });

  it("统一 ToolDescriptionCard（对齐安卓）：本地工具与 MCP 工具共用直编卡片、失焦自动保存与一键恢复默认", async () => {
    const setToolDescription = vi.fn().mockResolvedValue(undefined);
    const mockClient = {
      getToolDescriptions: vi.fn().mockResolvedValue({}),
      getToolSettings: vi.fn().mockResolvedValue({}),
      setToolDescription,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n-ui" });
    render(
      <LocalToolsCatalogPanel
        catalog={[
          {
            name: "device_clipboard_get",
            description: "读取系统剪贴板文本。",
            source: "LOCAL",
            group: "device",
          },
        ]}
      />,
    );

    // 切到 Device use 工具组，直接呈现可编辑 ToolDescriptionCard，无需先点铅笔图标
    fireEvent.click(await screen.findByText("Device use 工具"));
    const editor = await screen.findByLabelText("device_clipboard_get 描述");
    expect(editor).toHaveValue("读取系统剪贴板文本。");

    fireEvent.change(editor, { target: { value: "自定义剪贴板说明" } });
    fireEvent.blur(editor);
    await waitFor(() =>
      expect(setToolDescription).toHaveBeenCalledWith("device_clipboard_get", "自定义剪贴板说明"),
    );
    expect(await screen.findByText("已自定义")).toBeInTheDocument();

    // 一键恢复默认清空覆盖
    fireEvent.click(screen.getByRole("button", { name: "恢复默认" }));
    await waitFor(() =>
      expect(setToolDescription).toHaveBeenCalledWith("device_clipboard_get", ""),
    );
    expect(editor).toHaveValue("读取系统剪贴板文本。");

    // MCP 工具页签使用同一张可编辑 ToolDescriptionCard
    render(
      <McpToolsTab
        tools={[{ name: "mcp_docs_search", description: "检索文档", source: "mcp-1", group: "mcp-1" }]}
        isSaved={true}
        checking={false}
        onRediscover={vi.fn()}
      />,
    );
    const mcpEditor = await screen.findByLabelText("mcp_docs_search 描述");
    expect(mcpEditor).toHaveValue("检索文档");
    fireEvent.change(mcpEditor, { target: { value: "优先搜中文文档" } });
    fireEvent.blur(mcpEditor);
    await waitFor(() =>
      expect(setToolDescription).toHaveBeenCalledWith("mcp_docs_search", "优先搜中文文档"),
    );
  });
});
