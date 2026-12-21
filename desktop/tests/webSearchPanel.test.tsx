import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { WebSearchServiceConfig } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import { SettingsCreateActionProvider, ToastHost } from "@/designsystem";
import { ToolsHubSection } from "@/features/tools/ToolsHubSection";
import { WebSearchPanel } from "@/features/tools/WebSearchPanel";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

function makeClient(overrides: Partial<Record<keyof MioBackendClient, unknown>> = {}): MioBackendClient {
  return {
    getWebSearchSettings: vi.fn().mockResolvedValue({ services: [] }),
    saveWebSearchService: vi.fn().mockResolvedValue(undefined),
    toggleWebSearchService: vi.fn().mockResolvedValue(undefined),
    deleteWebSearchService: vi.fn().mockResolvedValue(undefined),
    queryWebSearch: vi.fn().mockResolvedValue({ query: "", results: [] }),
    ...overrides,
  } as unknown as MioBackendClient;
}

function renderPanel(createSignal = 0) {
  return render(
    <SettingsCreateActionProvider value={{ label: "新建搜索引擎", onClick: () => {} }}>
      <ToastHost />
      <WebSearchPanel createSignal={createSignal} />
    </SettingsCreateActionProvider>,
  );
}

function selectByLabelAndValue(label: string, value: string) {
  fireEvent.click(screen.getByLabelText(label));
  const opt = screen
    .getAllByRole("option")
    .find((el) => el.getAttribute("data-value") === value);
  expect(opt).toBeDefined();
  fireEvent.click(opt!);
}

