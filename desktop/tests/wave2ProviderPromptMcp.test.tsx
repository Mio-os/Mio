import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { McpServer, Provider } from "@/api/configTypes";
import { MioApiError } from "@/api/httpTransport";
import type { MioBackendClient } from "@/api/mioClient";
import { SettingsCreateActionProvider } from "@/designsystem";
import { PromptsSection } from "@/features/prompts/PromptsSection";
import { ImageProvidersSection } from "@/features/provider/ImageProvidersSection";
import { ProvidersSection } from "@/features/provider/ProvidersSection";
import { VideoProvidersSection } from "@/features/provider/VideoProvidersSection";
import { VoiceProvidersSection } from "@/features/provider/VoiceProvidersSection";
import { McpServersPanel } from "@/features/tools/McpServersPanel";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

function makeBaseClient(overrides: Partial<Record<keyof MioBackendClient, unknown>> = {}): MioBackendClient {
  return {
    listProviders: vi.fn().mockResolvedValue([]),
    listModels: vi.fn().mockResolvedValue([]),
    upsertProvider: vi.fn(),
    deleteProvider: vi.fn().mockResolvedValue(true),
    testProviderConnection: vi.fn(),
    fetchRemoteModels: vi.fn().mockResolvedValue([]),
    listImageProfiles: vi.fn().mockResolvedValue([]),
    getImageProfileAccess: vi.fn().mockResolvedValue(null),
    saveImageProfile: vi.fn().mockResolvedValue(true),
    deleteImageProfile: vi.fn().mockResolvedValue(true),
    listVideoProfiles: vi.fn().mockResolvedValue([]),
    getVideoProfileAccess: vi.fn().mockResolvedValue(null),
    saveVideoProfile: vi.fn().mockResolvedValue(true),
    deleteVideoProfile: vi.fn().mockResolvedValue(true),
    listVoiceProfiles: vi.fn().mockResolvedValue([]),
    saveVoiceProfiles: vi.fn().mockResolvedValue(true),
    listPresets: vi.fn().mockResolvedValue([]),
    listRegexScripts: vi.fn().mockResolvedValue([]),
    listRegexGroups: vi.fn().mockResolvedValue([]),
    upsertRegexScript: vi.fn().mockResolvedValue({}),
    listMcpServers: vi.fn().mockResolvedValue([]),
    upsertMcpServer: vi.fn().mockResolvedValue({}),
    invalidateMcpServer: vi.fn().mockResolvedValue(true),
    getMcpRuntimeSnapshot: vi.fn().mockResolvedValue({
      connectionStates: {},
      serverStatuses: {},
      cachedToolCounts: {},
      cachedTools: [],
    }),
    getMcpOAuthState: vi.fn().mockResolvedValue({ authorizedServerIds: [] }),
    getToolSettings: vi.fn().mockResolvedValue({ mcpLongTaskServerIds: [] }),
    setMcpOAuthToken: vi.fn().mockResolvedValue(true),
    startMcpOAuth: vi.fn().mockResolvedValue("https://auth.example.com"),
    submitMcpOAuthCallback: vi.fn().mockResolvedValue({ handled: true, success: true }),
    listMcpPrompts: vi.fn().mockResolvedValue([]),
    listMcpResources: vi.fn().mockResolvedValue([]),
    listMcpSkills: vi.fn().mockResolvedValue({ skills: [] }),
    checkMcpServer: vi.fn(),
    ...overrides,
  } as unknown as MioBackendClient;
}

