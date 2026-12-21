import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type {
  AdvancedImageProfile,
  AutomationTask,
  McpServer,
  MemoryFile,
  NetworkLogEntry,
  RegexScript,
  VideoProfile,
  WorkEnv,
} from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { Assistant, SessionConfig } from "@/api/types";
import { ToastHost } from "@/designsystem";
import { AssistantsSection } from "@/features/assistant/AssistantsSection";
import { AutomationEditorPanel } from "@/features/automation/AutomationEditorPanel";
import { MediaSection } from "@/features/data/MediaSection";
import { NetcaptureSection } from "@/features/debug/NetcaptureSection";
import { MemorySection } from "@/features/memory/MemorySection";
import { RegexEditorPanel } from "@/features/prompts/RegexEditorPanel";
import { ImageProvidersSection } from "@/features/provider/ImageProvidersSection";
import { VideoProvidersSection } from "@/features/provider/VideoProvidersSection";
import { GlobalConfigSection } from "@/features/settings/GlobalConfigSection";
import { SkillFilesPanel } from "@/features/skill/SkillFilesPanel";
import { formatStdioArgs, parseStdioArgs } from "@/features/tools/McpServerConfigForm";
import { McpServersPanel } from "@/features/tools/McpServersPanel";
import { WorkEnvFilesPanel } from "@/features/workenv/WorkEnvFilesPanel";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (err: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

beforeEach(() => {
  vi.clearAllMocks();
  usePageCacheStore.getState().switchNode("n-wave5b");
  useChatStore.setState({ workspaces: [], sessions: [], assistants: [], activeSessionId: null });
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  useNodeStore.setState({ client: null, activeNodeId: "", serverInfo: null });
});

describe("Wave 5B [MemorySection] 全局配置加载门禁、失败回滚与置顶保草稿", () => {
  it("getGlobalConfig 失败时禁用提取控件并阻止 PUT /config（绝不清库/覆写）", async () => {
    const updateGlobalConfig = vi.fn();
    const client = {
      getGlobalConfig: vi.fn().mockRejectedValue(new Error("config fetch failed")),
      updateGlobalConfig,
      listModels: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      listMemoryFiles: vi.fn().mockResolvedValue([]),
      listNonGlobalMemoryScopes: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-mem-1" });
    render(<MemorySection createSignal={0} />);

    const banner = await screen.findByRole("status");
    expect(banner.textContent).toContain("config fetch failed");
    const toggle = screen.getByRole("switch", { name: "每轮对话后自动提取记忆" });
    expect(toggle).toBeDisabled();
    fireEvent.click(toggle);
    expect(updateGlobalConfig).not.toHaveBeenCalled();
  });

  it("提取开关 PUT 失败时回滚乐观态；置顶刷新时保留未保存正文草稿", async () => {
    const memFile: MemoryFile = {
      name: "profile.md",
      category: "PROFILE",
      content: "原始内容",
      pinned: false,
      updatedAt: 1,
      scope: { type: "GLOBAL", id: "" },
    };
    const updateGlobalConfig = vi.fn().mockRejectedValue(new Error("PUT rejected"));
    const setMemoryPinned = vi.fn().mockResolvedValue(true);
    let pinnedState = false;
    const client = {
      getGlobalConfig: vi.fn().mockResolvedValue({ memoryAutoExtract: false } as SessionConfig),
      updateGlobalConfig,
      listModels: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      listMemoryFiles: vi.fn().mockImplementation(async () => [{ ...memFile, pinned: pinnedState }]),
      listNonGlobalMemoryScopes: vi.fn().mockResolvedValue([]),
      setMemoryPinned: vi.fn().mockImplementation(async () => {
        pinnedState = true;
        return setMemoryPinned();
      }),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-mem-2" });
    render(<MemorySection createSignal={0} />);

    const toggle = screen.getByRole("switch", { name: "每轮对话后自动提取记忆" });
    await waitFor(() => expect(toggle).not.toBeDisabled());
    expect(toggle).toHaveAttribute("aria-checked", "false");

    fireEvent.click(toggle);
    await waitFor(() => expect(updateGlobalConfig).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(toggle).toHaveAttribute("aria-checked", "false"));
    expect((await screen.findByRole("status")).textContent).toContain("PUT rejected");

    // 修改正文草稿后点击置顶：列表刷新不得覆盖未保存的 draft.content
    const editor = await screen.findByDisplayValue("原始内容");
    fireEvent.change(editor, { target: { value: "未保存的新正文" } });
    fireEvent.click(screen.getByRole("button", { name: "设为常驻注入" }));

    await waitFor(() => expect(setMemoryPinned).toHaveBeenCalledTimes(1));
    expect(screen.getByDisplayValue("未保存的新正文")).toBeInTheDocument();
  });
});

describe("Wave 5B [ImageProvidersSection / VideoProvidersSection] 凭据加载失败锁保存与重试恢复", () => {
  it("ImageProvidersSection 在 getImageProfileAccess 失败时禁止保存（不清空 apiKey/workflow），重试成功后恢复保存", async () => {
    const profile: AdvancedImageProfile = {
      id: "img-1",
      name: "Comfy 渠道",
      baseUrl: "http://127.0.0.1:8188",
      wireId: "sdxl",
      aspectRatio: "1:1",
      protocol: "COMFYUI",
      path: "",
    };
    const saveImageProfile = vi.fn().mockResolvedValue(true);
    const getImageProfileAccess = vi
      .fn()
      .mockRejectedValueOnce(new Error("transient 503"))
      .mockResolvedValueOnce({
        profile: { ...profile, workflow: { output: "9", parameters: [] } },
        apiKey: "secret-key-xyz",
      });
    const client = {
      listImageProfiles: vi.fn().mockResolvedValue([profile]),
      getImageProfileAccess,
      saveImageProfile,
      deleteImageProfile: vi.fn().mockResolvedValue(true),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-img" });
    render(<ImageProvidersSection createSignal={0} />);

    await waitFor(() => expect(getImageProfileAccess).toHaveBeenCalledTimes(1));
    expect((await screen.findByRole("status")).textContent).toContain("transient 503");

    const saveBtn = screen.getByRole("button", { name: "保存图像渠道" });
    expect(saveBtn).toBeDisabled();
    fireEvent.click(saveBtn);
    expect(saveImageProfile).not.toHaveBeenCalled();

    // 点击重试加载凭据恢复
    fireEvent.click(screen.getByRole("button", { name: "重试加载凭据" }));
    await waitFor(() => expect(saveBtn).not.toBeDisabled());
    expect(screen.getByLabelText("API Key")).toHaveValue("secret-key-xyz");
  });

  it("VideoProvidersSection 在 getVideoProfileAccess 失败时锁定保存且不覆写空凭据", async () => {
    const profile: VideoProfile = {
      id: "vid-1",
      name: "Seedance 渠道",
      baseUrl: "https://ark.example.com/v3",
      wireId: "seedance-1",
      aspectRatio: "16:9",
      protocol: "SEEDANCE",
      duration: 5,
      resolution: "720p",
      path: "",
    };
    const saveVideoProfile = vi.fn().mockResolvedValue(true);
    const client = {
      listVideoProfiles: vi.fn().mockResolvedValue([profile]),
      getVideoProfileAccess: vi.fn().mockRejectedValue(new Error("timeout loading video access")),
      saveVideoProfile,
      deleteVideoProfile: vi.fn().mockResolvedValue(true),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-vid" });
    render(<VideoProvidersSection createSignal={0} />);

    expect((await screen.findByRole("status")).textContent).toContain("timeout loading video access");
    const saveBtn = screen.getByRole("button", { name: "保存视频渠道" });
    expect(saveBtn).toBeDisabled();
    fireEvent.click(saveBtn);
    expect(saveVideoProfile).not.toHaveBeenCalled();
  });
});

describe("Wave 5B [SkillFilesPanel] 慢请求防串写与删目录清理子文件选态", () => {
  it("慢速 File A 解析晚于 File B 时绝不覆盖 File B 编辑器内容，且删除父目录时清空子文件选态", async () => {
    const readA = deferred<string>();
    const readB = deferred<string>();
    const deleteSkillEntry = vi.fn().mockResolvedValue(true);

    const rootEntries = [
      { name: "SKILL.md", relPath: "SKILL.md", isDir: false, sizeBytes: 10 },
      { name: "a.md", relPath: "a.md", isDir: false, sizeBytes: 10 },
      { name: "b.md", relPath: "b.md", isDir: false, sizeBytes: 10 },
      { name: "scripts", relPath: "scripts", isDir: true, sizeBytes: 0 },
    ];
    const scriptsEntries = [
      { name: "run.py", relPath: "scripts/run.py", isDir: false, sizeBytes: 20 },
    ];

    const client = {
      listSkillTree: vi.fn().mockImplementation(async (_skill: string, dir: string) => {
        if (dir === "scripts") return scriptsEntries;
        return rootEntries;
      }),
      readSkillText: vi.fn().mockImplementation((_skill: string, rel: string) => {
        if (rel === "a.md") return readA.promise;
        if (rel === "b.md") return readB.promise;
        if (rel === "scripts/run.py") return Promise.resolve("print('ok')");
        return Promise.resolve("# SKILL");
      }),
      writeSkillText: vi.fn().mockResolvedValue(true),
      createSkillFolder: vi.fn().mockResolvedValue(true),
      deleteSkillEntry,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-skill" });
    render(<SkillFilesPanel skillName="demo-skill" />);

    await waitFor(() => expect(screen.getByDisplayValue("# SKILL")).toBeInTheDocument());

    // 先点 File A（慢），立刻切到 File B（快）
    fireEvent.click(screen.getByText("a.md"));
    fireEvent.click(screen.getByText("b.md"));

    await act(async () => {
      readB.resolve("CONTENT_B");
    });
    await waitFor(() => expect(screen.getByDisplayValue("CONTENT_B")).toBeInTheDocument());

    // 迟到的 File A 落地后绝不能覆盖 File B
    await act(async () => {
      readA.resolve("STALE_CONTENT_A");
    });
    expect(screen.getByDisplayValue("CONTENT_B")).toBeInTheDocument();

    // 进入 scripts 目录打开 scripts/run.py，返回上级后删除 scripts 目录
    fireEvent.click(screen.getByText("scripts"));
    await waitFor(() => expect(screen.getByText("run.py")).toBeInTheDocument());
    fireEvent.click(screen.getByText("run.py"));
    await waitFor(() => expect(screen.getByDisplayValue("print('ok')")).toBeInTheDocument());

    fireEvent.click(screen.getByRole("button", { name: "返回上级" }));
    await waitFor(() => expect(screen.getByRole("button", { name: "删除 scripts" })).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "删除 scripts" }));
    fireEvent.click(await screen.findByRole("button", { name: "确认删除" }));

    await waitFor(() => expect(deleteSkillEntry).toHaveBeenCalledWith("demo-skill", "scripts"));
    await waitFor(() => expect(screen.getByRole("button", { name: "保存文件" })).toBeDisabled());
    expect(screen.queryByText("scripts/run.py")).not.toBeInTheDocument();
  });
});

describe("Wave 5B [AutomationEditorPanel] 同 ID 服务端顶栏变更合并、只读禁用与数字输入防回弹", () => {
  function baseTask(overrides: Partial<AutomationTask> = {}): AutomationTask {
    return {
      id: "auto-1",
      title: "日报",
      kind: "USER",
      enabled: true,
      triggers: [{ type: "every", intervalSeconds: 3600 }],
      anchorType: "GLOBAL",
      anchorId: "",
      execution: "CHILD",
      modelId: "",
      presetId: "",
      toolGroups: [],
      recurring: true,
      createdAt: 1,
      updatedAt: 1,
      runCount: 2,
      consecutiveMisses: 0,
      action: "PROMPT",
      position: "AFTER_REPLY",
      returnResult: false,
      presetBindingRequired: false,
      bindingOverrides: { fields: {} },
      scopeAvailable: true,
      prompt: "整理日报",
      ...overrides,
    };
  }

  it("同 ID 下服务端切换 enabled/anchorType 后，用户保存正文不会把顶栏变更覆写回旧值", async () => {
    const onSave = vi.fn().mockResolvedValue(undefined);
    const t0 = baseTask();
    const { rerender } = render(
      <AutomationEditorPanel
        task={t0}
        isNew={false}
        execError={null}
        models={[]}
        presets={[]}
        sessions={[{ id: "s-1", title: "会话一", assistantId: "", createdAt: 1, updatedAt: 1, pinned: false, config: {} }]}
        onSave={onSave}
      />,
    );

    // 用户先修改标题（尚未保存）
    const titleInput = screen.getByLabelText("任务标题");
    fireEvent.change(titleInput, { target: { value: "日报（新标题）" } });

    // 同时允许退格清空数字框而不回弹为 60
    const intervalInput = screen.getByLabelText("重复间隔（秒，最少 60 秒）");
    fireEvent.change(intervalInput, { target: { value: "" } });
    expect(intervalInput).toHaveValue(null);
    fireEvent.change(intervalInput, { target: { value: "120" } });
    expect(intervalInput).toHaveValue(120);

    // 服务端顶栏操作将 enabled 切为 false 并绑定到会话 s-1
    rerender(
      <AutomationEditorPanel
        task={baseTask({ enabled: false, anchorType: "SESSION", anchorId: "s-1", runCount: 3 })}
        isNew={false}
        execError={null}
        models={[]}
        presets={[]}
        sessions={[{ id: "s-1", title: "会话一", assistantId: "", createdAt: 1, updatedAt: 1, pinned: false, config: {} }]}
        onSave={onSave}
      />,
    );

    fireEvent.click(screen.getByRole("button", { name: "保存任务" }));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    const saved = onSave.mock.calls[0][0] as AutomationTask;
    expect(saved.title).toBe("日报（新标题）");
    expect(saved.enabled).toBe(false);
    expect(saved.anchorType).toBe("SESSION");
    expect(saved.anchorId).toBe("s-1");
    expect(saved.runCount).toBe(3);
    expect(saved.triggers[0]).toEqual({ type: "every", intervalSeconds: 120 });
  });

  it("readOnly=true 时禁用全部编辑输入且不渲染保存按钮", () => {
    render(
      <AutomationEditorPanel
        task={baseTask({ kind: "SYSTEM" })}
        isNew={false}
        readOnly
        execError={null}
        models={[]}
        presets={[]}
        sessions={[]}
        onSave={vi.fn()}
      />,
    );
    expect(screen.getByLabelText("任务标题")).toBeDisabled();
    expect(screen.getByLabelText("执行提示词")).toBeDisabled();
    expect(screen.queryByRole("button", { name: "保存任务" })).not.toBeInTheDocument();
  });
});

describe("Wave 5B [GlobalConfigSection] 切节点取消防抖定时器与丢弃陈旧 PUT 响应", () => {
  function makeCfgClient(overrides: Partial<Record<keyof MioBackendClient, unknown>> = {}): MioBackendClient {
    return {
      getGlobalConfig: vi.fn().mockResolvedValue({ regexEnabled: true, autoCheckpoints: false }),
      updateGlobalConfig: vi.fn().mockImplementation(async (next: SessionConfig) => next),
      listModels: vi.fn().mockResolvedValue([]),
      listAssistants: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      listKnowledgeBases: vi.fn().mockResolvedValue([]),
      listWorkEnvs: vi.fn().mockResolvedValue([]),
      listImageProfiles: vi.fn().mockResolvedValue([]),
      listVideoProfiles: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      listRegexScripts: vi.fn().mockResolvedValue([]),
      ...overrides,
    } as unknown as MioBackendClient;
  }

  it("切节点时取消旧节点的待发防抖 PUT，绝不向旧节点或错节点写入配置", async () => {
    const updateA = vi.fn().mockResolvedValue({ regexEnabled: false });
    const clientA = makeCfgClient({ updateGlobalConfig: updateA });
    const clientB = makeCfgClient({
      getGlobalConfig: vi.fn().mockResolvedValue({ regexEnabled: true, autoCheckpoints: true }),
    });

    useNodeStore.setState({ client: clientA, activeNodeId: "node-a" });
    render(<GlobalConfigSection />);

    const sw = await screen.findByRole("switch", { name: "启用显示正则" });
    await waitFor(() => expect(clientA.getGlobalConfig).toHaveBeenCalledTimes(1));

    // 触发节点 A 防抖修改后，立刻切换到节点 B
    fireEvent.click(sw);
    act(() => {
      useNodeStore.setState({ client: clientB, activeNodeId: "node-b" });
    });

    await waitFor(() => expect(clientB.getGlobalConfig).toHaveBeenCalledTimes(1));
    await new Promise((r) => setTimeout(r, 350));
    expect(updateA).not.toHaveBeenCalled();
  });

  it("旧 PUT #1 晚于新 PUT #2 返回时丢弃旧响应，不回滚新状态", async () => {
    const put1 = deferred<SessionConfig>();
    const put2 = deferred<SessionConfig>();
    const updateGlobalConfig = vi
      .fn()
      .mockImplementationOnce(() => put1.promise)
      .mockImplementationOnce(() => put2.promise);
    const client = makeCfgClient({
      getGlobalConfig: vi.fn().mockResolvedValue({ regexEnabled: true, autoCheckpoints: false }),
      updateGlobalConfig,
    });

    useNodeStore.setState({ client, activeNodeId: "node-seq" });
    render(<GlobalConfigSection />);
    await waitFor(() => expect(client.getGlobalConfig).toHaveBeenCalledTimes(1));

    const regexSw = screen.getByRole("switch", { name: "启用显示正则" });
    const cpSw = screen.getByRole("switch", { name: "回合自动代码快照（Shadow-Git）" });

    // 触发 PUT #1（delay=150ms）
    fireEvent.click(regexSw);
    await waitFor(() => expect(updateGlobalConfig).toHaveBeenCalledTimes(1), { timeout: 1000 });

    // 在 PUT #1 尚未返回时，触发 PUT #2
    fireEvent.click(cpSw);
    await waitFor(() => expect(updateGlobalConfig).toHaveBeenCalledTimes(2), { timeout: 1000 });

    // PUT #2 先成功返回
    await act(async () => {
      put2.resolve({ regexEnabled: false, autoCheckpoints: true });
    });
    await waitFor(() => expect(cpSw).toHaveAttribute("aria-checked", "true"));

    // 迟到的旧 PUT #1 返回 autoCheckpoints=false，必须被丢弃
    await act(async () => {
      put1.resolve({ regexEnabled: false, autoCheckpoints: false });
    });
    expect(cpSw).toHaveAttribute("aria-checked", "true");
  });
});

describe("Wave 5B [McpServersPanel] 工具拉取失败禁假成功 Toast、删失败留弹窗与 STDIO 引号解析", () => {
  it("listMcpServerTools 抛错时展示错误横幅且绝不弹「发现 0 件工具」成功 Toast；删除失败时 ConfirmDialog 保持打开", async () => {
    const server: McpServer = {
      id: "mcp-1",
      name: "DemoMCP",
      transport: "HTTP",
      url: "http://127.0.0.1:3100/mcp",
      command: "",
      args: [],
      headersJson: "",
      enabled: true,
    };
    const client = {
      listMcpServers: vi.fn().mockResolvedValue([server]),
      getMcpRuntimeSnapshot: vi.fn().mockResolvedValue({
        connectionStates: {},
        serverStatuses: {},
        cachedToolCounts: {},
        cachedTools: [],
      }),
      getMcpOAuthState: vi.fn().mockResolvedValue({ authorizedServerIds: [] }),
      getToolSettings: vi.fn().mockResolvedValue({ mcpLongTaskServerIds: [] }),
      checkMcpServer: vi.fn().mockResolvedValue({
        connectionStates: { "mcp-1": "Connected" },
        serverStatuses: {},
        cachedToolCounts: {},
        cachedTools: [],
      }),
      listMcpServerTools: vi.fn().mockRejectedValue(new Error("tools/list 500")),
      deleteMcpServer: vi.fn().mockRejectedValue(new Error("delete denied")),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-mcp" });
    render(
      <>
        <ToastHost />
        <McpServersPanel createSignal={0} />
      </>,
    );

    const probeBtn = await screen.findByRole("button", { name: "探测连通" });
    fireEvent.click(probeBtn);

    const banner = await screen.findByRole("status");
    expect(banner.textContent).toContain("tools/list 500");
    expect(screen.queryByText(/发现 0 件工具/)).not.toBeInTheDocument();

    // 删除失败时 ConfirmDialog 保持打开并展示错误
    fireEvent.click(screen.getByRole("button", { name: "删除服务" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));
    await waitFor(() => expect(screen.getByText("delete denied")).toBeInTheDocument());
    expect(screen.getByText("删除 MCP 服务？")).toBeInTheDocument();
  });

  it("parseStdioArgs 与 formatStdioArgs 完整保留带空格引号路径", () => {
    const parsed = parseStdioArgs('-y "C:/Program Files/mcp/index.js" --flag');
    expect(parsed).toEqual(["-y", "C:/Program Files/mcp/index.js", "--flag"]);
    expect(formatStdioArgs(parsed)).toBe('-y "C:/Program Files/mcp/index.js" --flag');
  });
});

describe("Wave 5B [NetcaptureSection] 请求体拉取失败与导出 JSON 隔离", () => {
  it("fetchNetworkRequestBody 失败时不污染 reqBodies，导出 JSON 的 requestBody 为 null", async () => {
    const entry: NetworkLogEntry = {
      id: "net-1",
      method: "POST",
      url: "https://api.example.com/v1/chat",
      responseCode: 200,
      durationMs: 42,
      requestBodyBytes: 128,
      responseBodyBytes: 64,
      requestHeaders: {},
      responseHeaders: {},
      responseBody: '{"ok":true}',
      timestamp: 1,
    };
    const client = {
      listNetworkLogs: vi.fn().mockResolvedValue([entry]),
      fetchNetworkRequestBody: vi.fn().mockRejectedValue(new Error("body purged")),
      clearNetworkLogs: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;

    let exportedBlob: Blob | null = null;
    const origCreateObjectURL = URL.createObjectURL;
    const origRevokeObjectURL = URL.revokeObjectURL;
    URL.createObjectURL = vi.fn((b: Blob) => {
      exportedBlob = b;
      return "blob:netlog-test";
    }) as typeof URL.createObjectURL;
    URL.revokeObjectURL = vi.fn();

    try {
      useNodeStore.setState({ client, activeNodeId: "n-net" });
      render(<NetcaptureSection />);

      await waitFor(() => expect(screen.getByText("POST")).toBeInTheDocument());
      fireEvent.click(screen.getByRole("tab", { name: "请求体" }));
      await waitFor(() => expect(screen.getByText(/body purged/)).toBeInTheDocument());

      fireEvent.click(screen.getByRole("button", { name: "导出" }));
      await waitFor(() => expect(exportedBlob).not.toBeNull());
      const json = JSON.parse(await exportedBlob!.text()) as { requestBody: unknown };
      expect(json.requestBody).toBeNull();
    } finally {
      URL.createObjectURL = origCreateObjectURL;
      URL.revokeObjectURL = origRevokeObjectURL;
    }
  });
});

describe("Wave 5B [WorkEnvFilesPanel / AssistantsSection / RegexEditorPanel] 跨环境串写、头像并发与深度整数校验", () => {
  it("WorkEnvFilesPanel 切换 WorkEnv 后，慢速 Env A 文件读回不会写入 Env B", async () => {
    const readA = deferred<{ binary: boolean; text: string }>();
    const envA: WorkEnv = { id: "env-a", name: "Env A", kind: "HOST_SANDBOX", hostPath: "", createdAt: 1, updatedAt: 1 };
    const envB: WorkEnv = { id: "env-b", name: "Env B", kind: "HOST_SANDBOX", hostPath: "", createdAt: 1, updatedAt: 1 };

    const client = {
      listWorkEnvFiles: vi.fn().mockImplementation(async (envId: string) =>
        envId === "env-a"
          ? [{ name: "a.txt", relPath: "a.txt", isDirectory: false, sizeBytes: 5 }]
          : [{ name: "b.txt", relPath: "b.txt", isDirectory: false, sizeBytes: 5 }],
      ),
      getWorkEnvStats: vi.fn().mockResolvedValue({ fileCount: 1, totalBytes: 5 }),
      readWorkEnvFileText: vi.fn().mockImplementation(() => readA.promise),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-we" });
    const { rerender } = render(<WorkEnvFilesPanel workEnv={envA} />);
    await waitFor(() => expect(screen.getByText("a.txt")).toBeInTheDocument());

    fireEvent.click(screen.getByText("a.txt"));
    rerender(<WorkEnvFilesPanel workEnv={envB} />);
    await waitFor(() => expect(screen.getByText("b.txt")).toBeInTheDocument());

    await act(async () => {
      readA.resolve({ binary: false, text: "SECRET_FROM_A" });
    });
    expect(screen.queryByDisplayValue("SECRET_FROM_A")).not.toBeInTheDocument();
  });

  it("AssistantsSection 上传头像期间修改助手名称不会被旧闭包 draft 覆盖", async () => {
    const uploadDeferred = deferred<string>();
    const a1: Assistant = {
      id: "a-1",
      name: "原名",
      avatar: "",
      description: "",
      alternateGreetings: [],
    };
    const client = {
      listAssistants: vi.fn().mockResolvedValue([a1]),
      uploadAssistantAvatar: vi.fn().mockReturnValue(uploadDeferred.promise),
      fetchAssistantAvatarBlob: vi.fn().mockResolvedValue(new Blob(["img"])),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-asst" });
    const { container } = render(<AssistantsSection createSignal={0} />);
    const nameInput = await screen.findByLabelText("助手名称");
    expect(nameInput).toHaveValue("原名");

    const fileInput = container.querySelector('input[type="file"]') as HTMLInputElement;
    fireEvent.change(fileInput, { target: { files: [new File(["x"], "avatar.png", { type: "image/png" })] } });

    // 上传进行中修改名称
    fireEvent.change(nameInput, { target: { value: "并发修改后的新名" } });

    await act(async () => {
      uploadDeferred.resolve("avatars/a-1.png");
    });
    await waitFor(() => expect(screen.getByText("已配置助手头像")).toBeInTheDocument());
    expect(screen.getByLabelText("助手名称")).toHaveValue("并发修改后的新名");
  });

  it("RegexEditorPanel 拒绝小数深度与 minDepth > maxDepth 并拦截保存", async () => {
    const onSave = vi.fn().mockResolvedValue(undefined);
    const onError = vi.fn();
    const script: RegexScript = {
      id: "rx-1",
      name: "清洗",
      groupId: null,
      scope: "GLOBAL",
      findRegex: "/foo/g",
      replaceString: "bar",
      trimStrings: [],
      placement: ["AI_OUTPUT"],
      disabled: false,
      minDepth: null,
      maxDepth: null,
      sortOrder: 0,
    };

    render(<RegexEditorPanel script={script} isNew={false} groups={[]} onSave={onSave} onError={onError} />);

    fireEvent.change(screen.getByLabelText("最小深度（可选）"), { target: { value: "1.5" } });
    fireEvent.click(screen.getByRole("button", { name: "保存修改" }));
    expect(onSave).not.toHaveBeenCalled();
    expect(onError).toHaveBeenCalledWith("最小深度必须为非负整数");

    fireEvent.change(screen.getByLabelText(/最小深度（可选）/), { target: { value: "5" } });
    fireEvent.change(screen.getByLabelText(/最大深度（可选）/), { target: { value: "2" } });
    fireEvent.click(screen.getByRole("button", { name: "保存修改" }));
    expect(onSave).not.toHaveBeenCalled();
    expect(onError).toHaveBeenCalledWith("最小深度不能大于最大深度");
  });

  it("MediaSection 删除成功但后续 reload() 失败时，在 StatusBanner 暴露刷新错误（绝不静默吞错）", async () => {
    const deleteMediaImages = vi.fn().mockResolvedValue(true);
    const listMediaImages = vi
      .fn()
      .mockResolvedValueOnce([
        {
          reference: "media-ref-1",
          width: 512,
          height: 512,
          time: 1_700_000_000_000,
          creation: null,
        },
      ])
      .mockRejectedValueOnce(new Error("post-delete reload 503"));
    const client = {
      getMediaSettings: vi.fn().mockResolvedValue({
        cloudOutput: false,
        r2Endpoint: "",
        r2Bucket: "",
        connected: false,
      }),
      getMediaImageStorage: vi.fn().mockResolvedValue({ count: 1, localBytes: 1024 }),
      listMediaImages,
      fetchMediaBlob: vi.fn().mockRejectedValue(new Error("thumb skip")),
      deleteMediaImages,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-media-err" });
    render(<MediaSection />);

    await waitFor(() => expect(screen.getByText("media-ref-1")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "删除媒体" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));

    await waitFor(() => expect(deleteMediaImages).toHaveBeenCalledWith(["media-ref-1"]));
    const banner = await screen.findByRole("status");
    expect(banner).toHaveAttribute("data-status", "error");
    expect(banner.textContent).toContain("post-delete reload 503");
  });
});