describe("WebSearchPanel [BUG-0012] SearXNG 实例地址校验、检索测试拦截、引擎切换清洗与异常兜底", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    usePageCacheStore.setState({ scopeRevisions: {} });
  });

  afterEach(() => {
    for (const el of screen.queryAllByText("搜索服务已保存")) {
      fireEvent.click(el);
    }
  });

  it("保存非法/空/非 http(s)/含空格 SearXNG URL 时在前端拦截展示 StatusBanner、不发 PUT 且保留草稿", async () => {
    const client = makeClient();
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = renderPanel(0);
    await waitFor(() => expect(client.getWebSearchSettings).toHaveBeenCalledTimes(1));

    rerender(
      <SettingsCreateActionProvider value={{ label: "新建搜索引擎", onClick: () => {} }}>
        <ToastHost />
        <WebSearchPanel createSignal={1} />
      </SettingsCreateActionProvider>,
    );

    const nameInput = await screen.findByLabelText("显示名称");
    fireEvent.change(nameInput, { target: { value: "测试SearXNG" } });
    selectByLabelAndValue("搜索引擎类型", "SEARXNG");

    const urlInput = await screen.findByLabelText("SearXNG 实例地址");

    // 反例 1：非法相对字符串 invalid-url
    fireEvent.change(urlInput, { target: { value: "invalid-url" } });
    fireEvent.click(screen.getByRole("button", { name: "保存服务" }));

    const banner = await screen.findByRole("status");
    expect(banner).toHaveAttribute("data-status", "error");
    expect(banner.textContent).toContain(
      "SearXNG 实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
    );
    expect(screen.queryByText("搜索服务已保存")).not.toBeInTheDocument();
    expect(client.saveWebSearchService).not.toHaveBeenCalled();
    expect(screen.queryByText(/搜索引擎（1）/)).not.toBeInTheDocument();
    expect(screen.getByLabelText("显示名称")).toHaveValue("测试SearXNG");
    expect(screen.getByLabelText("SearXNG 实例地址")).toHaveValue("invalid-url");

    // 反例 2：空串与纯空白
    for (const blank of ["", "   "]) {
      fireEvent.change(urlInput, { target: { value: blank } });
      fireEvent.click(screen.getByRole("button", { name: "保存服务" }));
      const b = await screen.findByRole("status");
      expect(b).toHaveAttribute("data-status", "error");
      expect(b.textContent).toContain("请填写 SearXNG 实例地址");
    }

    // 反例 3：非 http/https 协议
    fireEvent.change(urlInput, { target: { value: "ftp://searx.example.com" } });
    fireEvent.click(screen.getByRole("button", { name: "保存服务" }));
    expect((await screen.findByRole("status")).textContent).toContain(
      "SearXNG 实例地址 格式无效：仅支持 http:// 或 https:// 协议（当前为 ftp://）",
    );

    // 反例 4：含空格 URL
    fireEvent.change(urlInput, { target: { value: "https://a b.com" } });
    fireEvent.click(screen.getByRole("button", { name: "保存服务" }));
    expect((await screen.findByRole("status")).textContent).toContain(
      "SearXNG 实例地址 格式无效：不能包含空格或换行",
    );

    expect(client.saveWebSearchService).not.toHaveBeenCalled();
  });

  it("检索测试页签在非法或空 SearXNG URL 下内联报错且不发 POST /web-search/query，绝不出现 builder error", async () => {
    const client = makeClient();
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = renderPanel(0);
    await waitFor(() => expect(client.getWebSearchSettings).toHaveBeenCalled());

    rerender(
      <SettingsCreateActionProvider value={{ label: "新建搜索引擎", onClick: () => {} }}>
        <ToastHost />
        <WebSearchPanel createSignal={1} />
      </SettingsCreateActionProvider>,
    );

    fireEvent.change(await screen.findByLabelText("显示名称"), { target: { value: "测试SearXNG" } });
    selectByLabelAndValue("搜索引擎类型", "SEARXNG");
    fireEvent.change(await screen.findByLabelText("SearXNG 实例地址"), {
      target: { value: "invalid-url" },
    });

    // 切换到检索测试页签并点击测试检索
    fireEvent.click(screen.getByRole("tab", { name: "检索测试" }));
    fireEvent.click(screen.getByRole("button", { name: "测试检索" }));

    expect(
      await screen.findByText(/SearXNG 实例地址 格式无效/),
    ).toBeInTheDocument();
    expect(document.body.textContent).not.toContain("builder error");
    expect(client.queryWebSearch).not.toHaveBeenCalled();

    // 切回清空 instanceUrl 再测
    fireEvent.click(screen.getByRole("tab", { name: "引擎配置" }));
    fireEvent.change(await screen.findByLabelText("SearXNG 实例地址"), { target: { value: "" } });
    fireEvent.click(screen.getByRole("tab", { name: "检索测试" }));
    fireEvent.click(screen.getByRole("button", { name: "测试检索" }));

    expect(await screen.findByText("请填写 SearXNG 实例地址")).toBeInTheDocument();
    expect(client.queryWebSearch).not.toHaveBeenCalled();
  });

  it("引擎从 SEARXNG 切换到 ZHIPU 时清空陈旧 instanceUrl、错误横幅与测试结果并可正常保存", async () => {
    const persisted: WebSearchServiceConfig[] = [];
    const client = makeClient({
      getWebSearchSettings: vi.fn().mockImplementation(async () => ({ services: [...persisted] })),
      saveWebSearchService: vi.fn().mockImplementation(async (svc: WebSearchServiceConfig) => {
        persisted.splice(0, persisted.length, svc);
      }),
    });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = renderPanel(0);
    await waitFor(() => expect(client.getWebSearchSettings).toHaveBeenCalled());

    rerender(
      <SettingsCreateActionProvider value={{ label: "新建搜索引擎", onClick: () => {} }}>
        <ToastHost />
        <WebSearchPanel createSignal={1} />
      </SettingsCreateActionProvider>,
    );

    fireEvent.change(await screen.findByLabelText("显示名称"), { target: { value: "智谱搜索" } });
    selectByLabelAndValue("搜索引擎类型", "SEARXNG");
    fireEvent.change(await screen.findByLabelText("SearXNG 实例地址"), {
      target: { value: "invalid-url" },
    });
    fireEvent.click(screen.getByRole("button", { name: "保存服务" }));
    expect(await screen.findByRole("status")).toHaveAttribute("data-status", "error");

    // 切换为 ZHIPU：清空错误横幅与隐藏的陈旧 instanceUrl
    selectByLabelAndValue("搜索引擎类型", "ZHIPU");
    expect(screen.queryByRole("status")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "保存服务" }));
    await waitFor(() => expect(client.saveWebSearchService).toHaveBeenCalledTimes(1));
    const savedArg = (client.saveWebSearchService as ReturnType<typeof vi.fn>).mock
      .calls[0][0] as WebSearchServiceConfig;
    expect(savedArg.connection?.engine).toBe("ZHIPU");
    expect(savedArg.connection?.instanceUrl).toBe("");
    expect(await screen.findByText("搜索服务已保存")).toBeInTheDocument();
  });

  it("正例边界：修正为带首尾空格的合法 SearXNG URL 后清空错误、裁剪保存、展示 Toast 并更新列表", async () => {
    const persisted: WebSearchServiceConfig[] = [];
    const client = makeClient({
      getWebSearchSettings: vi.fn().mockImplementation(async () => ({ services: [...persisted] })),
      saveWebSearchService: vi.fn().mockImplementation(async (svc: WebSearchServiceConfig) => {
        persisted.splice(0, persisted.length, svc);
      }),
    });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = renderPanel(0);
    await waitFor(() => expect(client.getWebSearchSettings).toHaveBeenCalled());

    rerender(
      <SettingsCreateActionProvider value={{ label: "新建搜索引擎", onClick: () => {} }}>
        <ToastHost />
        <WebSearchPanel createSignal={1} />
      </SettingsCreateActionProvider>,
    );

    fireEvent.change(await screen.findByLabelText("显示名称"), { target: { value: "测试SearXNG" } });
    selectByLabelAndValue("搜索引擎类型", "SEARXNG");
    fireEvent.change(await screen.findByLabelText("SearXNG 实例地址"), {
      target: { value: "invalid-url" },
    });
    fireEvent.click(screen.getByRole("button", { name: "保存服务" }));
    expect(await screen.findByRole("status")).toHaveAttribute("data-status", "error");

    // 触发后台 SSE scopeRev 刷新，不应冲掉未保存草稿与错误横幅
    await act(async () => {
      usePageCacheStore.getState().bumpScope("web_search");
    });
    expect(screen.getByLabelText("SearXNG 实例地址")).toHaveValue("invalid-url");
    expect(screen.getByRole("status")).toHaveAttribute("data-status", "error");

    // 修正为带首尾空白的合法 URL 并保存
    fireEvent.change(screen.getByLabelText("SearXNG 实例地址"), {
      target: { value: "  https://searx.example.com  " },
    });
    fireEvent.click(screen.getByRole("button", { name: "保存服务" }));

    await waitFor(() => expect(client.saveWebSearchService).toHaveBeenCalledTimes(1));
    const savedArg = (client.saveWebSearchService as ReturnType<typeof vi.fn>).mock
      .calls[0][0] as WebSearchServiceConfig;
    expect(savedArg.connection?.instanceUrl).toBe("https://searx.example.com");

    expect(await screen.findByText("搜索服务已保存")).toBeInTheDocument();
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
    expect(screen.getByText("搜索引擎（1）")).toBeInTheDocument();
    expect(screen.getByText("SEARXNG")).toBeInTheDocument();
    expect(screen.getByLabelText("SearXNG 实例地址")).toHaveValue("https://searx.example.com");
  });

  it("删除弹窗与初始加载失败时捕获异常并展示干净错误文案（不抛出未捕获拒绝）", async () => {
    const existing: WebSearchServiceConfig = {
      id: "ws-1",
      toolName: "searx_1",
      displayName: "测试SearXNG",
      description: "",
      enabled: true,
      connection: {
        engine: "SEARXNG",
        apiKey: "",
        instanceUrl: "https://searx.example.com",
        zhipuEngine: "search_pro",
      },
    };
    const client = makeClient({
      getWebSearchSettings: vi.fn().mockResolvedValue({ services: [existing] }),
      deleteWebSearchService: vi.fn().mockRejectedValue(new Error("删除失败：后端拒绝")),
    });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    renderPanel(0);
    await screen.findByDisplayValue("测试SearXNG");

    fireEvent.click(screen.getByRole("button", { name: "删除服务" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));

    const banner = await screen.findByRole("status");
    expect(banner).toHaveAttribute("data-status", "error");
    expect(banner.textContent).toBe("删除失败：后端拒绝");
  });

  it("保存非法工具名时在前端直接拦截不发 PUT", async () => {
    const client = makeClient();
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = renderPanel(0);
    await waitFor(() => expect(client.getWebSearchSettings).toHaveBeenCalledTimes(1));
    rerender(
      <SettingsCreateActionProvider value={{ label: "新建搜索引擎", onClick: () => {} }}>
        <ToastHost />
        <WebSearchPanel createSignal={1} />
      </SettingsCreateActionProvider>,
    );

    fireEvent.change(await screen.findByLabelText("显示名称"), { target: { value: "智谱" } });
    fireEvent.change(screen.getByLabelText("工具名（供模型调用）"), {
      target: { value: "123_非法" },
    });
    fireEvent.click(screen.getByRole("button", { name: "保存服务" }));

    const banner = await screen.findByRole("status");
    expect(banner).toHaveAttribute("data-status", "error");
    expect(banner.textContent).toContain("工具名须以英文字母开头");
    expect(client.saveWebSearchService).not.toHaveBeenCalled();
  });

  it("工具集合收口为三源结构，网络搜索动态工具与服务配置内嵌于本地工具且兼容 tools_search 深链", async () => {
    const mockClient = {
      ...makeClient({
        getWebSearchSettings: vi.fn().mockResolvedValue({
          services: [
            {
              id: "ws-zhipu",
              toolName: "zhipu_news",
              displayName: "智谱资讯",
              description: "中文新闻搜索",
              enabled: true,
              connection: { engine: "ZHIPU", apiKey: "sk-1", instanceUrl: "", zhipuEngine: "search_pro" },
            },
          ],
        }),
      }),
      listToolCatalog: vi.fn().mockResolvedValue([
        {
          name: "zhipu_news",
          description: "智谱资讯（智谱）：中文新闻搜索",
          group: "web_search_api",
          source: "LOCAL",
          access: "READ",
          executionMode: "AUTO",
          inputSchema: {},
        },
        {
          name: "my_searx",
          description: "自建 SearXNG（SearXNG）：搜索公开网页",
          group: "web_search_api",
          source: "LOCAL",
          access: "READ",
          executionMode: "AUTO",
          inputSchema: {},
        },
      ]),
      getToolDescriptions: vi.fn().mockResolvedValue({}),
      getToolSettings: vi.fn().mockResolvedValue({ vercelGatewayApiKey: "", hanimeCookie: "" }),
      setToolDescription: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;

    useNavStore.setState({ settingsSection: "tools", settingsSubTab: null });
    useNodeStore.setState({
      client: mockClient,
      activeNodeId: "n-hub",
      serverInfo: { name: "mio", version: "1.0", capabilities: ["web_search", "plugins"] } as never,
    });

    const { rerender } = render(<ToolsHubSection createSignal={0} />);
    expect(screen.queryByRole("tab", { name: "联网搜索" })).not.toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "本地工具" })).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "MCP 服务" })).toBeInTheDocument();
    expect(screen.getByRole("tab", { name: "插件管理" })).toBeInTheDocument();

    // 默认「本地工具 → 网络搜索 → 已注册工具（2）」使用统一 ToolDescriptionCard 展示动态注册工具
    await waitFor(() => {
      expect(screen.getByText("zhipu_news")).toBeInTheDocument();
      expect(screen.getByText("my_searx")).toBeInTheDocument();
      expect(screen.getByRole("tab", { name: "已注册工具（2）" })).toBeInTheDocument();
    });

    // 深链 openSettingsSection("tools_search") 直达「本地工具 → 网络搜索 → 搜索服务」内嵌模式
    act(() => {
      useNavStore.getState().openSettingsSection("tools_search");
    });
    rerender(<ToolsHubSection createSignal={0} />);
    await waitFor(() => {
      expect(screen.getByRole("button", { name: "新建搜索引擎" })).toBeInTheDocument();
      expect(screen.getByDisplayValue("智谱资讯")).toBeInTheDocument();
    });
    // 内嵌模式不出现独立双栏列表头「搜索引擎（1）」
    expect(screen.queryByText("搜索引擎（1）")).not.toBeInTheDocument();
  });
});