describe("Wave 2 [P1 #6/#7 + P2 #24/#25] MCP 服务草稿 OAuth 守卫、URL 校验、防截断与取消返回", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("[#6 + #25] 未保存新建草稿切到 OAuth 时禁用按钮不发请求、保留草稿，且点击取消回退空态", async () => {
    const client = makeBaseClient();
    useNodeStore.setState({ client, activeNodeId: "n1" });

    let signal = 0;
    const { rerender } = render(
      <SettingsCreateActionProvider value={{ label: "新建 MCP 服务", onClick: () => {} }}>
        <McpServersPanel createSignal={signal} />
      </SettingsCreateActionProvider>,
    );
    await waitFor(() => expect(client.listMcpServers).toHaveBeenCalled());

    // 触发新建草稿
    signal = 1;
    rerender(
      <SettingsCreateActionProvider value={{ label: "新建 MCP 服务", onClick: () => {} }}>
        <McpServersPanel createSignal={signal} />
      </SettingsCreateActionProvider>,
    );

    const nameInput = await screen.findByLabelText("名称");
    const urlInput = screen.getByLabelText("服务 URL");
    fireEvent.change(nameInput, { target: { value: "DraftMCP" } });
    fireEvent.change(urlInput, { target: { value: "http://127.0.0.1:3100/mcp" } });

    // 切到 OAuth 页签
    fireEvent.click(screen.getByRole("tab", { name: "OAuth" }));
    expect(
      screen.getByText("请先保存 MCP 服务配置后再配置 OAuth Token"),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "生成授权链接" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "提交回调" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "写入 Token" })).toBeDisabled();

    // 尝试点击写入 Token 不发任何网络请求
    fireEvent.click(screen.getByRole("button", { name: "写入 Token" }));
    expect(client.setMcpOAuthToken).not.toHaveBeenCalled();

    // 切回服务配置，草稿内容完整保留
    fireEvent.click(screen.getByRole("tab", { name: "服务配置" }));
    expect(screen.getByLabelText("名称")).toHaveValue("DraftMCP");
    expect(screen.getByLabelText("服务 URL")).toHaveValue("http://127.0.0.1:3100/mcp");

    // 点击取消回到空态
    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    expect(screen.queryByLabelText("名称")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "新建 MCP 服务" })).toBeInTheDocument();
  });

  it("[#7 + #24] 非法 MCP URL 保存前拦截并展示中文错误；合法 MCP 保存后左栏采用 288px 防截断布局", async () => {
    const savedServer: McpServer = {
      id: "mcp-1",
      name: "GoodMCP",
      transport: "HTTP",
      url: "http://127.0.0.1:3100/mcp",
      command: "",
      args: [],
      headersJson: "",
      enabled: true,
    };
    const listMock = vi.fn().mockResolvedValueOnce([]).mockResolvedValue([savedServer]);
    const client = makeBaseClient({ listMcpServers: listMock });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender, container } = render(
      <SettingsCreateActionProvider value={{ label: "新建 MCP 服务", onClick: () => {} }}>
        <McpServersPanel createSignal={0} />
      </SettingsCreateActionProvider>,
    );
    await waitFor(() => expect(listMock).toHaveBeenCalled());

    rerender(
      <SettingsCreateActionProvider value={{ label: "新建 MCP 服务", onClick: () => {} }}>
        <McpServersPanel createSignal={1} />
      </SettingsCreateActionProvider>,
    );

    fireEvent.change(await screen.findByLabelText("名称"), { target: { value: "QA-MCP" } });
    fireEvent.change(screen.getByLabelText("服务 URL"), { target: { value: "bad-url" } });
    fireEvent.click(screen.getByRole("button", { name: "保存配置" }));

    const banner = await screen.findByRole("status");
    expect(banner).toHaveAttribute("data-status", "error");
    expect(banner.textContent).toContain("MCP 服务 URL 格式无效");
    expect(banner.textContent).not.toContain('{"code"');
    expect(client.upsertMcpServer).not.toHaveBeenCalled();

    // 改为合法 URL 保存成功，左栏宽度为 288px 且标题完整渲染「MCP 服务（1）」
    fireEvent.change(screen.getByLabelText("服务 URL"), {
      target: { value: "http://127.0.0.1:3100/mcp" },
    });
    fireEvent.click(screen.getByRole("button", { name: "保存配置" }));
    await waitFor(() => expect(client.upsertMcpServer).toHaveBeenCalledTimes(1));
    await screen.findByRole("heading", { name: "MCP 服务（1）" });
    const grid = container.querySelector<HTMLElement>('[style*="--mio-md-left"]');
    expect(grid?.style.getPropertyValue("--mio-md-left")).toBe("288px");
  });

  it("[BUG-0011] MCP 404 探测与提示/资源/技能子页签展示 MCP 域中文文案（零 LLM 术语），SSE 刷新不吞横幅且 200 恢复为已连通", async () => {
    usePageCacheStore.getState().switchNode("n-mcp-404");
    const mcp404Msg =
      "MCP 接口不存在（404）：请检查 MCP 服务 URL 与路径是否正确：Unknown POST path: /mcp";
    const forbiddenLlmTerms = ["模型 ID", "API 密钥", "提供商设置", "该模型", "余额不足"];
    const savedServer: McpServer = {
      id: "mcp-404",
      name: "Mcp404Probe",
      transport: "HTTP",
      url: "http://127.0.0.1:60200/mcp",
      command: "",
      args: [],
      headersJson: "",
      enabled: true,
    };
    const failedSnap = {
      connectionStates: { "mcp-404": "Failed" },
      serverStatuses: {
        "mcp-404": {
          mode: "STREAMABLE_HTTP",
          serverName: "Mcp404Probe",
          supportsTasks: false,
          authRequired: false,
          errorMessage: mcp404Msg,
        },
      },
      cachedToolCounts: {},
      cachedTools: [],
    };
    const okSnap = {
      connectionStates: { "mcp-404": "Connected" },
      serverStatuses: {
        "mcp-404": {
          protocolVersion: "2025-11-25",
          mode: "STREAMABLE_HTTP",
          serverName: "Mcp404Probe",
          supportsTasks: false,
          authRequired: false,
        },
      },
      cachedToolCounts: { "mcp-404": 1 },
      cachedTools: [
        {
          name: "ping_tool",
          description: "Ping",
          source: "MCP",
          group: "mcp-404",
          approval: "ALLOW",
          access: "READ",
        },
      ],
    };

    const getSnapMock = vi
      .fn()
      .mockResolvedValueOnce({
        connectionStates: {},
        serverStatuses: {},
        cachedToolCounts: {},
        cachedTools: [],
      })
      .mockResolvedValueOnce(failedSnap)
      .mockResolvedValue(okSnap);
    const checkMock = vi
      .fn()
      .mockImplementationOnce(async () => {
        // 模拟服务端在 check 返回前发射 SSE invalidate(mcp_runtime)
        usePageCacheStore.getState().bumpScope("mcp_runtime");
        return failedSnap;
      })
      .mockImplementationOnce(async () => {
        usePageCacheStore.getState().bumpScope("mcp_runtime");
        return okSnap;
      });
    const listPromptsMock = vi
      .fn()
      .mockRejectedValueOnce(new MioApiError(mcp404Msg, { status: 502, code: "INTERNAL_ERROR" }));
    const listResourcesMock = vi
      .fn()
      .mockRejectedValueOnce(new MioApiError(mcp404Msg, { status: 502, code: "INTERNAL_ERROR" }));
    const listSkillsMock = vi
      .fn()
      .mockRejectedValueOnce(new MioApiError(mcp404Msg, { status: 502, code: "INTERNAL_ERROR" }));
    const listToolsMock = vi.fn().mockResolvedValue(okSnap.cachedTools);

    const client = makeBaseClient({
      listMcpServers: vi.fn().mockResolvedValue([savedServer]),
      getMcpRuntimeSnapshot: getSnapMock,
      checkMcpServer: checkMock,
      listMcpServerTools: listToolsMock,
      listMcpPrompts: listPromptsMock,
      listMcpResources: listResourcesMock,
      listMcpSkills: listSkillsMock,
    });
    useNodeStore.setState({ client, activeNodeId: "n-mcp-404" });

    render(
      <SettingsCreateActionProvider value={{ label: "新建 MCP 服务", onClick: () => {} }}>
        <McpServersPanel createSignal={0} />
      </SettingsCreateActionProvider>,
    );
    await screen.findByDisplayValue("Mcp404Probe");

    // 1. 反例：点击探测连通触发 404，同时收到 SSE mcp_runtime 刷新 -> StatusBanner 与内联错误框同时保留精确 MCP 文案
    fireEvent.click(screen.getByRole("button", { name: "探测连通" }));
    await waitFor(() => expect(getSnapMock).toHaveBeenCalledTimes(2));
    const banner = await screen.findByRole("status");
    expect(banner).toHaveAttribute("data-status", "error");
    expect(banner.textContent).toBe(mcp404Msg);
    for (const term of forbiddenLlmTerms) {
      expect(banner.textContent).not.toContain(term);
    }
    expect(screen.getAllByText(mcp404Msg).length).toBeGreaterThanOrEqual(2);

    // 2. 反例：依次切到 提示模板 / 资源 / 技能 子页签 -> StatusBanner 均展示精确 MCP 404 文案且无崩白
    for (const tabLabel of ["提示模板", "资源", "技能"] as const) {
      fireEvent.click(screen.getByRole("tab", { name: tabLabel }));
      const tabBanner = await screen.findByRole("status");
      expect(tabBanner).toHaveAttribute("data-status", "error");
      expect(tabBanner.textContent).toBe(mcp404Msg);
      for (const term of forbiddenLlmTerms) {
        expect(tabBanner.textContent).not.toContain(term);
      }
      expect(screen.getByText("暂无")).toBeInTheDocument();
    }

    // 3. 正例恢复：切回服务配置并再次探测 200 -> 切到工具页签且左栏状态变更为「已连通」
    fireEvent.click(screen.getByRole("tab", { name: "服务配置" }));
    fireEvent.click(screen.getByRole("button", { name: "探测连通" }));
    await waitFor(() => expect(listToolsMock).toHaveBeenCalledTimes(1));
    expect(await screen.findByText("已连通")).toBeInTheDocument();
    expect(await screen.findByText("ping_tool")).toBeInTheDocument();
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
  });
});

