import fs from "node:fs";
import path from "node:path";
import { StrictMode } from "react";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ModelInfo, SessionConfig } from "@/api/types";
import {
  applyResolvedStylePackToDocument,
  Badge,
  buildStyleKitCssRule,
  Button,
  FieldLabel,
  getAllStylePacks,
  getColorCatalogFacade,
  IconButton,
  ListRow,
  ResizeHandle,
  SegmentedPill,
  Select,
  SettingRow,
  StatusBanner,
  SwitchRow,
  TextInput,
} from "@/designsystem";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { SessionToolsTab } from "@/features/chat/composer/sessionConfig/SessionToolsTab";
import { VideoComposerCard } from "@/features/creation/VideoComposerCard";
import { ListAnchorProvider } from "@/features/chat/timeline/ListAnchorContext";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { GlobalConfigSection } from "@/features/settings/GlobalConfigSection";
import { LocalToolsCatalogPanel } from "@/features/tools/LocalToolsCatalogPanel";
import { McpToolsTab } from "@/features/tools/McpToolsTab";
import { useChatStore } from "@/store/chatStore";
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
    expect(claudeBtn.querySelector("svg use[href='#mio-brand-model-claude-color']")).not.toBeNull();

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
    expect(html).not.toMatch(/text-\[var\(--mio-text-(?:2xs|xs|sm|base|md|lg|xl|2xl)\)\]/);

    // 正例：SettingRow 与 SwitchRow 标题/说明严格对齐同一字阶 Token；Badge / Button / TextInput 经 @layer components 绑定字阶 Token
    expect(screen.getByText("设置行标题").className).toContain("text-[length:var(--mio-text-base)]");
    expect(screen.getByText("开关行标题").className).toContain("text-[length:var(--mio-text-base)]");
    expect(screen.getByText("设置行说明").className).toContain("text-[length:var(--mio-text-xs)]");
    expect(screen.getByText("开关行说明").className).toContain("text-[length:var(--mio-text-xs)]");
    expect(screen.getByText("状态徽标").className).toContain("mio-badge-sm");
    expect(screen.getByRole("button", { name: "确定" }).className).toContain("mio-btn-md");
    expect(screen.getByLabelText("输入框").className).toContain("mio-field");
    expect(screen.getByRole("status").className).toContain("text-[length:var(--mio-text-sm)]");

    const controlsCss = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/core/styles/controls.css"),
      "utf8",
    );
    expect(controlsCss).toContain("@layer components {");
    expect(controlsCss).toMatch(/\.mio-badge-sm\s*\{[^}]*font-size:\s*var\(--mio-text-xs\);/);
    expect(controlsCss).toMatch(/\.mio-btn-md\s*\{[^}]*font-size:\s*var\(--mio-text-sm\);/);
    expect(controlsCss).toMatch(/\.mio-field\s*\{[^}]*font-size:\s*var\(--mio-text-base\);/);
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
    const facade = getColorCatalogFacade();
    for (const pack of getAllStylePacks()) {
      const compiledCss = buildStyleKitCssRule(pack);
      for (const m of compiledCss.matchAll(/(--mio-[a-z0-9-]+)\s*:/g)) defined.add(m[1]);
      for (const isDark of [false, true]) {
        const input = facade.resolveBaseColorInput("claude", isDark, null, "tonal_spot", "standard");
        applyResolvedStylePackToDocument(pack, input, null);
        for (let i = 0; i < document.documentElement.style.length; i++) {
          const prop = document.documentElement.style.item(i);
          if (prop.startsWith("--mio-")) defined.add(prop);
        }
      }
    }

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
        if (key === "--mio-top-fade-color" || /^--mio-(?:pack|neu|lg)-/.test(key)) continue;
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

  it("无障碍交互嵌套防呆：ListRow(stopTrailingPropagation) 与 FieldLabel(htmlFor) 绝不产生嵌套交互按钮或多可标记控件包裹", () => {
    const onRowClick = vi.fn();
    const onDeleteClick = vi.fn();
    const { container } = render(
      <div>
        <ListRow
          title="条目主标题"
          onClick={onRowClick}
          stopTrailingPropagation
          trailing={
            <IconButton label="删除条目" size="sm" onClick={onDeleteClick}>
              <span>×</span>
            </IconButton>
          }
        />
        <FieldLabel label="回调地址" htmlFor="test-callback-id">
          <div className="flex gap-2">
            <TextInput id="test-callback-id" defaultValue="http://localhost:8080" />
            <Button variant="primary">提交</Button>
          </div>
        </FieldLabel>
      </div>,
    );

    // 1. ListRow 外层容器不再挂载 role="button"，主行按钮与右侧 IconButton 为兄弟节点，零嵌套 button
    expect(container.querySelectorAll('[role="button"] button, button button').length).toBe(0);
    fireEvent.click(screen.getByRole("button", { name: "删除条目" }));
    expect(onDeleteClick).toHaveBeenCalledTimes(1);
    expect(onRowClick).not.toHaveBeenCalled();

    fireEvent.click(screen.getByText("条目主标题"));
    expect(onRowClick).toHaveBeenCalledTimes(1);

    // 2. FieldLabel(htmlFor) 仅将 <label> 绑定到目标 <input id>，兄弟 <Button> 不被 <label> 包裹
    const input = screen.getByLabelText("回调地址");
    expect(input).toHaveValue("http://localhost:8080");
    const submitBtn = screen.getByRole("button", { name: "提交" });
    expect(submitBtn.closest("label")).toBeNull();
  });

  it("FieldLabel(labelId) 包裹 SegmentedPill 不产生 <label> 误触发，且 ResizeHandle 拖拽中途卸载必须复位 body 光标与选区", () => {
    const onSelect = vi.fn();
    const { container } = render(
      <FieldLabel label="传输协议" labelId="proto-group-label">
        <SegmentedPill
          value="SSE"
          options={[
            { value: "HTTP", label: "HTTP" },
            { value: "SSE", label: "SSE" },
          ]}
          onChange={onSelect}
          ariaLabelledBy="proto-group-label"
        />
      </FieldLabel>,
    );
    expect(container.querySelector("label")).toBeNull();
    fireEvent.click(screen.getByText("传输协议"));
    expect(onSelect).not.toHaveBeenCalled();

    const onDraggingChange = vi.fn();
    const { unmount } = render(
      <ResizeHandle side="right" onResize={vi.fn()} onDraggingChange={onDraggingChange} />,
    );
    const sep = screen.getByRole("separator");
    Object.defineProperty(sep, "setPointerCapture", { value: vi.fn(), configurable: true });
    fireEvent.pointerDown(sep, { pointerId: 1, pointerType: "mouse", clientX: 100 });
    expect(document.body.style.cursor).toBe("col-resize");
    expect(document.body.style.userSelect).toBe("none");
    expect(onDraggingChange).toHaveBeenCalledWith(true);

    unmount();
    expect(document.body.style.cursor).toBe("");
    expect(document.body.style.userSelect).toBe("");
    expect(onDraggingChange).toHaveBeenLastCalledWith(false);
  });

  it("StrictMode 下 SessionToolsTab 仍正常上报保存错误，且 VideoComposerCard 父级重渲染不清空 ComfyUI 字段", async () => {
    const mockClient = {
      listToolCatalog: vi.fn().mockResolvedValue([
        { name: "device_clipboard_get", description: "读剪贴板", source: "LOCAL", group: "device" },
      ]),
    } as unknown as MioBackendClient;
    const onStatus = vi.fn();
    useNodeStore.setState({ activeNodeId: "node-a", client: mockClient });
    useChatStore.setState({
      activeSessionId: "sess-1",
      bannerError: "远端保存失败",
      updateSessionConfig: vi.fn().mockResolvedValue(false),
    });

    const { unmount: unmountTools } = render(
      <StrictMode>
        <SessionToolsTab onStatus={onStatus} />
      </StrictMode>,
    );
    const toggle = await screen.findByRole("switch", { name: /Device use/i });
    fireEvent.click(toggle);
    await waitFor(() => {
      expect(onStatus).toHaveBeenCalledWith(null, "远端保存失败");
    });
    unmountTools();

    const workflow = {
      parameters: [
        { key: "steps", label: "采样步数", kind: "INTEGER" as const, defaultValue: "20" },
      ],
    };
    const profiles = [
      {
        id: "vp-1",
        name: "Comfy 视频",
        protocol: "ComfyUI" as const,
        baseUrl: "http://127.0.0.1:8188",
        apiKey: "",
        workflow,
      },
    ];
    const { rerender } = render(
      <VideoComposerCard
        client={mockClient}
        videoProfiles={profiles}
        videoTasks={[]}
        busy={false}
        loadWorkflow={vi.fn().mockResolvedValue(workflow)}
        onSubmit={vi.fn().mockResolvedValue(undefined)}
        onStop={vi.fn().mockResolvedValue(undefined)}
        onResume={vi.fn().mockResolvedValue(undefined)}
        onDelete={vi.fn().mockResolvedValue(undefined)}
      />,
    );
    const stepsInput = await screen.findByLabelText(/采样步数/);
    fireEvent.change(stepsInput, { target: { value: "42" } });
    expect(stepsInput).toHaveValue("42");

    // 模拟父组件每 4s 轮询重渲染并传入新函数引用：已填字段绝不得被清空
    rerender(
      <VideoComposerCard
        client={mockClient}
        videoProfiles={profiles}
        videoTasks={[]}
        busy={false}
        loadWorkflow={vi.fn().mockResolvedValue(workflow)}
        onSubmit={vi.fn().mockResolvedValue(undefined)}
        onStop={vi.fn().mockResolvedValue(undefined)}
        onResume={vi.fn().mockResolvedValue(undefined)}
        onDelete={vi.fn().mockResolvedValue(undefined)}
      />,
    );
    expect(screen.getByLabelText(/采样步数/)).toHaveValue("42");
  });

  it("SessionMemoryTab 并发新建与常驻切换互不死锁 saving，SessionAutomationTab 独立跟踪运行态并防卸载回流", async () => {
    const { SessionMemoryTab } = await import(
      "@/features/chat/composer/sessionConfig/SessionMemoryTab"
    );
    const { SessionAutomationTab } = await import(
      "@/features/chat/composer/sessionConfig/SessionAutomationTab"
    );
    let resolveCreate!: () => void;
    let resolvePin!: () => void;
    const writeMemoryFile = vi.fn().mockImplementationOnce(
      () => new Promise<void>((r) => { resolveCreate = r; }),
    );
    const setMemoryPinned = vi.fn().mockImplementationOnce(
      () => new Promise<void>((r) => { resolvePin = r; }),
    );
    const mockClient = {
      listMemoryFiles: vi.fn().mockResolvedValue([
        { name: "note.md", category: "PROFILE", content: "hi", pinned: false },
      ]),
      listPresets: vi.fn().mockResolvedValue([]),
      writeMemoryFile,
      setMemoryPinned,
      listAutomations: vi.fn().mockResolvedValue([
        { id: "t1", title: "任务A", anchorType: "GLOBAL", anchorId: "", enabled: true, execution: "SESSION_WAKE", triggers: [] },
        { id: "t2", title: "任务B", anchorType: "GLOBAL", anchorId: "", enabled: true, execution: "SESSION_WAKE", triggers: [] },
      ]),
      runAutomation: vi.fn(),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient, activeNodeId: "local", status: "connected" });

    const onStatus = vi.fn();
    const { unmount } = render(
      <SessionMemoryTab workspaceId="ws-1" workspaceName="工作区" onStatus={onStatus} />,
    );
    await screen.findByText("note.md");
    fireEvent.click(screen.getByRole("button", { name: /新建记忆/ }));
    fireEvent.change(screen.getByPlaceholderText(/project-notes/), { target: { value: "new.md" } });
    fireEvent.click(screen.getByRole("button", { name: "创建" }));
    expect(screen.getByRole("button", { name: "创建中…" })).toBeDisabled();
    // 并发点击常驻按钮：独立通道不得作废新建通道导致 saving 永久卡死
    fireEvent.click(screen.getByRole("button", { name: "设为常驻" }));
    resolvePin();
    resolveCreate();
    await waitFor(() => {
      expect(onStatus).toHaveBeenCalledWith("已新建工作区记忆：new.md");
    });
    unmount();

    // SessionAutomationTab：Task A 结束不得清空仍在运行的 Task B 状态，且卸载后不回流 onStatus
    let resolveA!: (v: string) => void;
    let resolveB!: (v: string) => void;
    vi.mocked(mockClient.runAutomation)
      .mockImplementationOnce(() => new Promise<string>((r) => { resolveA = r; }))
      .mockImplementationOnce(() => new Promise<string>((r) => { resolveB = r; }));
    const onAutoStatus = vi.fn();
    const { unmount: unmountAuto } = render(<SessionAutomationTab onStatus={onAutoStatus} />);
    await screen.findByText("任务A");
    const runBtns = screen.getAllByRole("button", { name: "立即运行" });
    fireEvent.click(runBtns[0]);
    fireEvent.click(runBtns[1]);
    resolveA("A 完成");
    await waitFor(() => {
      expect(onAutoStatus).toHaveBeenCalledWith("A 完成");
      expect(screen.getAllByRole("button", { name: "运行中…" })).toHaveLength(1);
    });
    onAutoStatus.mockClear();
    unmountAuto();
    resolveB("B 完成");
    await Promise.resolve();
    await Promise.resolve();
    expect(onAutoStatus).not.toHaveBeenCalled();
  });

  it("ConfirmDialog 跨开合周期隔离陈旧 onConfirm，flowTapStore.refreshSnapshot 捕获并上报异常", async () => {
    const { ConfirmDialog } = await import("@/designsystem");
    const { useFlowTapStore } = await import("@/store/flowTapStore");
    let rejectFirst!: (e: Error) => void;
    let resolveSecond!: () => void;
    const onConfirm1 = vi.fn(() => new Promise<void>((_, rej) => { rejectFirst = rej; }));
    const onConfirm2 = vi.fn(() => new Promise<void>((res) => { resolveSecond = res; }));

    const { rerender } = render(
      <ConfirmDialog open title="删A" onConfirm={onConfirm1} onClose={vi.fn()} />,
    );
    fireEvent.click(screen.getByRole("button", { name: "确认" }));
    expect(screen.getByRole("button", { name: "处理中…" })).toBeDisabled();

    // 模拟第一轮关闭并立即打开第二轮确认
    rerender(<ConfirmDialog open={false} title="删A" onConfirm={onConfirm1} onClose={vi.fn()} />);
    rerender(<ConfirmDialog open title="删B" onConfirm={onConfirm2} onClose={vi.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: "确认" }));
    expect(screen.getByRole("button", { name: "处理中…" })).toBeDisabled();

    // 第一轮陈旧 Promise 迟到报错：严禁把报错写进第二轮弹窗或提前解锁第二轮 submitting
    rejectFirst(new Error("第一轮陈旧错误"));
    await Promise.resolve();
    await Promise.resolve();
    expect(screen.queryByText("第一轮陈旧错误")).toBeNull();
    expect(screen.getByRole("button", { name: "处理中…" })).toBeDisabled();

    resolveSecond();
    await waitFor(() => {
      expect(screen.getByRole("button", { name: "确认" })).toBeEnabled();
    });

    // flowTapStore.refreshSnapshot 失败时写入 error 而非未捕获拒绝
    const failingClient = {
      getFlowSnapshot: vi.fn().mockRejectedValue(new Error("snapshot 500")),
    } as unknown as MioBackendClient;
    await useFlowTapStore.getState().refreshSnapshot(failingClient, "s-1");
    expect(useFlowTapStore.getState().error).toBe("snapshot 500");
  });

  it("ChatStatusStrip 切会话复位排队忙态且 useClientScope.awaitCurrent 丢弃过期通道拒绝", async () => {
    const { ChatStatusStrip } = await import("@/features/chat/composer/ChatStatusStrip");
    const { useClientScope } = await import("@/shared");
    let resolveS1!: () => void;
    let resolveS2!: () => void;
    const onStopS1 = vi.fn(() => new Promise<void>((r) => { resolveS1 = r; }));
    const onStopS2 = vi.fn(() => new Promise<void>((r) => { resolveS2 = r; }));

    const { rerender } = render(
      <ChatStatusStrip
        scopeKey="node-1:s1"
        generating
        hasLiveParts={false}
        liveView={null}
        activeGoal={null}
        todos={[]}
        pendingQueue={[{ id: "p1", preview: "排队一" } as never]}
        onStopAndSendPending={onStopS1}
        onPromotePending={vi.fn().mockResolvedValue(undefined)}
        onDeletePending={vi.fn().mockResolvedValue(undefined)}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: /我的待发/ }));
    fireEvent.click(screen.getByRole("button", { name: "打断直发" }));
    expect(screen.getByRole("button", { name: "打断直发" })).toBeDisabled();

    // 切到会话 s2：旧会话 s1 在途操作不锁死 s2，且 s1 迟到结束不解锁 s2 进行中的操作
    rerender(
      <ChatStatusStrip
        scopeKey="node-1:s2"
        generating
        hasLiveParts={false}
        liveView={null}
        activeGoal={null}
        todos={[]}
        pendingQueue={[{ id: "p1", preview: "新会话排队" } as never]}
        onStopAndSendPending={onStopS2}
        onPromotePending={vi.fn().mockResolvedValue(undefined)}
        onDeletePending={vi.fn().mockResolvedValue(undefined)}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: /我的待发/ }));
    fireEvent.click(screen.getByRole("button", { name: "打断直发" }));
    expect(onStopS2).toHaveBeenCalledTimes(1);
    resolveS1();
    await Promise.resolve();
    await Promise.resolve();
    expect(screen.getByRole("button", { name: "打断直发" })).toBeDisabled();
    resolveS2();
    await waitFor(() => {
      expect(screen.getByRole("button", { name: "打断直发" })).toBeEnabled();
    });

    // useClientScope.awaitCurrent：被新通道顶替的旧拒绝静默吞掉，当前通道拒绝照常抛出
    const captured: { scope?: ReturnType<typeof useClientScope<object>> } = {};
    const clientObj = {};
    function Probe() {
      captured.scope = useClientScope(clientObj);
      return null;
    }
    render(<Probe />);
    const run1 = captured.scope!.beginChannel("load")!;
    const run2 = captured.scope!.beginChannel("load")!;
    const staleRes = await run1.awaitCurrent(Promise.reject(new Error("stale load failed")));
    expect(staleRes.ok).toBe(false);
    await expect(run2.awaitCurrent(Promise.reject(new Error("active load failed")))).rejects.toThrow(
      "active load failed",
    );
  });
});