describe("Wave 2 [P1 #8/#9] 显示正则语法校验与未分组统一语义", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("非法正则 [unclosed( 与 /abc/z 拦截不落库；合法正则以 groupId=null 保存且零「未分类」分裂", async () => {
    const saved = {
      id: "rx-1",
      name: "StripThink",
      groupId: null,
      scope: "GLOBAL" as const,
      findRegex: "/<think>[\\s\\S]*?<\\/think>/gi",
      replaceString: "",
      trimStrings: [],
      placement: ["AI_OUTPUT" as const],
      disabled: false,
      minDepth: null,
      maxDepth: null,
      sortOrder: 0,
    };
    const listRegexMock = vi.fn().mockResolvedValueOnce([]).mockResolvedValue([saved]);
    const client = makeBaseClient({ listRegexScripts: listRegexMock });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = render(<PromptsSection mode="regex" createSignal={0} />);
    await waitFor(() => expect(listRegexMock).toHaveBeenCalled());

    rerender(<PromptsSection mode="regex" createSignal={1} />);

    fireEvent.change(await screen.findByLabelText("名称"), { target: { value: "BadRegex" } });
    fireEvent.change(screen.getByLabelText("查找正则"), { target: { value: "[unclosed(" } });
    fireEvent.click(screen.getByRole("button", { name: "添加脚本" }));

    expect(await screen.findByRole("status")).toHaveTextContent("正则表达式语法错误");
    expect(client.upsertRegexScript).not.toHaveBeenCalled();

    // 非法标志 /abc/z 同样拦截
    fireEvent.change(screen.getByLabelText(/^查找正则/), { target: { value: "/abc/z" } });
    fireEvent.click(screen.getByRole("button", { name: "添加脚本" }));
    expect(await screen.findByRole("status")).toHaveTextContent("不支持的标志");
    expect(client.upsertRegexScript).not.toHaveBeenCalled();

    // 改为合法正则保存，groupId=null 且无「未分类」分裂
    fireEvent.change(screen.getByLabelText(/^查找正则/), {
      target: { value: "/<think>[\\s\\S]*?<\\/think>/gi" },
    });
    fireEvent.click(screen.getByRole("button", { name: "添加脚本" }));
    await waitFor(() => expect(client.upsertRegexScript).toHaveBeenCalledTimes(1));
    expect(vi.mocked(client.upsertRegexScript).mock.calls[0][0].groupId).toBeNull();

    await waitFor(() => {
      expect(screen.getByText("全部 (1)")).toBeInTheDocument();
      expect(screen.getByText("未分组 (1)")).toBeInTheDocument();
    });
    expect(screen.queryByText(/未分类/)).not.toBeInTheDocument();
  });
});

describe("Wave 2 [P1 #5/#10/#11 + P2 #25] 提供商名称必填、URL 校验、绿/红连通语义与取消返回", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("[#11 + #10 + #5 + #25] 通用模型拦截空名与非法 URL，连通成功显绿底完整摘要、失败显红底原因，且支持取消", async () => {
    const testMock = vi
      .fn()
      .mockResolvedValueOnce({
        ok: true,
        text: "[Mio-Mock 回复] 服务连通正常",
        error: null,
      })
      .mockResolvedValueOnce({
        ok: false,
        text: "",
        error: "无法连接服务器：connection refused",
      });
    const client = makeBaseClient({
      testProviderConnection: testMock,
      upsertProvider: vi.fn().mockImplementation(async (p: Provider) => p),
    });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = render(
      <SettingsCreateActionProvider value={{ label: "新建通用模型提供商", onClick: () => {} }}>
        <ProvidersSection createSignal={0} />
      </SettingsCreateActionProvider>,
    );
    await waitFor(() => expect(client.listProviders).toHaveBeenCalled());

    rerender(
      <SettingsCreateActionProvider value={{ label: "新建通用模型提供商", onClick: () => {} }}>
        <ProvidersSection createSignal={1} />
      </SettingsCreateActionProvider>,
    );

    // #11：空名 / 纯空格时「保存配置」禁用，绝不静默回退为协议名 OpenAI
    const saveBtn = await screen.findByRole("button", { name: "保存配置" });
    expect(saveBtn).toBeDisabled();
    fireEvent.change(screen.getByLabelText("名称"), { target: { value: "   " } });
    expect(saveBtn).toBeDisabled();
    expect(client.upsertProvider).not.toHaveBeenCalled();

    // #10：非法 Base URL 拦截保存与测试连通
    fireEvent.change(screen.getByLabelText("名称"), { target: { value: "MockLocal" } });
    fireEvent.change(screen.getByLabelText("Base URL"), { target: { value: "not-a-url-at-all" } });
    fireEvent.click(saveBtn);
    expect(await screen.findByRole("status")).toHaveTextContent("Base URL 格式无效");
    expect(client.upsertProvider).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole("button", { name: "测试连通" }));
    expect(await screen.findByRole("status")).toHaveTextContent("Base URL 格式无效");
    expect(testMock).not.toHaveBeenCalled();

    // #5 正例：合法 Base URL 连通成功显示绿语义 data-status="success" + 耗时 + 完整回复
    fireEvent.change(screen.getByLabelText("Base URL"), {
      target: { value: "http://127.0.0.1:18080/v1" },
    });
    fireEvent.click(screen.getByRole("button", { name: "测试连通" }));
    await waitFor(() => expect(testMock).toHaveBeenCalledTimes(1));
    const okBanner = await screen.findByRole("status");
    expect(okBanner).toHaveAttribute("data-status", "success");
    expect(okBanner.className).toContain("--mio-success");
    expect(okBanner.textContent).toMatch(/^连通成功（\d+ ms）：\[Mio-Mock 回复\] 服务连通正常$/);

    // #5 反例：失败显示红语义 data-status="error" + 连通失败原因
    fireEvent.click(screen.getByRole("button", { name: "测试连通" }));
    await waitFor(() => expect(testMock).toHaveBeenCalledTimes(2));
    const errBanner = await screen.findByRole("status");
    expect(errBanner).toHaveAttribute("data-status", "error");
    expect(errBanner.textContent).toContain("连通失败：无法连接服务器");

    // #25：点击取消干净返回空态
    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    expect(screen.queryByLabelText("名称")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "新建通用模型提供商" })).toBeInTheDocument();
  });

  it("[BUG-0003] 获取远端模型 500/429 展示中文错误横幅且零裸 JSON/零重复前缀，故障恢复后清空错误并打开选择器", async () => {
    const savedProvider: Provider = {
      id: "prov-mock",
      name: "MockLocal",
      type: "OpenAI",
      baseUrl: "http://127.0.0.1:58942/v1",
      apiKey: "sk-mock",
      path: "",
      enabled: true,
      kind: "MODEL",
      thinkingPassback: true,
    };
    const fetchRemoteMock = vi
      .fn()
      .mockRejectedValueOnce(
        new MioApiError(
          "服务端错误（500）：服务暂时不可用，请稍后重试：Injected Mock HTTP 500 on /v1/models",
          { status: 502, code: "REMOTE_MODELS_FAILED" },
        ),
      )
      .mockRejectedValueOnce(
        new MioApiError(
          "触发限流（429）：请求过频或余额不足，请稍后重试：Injected Mock Rate Limit 429 on /v1/models",
          { status: 502, code: "REMOTE_MODELS_FAILED" },
        ),
      )
      .mockRejectedValueOnce(
        new MioApiError("获取远端模型失败：上游超时", { status: 502, code: "REMOTE_MODELS_FAILED" }),
      )
      .mockResolvedValueOnce([
        {
          id: "prov-mock::mock-gpt-4o",
          wireId: "mock-gpt-4o",
          name: "Mock GPT-4o",
          providerId: "prov-mock",
          providerName: "MockLocal",
          type: "CHAT",
          inputModalities: ["TEXT"],
          outputModalities: ["TEXT"],
        },
        {
          id: "prov-mock::mock-embed",
          wireId: "mock-embed",
          name: "Mock Embed",
          providerId: "prov-mock",
          providerName: "MockLocal",
          type: "EMBEDDING",
          inputModalities: ["TEXT"],
          outputModalities: ["TEXT"],
        },
      ]);

    const client = makeBaseClient({
      listProviders: vi.fn().mockResolvedValue([savedProvider]),
      fetchRemoteModels: fetchRemoteMock,
    });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    render(<ProvidersSection createSignal={0} />);
    await waitFor(() => expect(client.listProviders).toHaveBeenCalled());

    fireEvent.click(await screen.findByRole("tab", { name: "模型列表" }));

    // 1. 反例：上游 500 -> 红底横幅带单前缀，零裸 JSON 与 HTTP 500:
    fireEvent.click(screen.getByRole("button", { name: "获取远端模型" }));
    const err500 = await screen.findByRole("status");
    expect(err500).toHaveAttribute("data-status", "error");
    expect(err500.textContent).toBe(
      "获取远端模型失败：服务端错误（500）：服务暂时不可用，请稍后重试：Injected Mock HTTP 500 on /v1/models",
    );
    expect(err500.textContent).not.toMatch(/[{}\[\]]|"error"|"type":|mock_fault|HTTP 500:/);

    // 2. 反例：上游 429 -> 红底横幅带单前缀，零裸 JSON 与 HTTP 429:
    fireEvent.click(screen.getByRole("button", { name: "获取远端模型" }));
    await waitFor(() => expect(fetchRemoteMock).toHaveBeenCalledTimes(2));
    const err429 = await screen.findByRole("status");
    expect(err429).toHaveAttribute("data-status", "error");
    expect(err429.textContent).toBe(
      "获取远端模型失败：触发限流（429）：请求过频或余额不足，请稍后重试：Injected Mock Rate Limit 429 on /v1/models",
    );
    expect(err429.textContent).not.toMatch(/[{}\[\]]|"error"|"type":|rate_limit_error|HTTP 429:/);

    // 3. 边界反例：已自带「获取远端模型失败」前缀时不得双重叠加
    fireEvent.click(screen.getByRole("button", { name: "获取远端模型" }));
    await waitFor(() => expect(fetchRemoteMock).toHaveBeenCalledTimes(3));
    const errNoDup = await screen.findByRole("status");
    expect(errNoDup.textContent).toBe("获取远端模型失败：上游超时");
    expect(errNoDup.textContent).not.toContain("获取远端模型失败：获取远端模型失败：");

    // 4. 正例恢复：故障清除后重新获取 -> 清空错误横幅、展示 info 计数并打开可选模型选择器
    fireEvent.click(screen.getByRole("button", { name: "获取远端模型" }));
    await waitFor(() => expect(fetchRemoteMock).toHaveBeenCalledTimes(4));
    const okBanner = await screen.findByRole("status");
    expect(okBanner).toHaveAttribute("data-status", "info");
    expect(okBanner.textContent).toBe("已获取 2 个远端模型");
    expect(screen.getByText("Mock GPT-4o")).toBeInTheDocument();
    expect(screen.getByText("Mock Embed")).toBeInTheDocument();
  });

  it("[#10 + #25] 图像 / 视频 / ASR / TTS 空态新建均支持 URL 校验与取消返回空态", async () => {
    const client = makeBaseClient();
    useNodeStore.setState({ client, activeNodeId: "n1" });

    // 图像渠道
    const imgRender = render(
      <SettingsCreateActionProvider value={{ label: "新建图像生成渠道", onClick: () => {} }}>
        <ImageProvidersSection createSignal={0} />
      </SettingsCreateActionProvider>,
    );
    await waitFor(() => expect(client.listImageProfiles).toHaveBeenCalled());
    imgRender.rerender(
      <SettingsCreateActionProvider value={{ label: "新建图像生成渠道", onClick: () => {} }}>
        <ImageProvidersSection createSignal={1} />
      </SettingsCreateActionProvider>,
    );
    fireEvent.change(await screen.findByLabelText("名称"), { target: { value: "ImgBad" } });
    fireEvent.change(screen.getByLabelText("Base URL"), { target: { value: "not-a-valid-url" } });
    fireEvent.click(screen.getByRole("button", { name: "保存图像渠道" }));
    expect(await screen.findByRole("status")).toHaveTextContent("Base URL 格式无效");
    expect(client.saveImageProfile).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    expect(screen.getByRole("button", { name: "新建图像生成渠道" })).toBeInTheDocument();
    imgRender.unmount();

    // 视频渠道
    const vidRender = render(
      <SettingsCreateActionProvider value={{ label: "新建视频生成渠道", onClick: () => {} }}>
        <VideoProvidersSection createSignal={0} />
      </SettingsCreateActionProvider>,
    );
    await waitFor(() => expect(client.listVideoProfiles).toHaveBeenCalled());
    vidRender.rerender(
      <SettingsCreateActionProvider value={{ label: "新建视频生成渠道", onClick: () => {} }}>
        <VideoProvidersSection createSignal={1} />
      </SettingsCreateActionProvider>,
    );
    fireEvent.change(await screen.findByLabelText("名称"), { target: { value: "VidBad" } });
    fireEvent.change(screen.getByLabelText("Base URL"), { target: { value: "not-a-valid-url" } });
    fireEvent.click(screen.getByRole("button", { name: "保存视频渠道" }));
    expect(await screen.findByRole("status")).toHaveTextContent("Base URL 格式无效");
    expect(client.saveVideoProfile).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    expect(screen.getByRole("button", { name: "新建视频生成渠道" })).toBeInTheDocument();
    vidRender.unmount();

    // 语音 ASR 渠道：空名禁用、非法非空 URL 拦截、空 URL 放行协议默认、取消回空态
    const asrRender = render(
      <SettingsCreateActionProvider value={{ label: "新建语音识别渠道", onClick: () => {} }}>
        <VoiceProvidersSection kind="asr" createSignal={0} />
      </SettingsCreateActionProvider>,
    );
    await waitFor(() => expect(client.listVoiceProfiles).toHaveBeenCalled());
    asrRender.rerender(
      <SettingsCreateActionProvider value={{ label: "新建语音识别渠道", onClick: () => {} }}>
        <VoiceProvidersSection kind="asr" createSignal={1} />
      </SettingsCreateActionProvider>,
    );
    const saveVoiceBtn = await screen.findByRole("button", { name: "保存语音渠道" });
    expect(saveVoiceBtn).toBeDisabled();
    fireEvent.change(screen.getByLabelText("名称"), { target: { value: "MyASR" } });
    fireEvent.change(screen.getByLabelText("Base URL（留空走协议默认）"), {
      target: { value: "not-a-valid-url" },
    });
    fireEvent.click(saveVoiceBtn);
    expect(await screen.findByRole("status")).toHaveTextContent("Base URL 格式无效");
    expect(client.saveVoiceProfiles).not.toHaveBeenCalled();

    // 清空 URL 走协议默认应允许保存
    fireEvent.change(screen.getByLabelText("Base URL（留空走协议默认）"), {
      target: { value: "" },
    });
    fireEvent.click(saveVoiceBtn);
    await waitFor(() => expect(client.saveVoiceProfiles).toHaveBeenCalledTimes(1));
    asrRender.unmount();

    // 语音 TTS 渠道取消回空态
    const ttsRender = render(
      <SettingsCreateActionProvider value={{ label: "新建语音合成渠道", onClick: () => {} }}>
        <VoiceProvidersSection kind="tts" createSignal={0} />
      </SettingsCreateActionProvider>,
    );
    await waitFor(() => expect(client.listVoiceProfiles).toHaveBeenCalled());
    ttsRender.rerender(
      <SettingsCreateActionProvider value={{ label: "新建语音合成渠道", onClick: () => {} }}>
        <VoiceProvidersSection kind="tts" createSignal={1} />
      </SettingsCreateActionProvider>,
    );
    expect(await screen.findByRole("button", { name: "取消" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    expect(screen.getByRole("button", { name: "新建语音合成渠道" })).toBeInTheDocument();
    ttsRender.unmount();
  });
});
