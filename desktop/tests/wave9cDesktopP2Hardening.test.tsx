import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type {
  AdvancedImageProfile,
  AutomationTask,
  KnowledgeBase,
  MemoryFile,
  TavernPreset,
  VideoProfile,
  VoiceProfile,
  WebSearchServiceConfig,
  Container,
} from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { Assistant } from "@/api/types";
import { ToastHost } from "@/designsystem";
import { AssistantsSection } from "@/features/assistant/AssistantsSection";
import { AutomationSection } from "@/features/automation/AutomationSection";
import { KnowledgeSection } from "@/features/knowledge/KnowledgeSection";
import { MemorySection } from "@/features/memory/MemorySection";
import { PromptsSection } from "@/features/prompts/PromptsSection";
import { ImageProvidersSection } from "@/features/provider/ImageProvidersSection";
import { VideoProvidersSection } from "@/features/provider/VideoProvidersSection";
import { VoiceProvidersSection } from "@/features/provider/VoiceProvidersSection";
import { SkillFilesPanel } from "@/features/skill/SkillFilesPanel";
import { WebSearchPanel } from "@/features/tools/WebSearchPanel";
import { ContainerFilesPanel } from "@/features/container/ContainerFilesPanel";
import { ContainerSection } from "@/features/container/ContainerSection";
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

function makeAutomation(id = "auto-1", title = "每日简报"): AutomationTask {
  return {
    id,
    title,
    kind: "USER",
    enabled: true,
    triggers: [{ type: "daily", time: "09:00", zone: "Asia/Shanghai" }],
    anchorType: "GLOBAL",
    anchorId: "",
    execution: "CHILD",
    modelId: "",
    presetId: "",
    toolGroups: [],
    recurring: true,
    createdAt: 1,
    updatedAt: 1,
    runCount: 0,
    consecutiveMisses: 0,
    action: "PROMPT",
    position: "AFTER_REPLY",
    returnResult: false,
    presetBindingRequired: false,
    bindingOverrides: { fields: {} },
    scopeAvailable: true,
    prompt: "生成简报",
  };
}

function makePreset(id = "custom-preset-1", name = "自定义预设"): TavernPreset {
  return {
    id,
    name,
    entries: [],
    temperature: 0.7,
    topP: 1,
    topK: 0,
    maxTokens: 2048,
    frequencyPenalty: 0,
    presencePenalty: 0,
  };
}

beforeEach(() => {
  vi.clearAllMocks();
  usePageCacheStore.getState().switchNode("n-wave9c");
  useChatStore.setState({ workspaces: [], sessions: [], assistants: [], activeSessionId: null });
});

afterEach(() => {
  cleanup();
  useNodeStore.setState({ client: null, activeNodeId: "", serverInfo: null });
});

describe("Wave 9C [ConfirmDialog] 删除成功后立即关窗，后续 reload 失败透传到 StatusBanner", () => {
  it("PromptsSection: deletePreset 成功后 reload() 失败时立刻关闭 ConfirmDialog 并在 StatusBanner 暴露错误", async () => {
    const deletePreset = vi.fn().mockResolvedValue(undefined);
    const listPresets = vi
      .fn()
      .mockResolvedValueOnce([makePreset()])
      .mockRejectedValueOnce(new Error("post-delete preset reload 503"));
    const client = {
      listPresets,
      listRegexScripts: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      deletePreset,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-prompts" });
    render(<PromptsSection mode="presets" createSignal={0} />);

    await screen.findByDisplayValue("自定义预设");
    fireEvent.click(screen.getByRole("button", { name: "删除预设" }));
    expect(await screen.findByText("删除提示预设？")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "删除" }));

    await waitFor(() => expect(deletePreset).toHaveBeenCalledWith("custom-preset-1"));
    await waitFor(() => expect(screen.queryByText("删除提示预设？")).not.toBeInTheDocument());
    const banner = await screen.findByRole("status");
    expect(banner).toHaveAttribute("data-status", "error");
    expect(banner.textContent).toContain("post-delete preset reload 503");
  });

  it("PromptsSection: deletePreset 本身失败时保留 ConfirmDialog 并内联报错（反例）", async () => {
    const client = {
      listPresets: vi.fn().mockResolvedValue([makePreset()]),
      listRegexScripts: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      deletePreset: vi.fn().mockRejectedValue(new Error("delete preset denied")),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-prompts-err" });
    render(<PromptsSection mode="presets" createSignal={0} />);

    await screen.findByDisplayValue("自定义预设");
    fireEvent.click(screen.getByRole("button", { name: "删除预设" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));

    expect(await screen.findByText("delete preset denied")).toBeInTheDocument();
    expect(screen.getByText("删除提示预设？")).toBeInTheDocument();
  });

  it("AutomationSection: deleteAutomation 成功后 reload() 失败时关闭 ConfirmDialog 并在 StatusBanner 暴露错误", async () => {
    const deleteAutomation = vi.fn().mockResolvedValue(undefined);
    const listAutomations = vi
      .fn()
      .mockResolvedValueOnce([makeAutomation()])
      .mockRejectedValueOnce(new Error("post-delete automation reload 502"));
    const client = {
      listAutomations,
      listModels: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      deleteAutomation,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-auto" });
    render(<AutomationSection createSignal={0} />);

    await screen.findByDisplayValue("每日简报");
    fireEvent.click(screen.getByRole("button", { name: "删除任务" }));
    expect(await screen.findByText("删除自动化任务？")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "删除" }));

    await waitFor(() => expect(deleteAutomation).toHaveBeenCalledWith("auto-1"));
    await waitFor(() => expect(screen.queryByText("删除自动化任务？")).not.toBeInTheDocument());
    const banner = await screen.findByRole("status");
    expect(banner).toHaveAttribute("data-status", "error");
    expect(banner.textContent).toContain("post-delete automation reload 502");
  });

  it("AssistantsSection / VoiceProvidersSection / KnowledgeSection / WebSearchPanel / MemorySection 删除后 reload 失败均立即关窗并透传错误", async () => {
    // 1. AssistantsSection
    const assistant: Assistant = {
      id: "a-1",
      name: "小助手",
      avatar: "",
      description: "",
      alternateGreetings: [],
    };
    useNodeStore.setState({
      client: {
        listAssistants: vi
          .fn()
          .mockResolvedValueOnce([assistant])
          .mockRejectedValueOnce(new Error("assistant reload 500")),
        deleteAssistant: vi.fn().mockResolvedValue(undefined),
      } as unknown as MioBackendClient,
      activeNodeId: "n-asst",
    });
    render(<AssistantsSection createSignal={0} />);
    await screen.findByDisplayValue("小助手");
    fireEvent.click(screen.getByRole("button", { name: "删除助手" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));
    await waitFor(() => expect(screen.queryByText("删除助手？")).not.toBeInTheDocument());
    expect((await screen.findByRole("status")).textContent).toContain("assistant reload 500");
    cleanup();

    // 2. VoiceProvidersSection
    const voice: VoiceProfile = {
      id: "v-1",
      name: "Whisper ASR",
      kind: "ASR",
      protocol: "OpenAICompat",
      baseUrl: "",
      apiKey: "",
      path: "",
      model: "whisper-1",
      voice: "",
      instruction: "",
      format: "mp3",
      maxCharsPerSegment: 3000,
      enabled: false,
      ttsPlaybackMode: "Batch",
      voiceDisplayName: "",
    };
    useNodeStore.setState({
      client: {
        listVoiceProfiles: vi
          .fn()
          .mockResolvedValueOnce([voice])
          .mockRejectedValueOnce(new Error("voice reload 504")),
        saveVoiceProfiles: vi.fn().mockResolvedValue(true),
      } as unknown as MioBackendClient,
      activeNodeId: "n-voice",
    });
    render(<VoiceProvidersSection kind="asr" createSignal={0} />);
    await screen.findByDisplayValue("Whisper ASR");
    fireEvent.click(screen.getByRole("button", { name: "删除" }));
    expect(await screen.findByText("删除语音渠道？")).toBeInTheDocument();
    const confirmBtns = screen.getAllByRole("button", { name: "删除" });
    fireEvent.click(confirmBtns[confirmBtns.length - 1]);
    await waitFor(() => expect(screen.queryByText("删除语音渠道？")).not.toBeInTheDocument());
    expect((await screen.findByRole("status")).textContent).toContain("voice reload 504");
    cleanup();

    // 3. KnowledgeSection
    const kb: KnowledgeBase = {
      id: "kb-1",
      name: "研发文档库",
      embeddingModelId: "",
      rerankModelId: "",
      topK: 5,
      threshold: 0.5,
      dimensions: null,
      createdAt: 1,
    };
    useNodeStore.setState({
      client: {
        listKnowledgeBases: vi
          .fn()
          .mockResolvedValueOnce([kb])
          .mockRejectedValueOnce(new Error("kb reload 503")),
        listModels: vi.fn().mockResolvedValue([]),
        listKnowledgeDocuments: vi.fn().mockResolvedValue([]),
        getKnowledgeStaleCount: vi.fn().mockResolvedValue(0),
        deleteKnowledgeBase: vi.fn().mockResolvedValue(undefined),
      } as unknown as MioBackendClient,
      activeNodeId: "n-kb",
    });
    render(<KnowledgeSection createSignal={0} />);
    fireEvent.click(await screen.findByRole("tab", { name: "知识库配置" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除知识库" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));
    await waitFor(() => expect(screen.queryByText("删除知识库？")).not.toBeInTheDocument());
    expect((await screen.findByRole("status")).textContent).toContain("kb reload 503");
    cleanup();

    // 4. WebSearchPanel
    const ws: WebSearchServiceConfig = {
      id: "ws-1",
      toolName: "web_search_1",
      displayName: "主搜索",
      description: "",
      enabled: true,
      connection: { engine: "ZHIPU", apiKey: "k", instanceUrl: "", zhipuEngine: "search_pro" },
    };
    useNodeStore.setState({
      client: {
        getWebSearchSettings: vi
          .fn()
          .mockResolvedValueOnce({ services: [ws] })
          .mockRejectedValueOnce(new Error("ws reload 502")),
        deleteWebSearchService: vi.fn().mockResolvedValue(undefined),
      } as unknown as MioBackendClient,
      activeNodeId: "n-ws",
    });
    render(<WebSearchPanel createSignal={0} />);
    await screen.findByDisplayValue("主搜索");
    fireEvent.click(screen.getByRole("button", { name: "删除服务" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));
    await waitFor(() => expect(screen.queryByText("删除联网搜索服务？")).not.toBeInTheDocument());
    expect((await screen.findByRole("status")).textContent).toContain("ws reload 502");
    cleanup();

    // 5. MemorySection
    const mem: MemoryFile = {
      name: "bio.md",
      category: "PROFILE",
      content: "hello",
      pinned: false,
      updatedAt: 1,
      scope: { type: "GLOBAL", id: "" },
    };
    useNodeStore.setState({
      client: {
        getGlobalConfig: vi.fn().mockResolvedValue({}),
        listModels: vi.fn().mockResolvedValue([]),
        listPresets: vi.fn().mockResolvedValue([]),
        listMemoryFiles: vi
          .fn()
          .mockResolvedValueOnce([mem])
          .mockRejectedValueOnce(new Error("mem reload 503")),
        listNonGlobalMemoryScopes: vi.fn().mockResolvedValue([]),
        deleteMemoryFile: vi.fn().mockResolvedValue(undefined),
      } as unknown as MioBackendClient,
      activeNodeId: "n-mem-del",
    });
    render(<MemorySection createSignal={0} />);
    await screen.findByDisplayValue("hello");
    fireEvent.click(screen.getByRole("button", { name: "删除记忆" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));
    await waitFor(() => expect(screen.queryByText("删除记忆文件？")).not.toBeInTheDocument());
    expect((await screen.findByRole("status")).textContent).toContain("mem reload 503");
  });
});

describe("Wave 9C [跨节点 reqClient 守卫与 busy 重置] 切节点绝不串写通知/报错或锁死按钮", () => {
  it("ImageProvidersSection: Node A 保存进行中切到 Node B，重置 busy 且丢弃 Node A 迟到成功/失败响应", async () => {
    const saveA = deferred<boolean>();
    const imgA: AdvancedImageProfile = {
      id: "img-a",
      name: "Node A 图像",
      baseUrl: "https://a.example.com/v1",
      wireId: "gpt-image-1",
      aspectRatio: "1:1",
      protocol: "OPENAI_IMAGES",
      path: "",
    };
    const imgB: AdvancedImageProfile = {
      id: "img-b",
      name: "Node B 图像",
      baseUrl: "https://b.example.com/v1",
      wireId: "gpt-image-1",
      aspectRatio: "1:1",
      protocol: "OPENAI_IMAGES",
      path: "",
    };
    const clientA = {
      listImageProfiles: vi.fn().mockResolvedValue([imgA]),
      getImageProfileAccess: vi.fn().mockResolvedValue({ profile: imgA, apiKey: "k-a" }),
      saveImageProfile: vi.fn().mockReturnValue(saveA.promise),
    } as unknown as MioBackendClient;
    const clientB = {
      listImageProfiles: vi.fn().mockResolvedValue([imgB]),
      getImageProfileAccess: vi.fn().mockResolvedValue({ profile: imgB, apiKey: "k-b" }),
      saveImageProfile: vi.fn().mockResolvedValue(true),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: clientA, activeNodeId: "node-a" });
    render(<ImageProvidersSection createSignal={0} />);
    await screen.findByDisplayValue("Node A 图像");
    const saveBtn = screen.getByRole("button", { name: "保存图像渠道" });
    await waitFor(() => expect(saveBtn).not.toBeDisabled());

    fireEvent.click(saveBtn);
    expect(saveBtn).toBeDisabled();

    // 保存未完成时切换到 Node B
    act(() => {
      useNodeStore.setState({ client: clientB, activeNodeId: "node-b" });
    });
    await screen.findByDisplayValue("Node B 图像");
    await waitFor(() => expect(screen.getByRole("button", { name: "保存图像渠道" })).not.toBeDisabled());

    // Node A 迟到失败，绝不污染 Node B 的 StatusBanner
    await act(async () => {
      saveA.reject(new Error("node-a save failed"));
    });
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "保存图像渠道" })).not.toBeDisabled();
  });

  it("VideoProvidersSection: Node A 保存进行中切到 Node B，重置 busy 且丢弃 Node A 迟到成功通知", async () => {
    const saveA = deferred<boolean>();
    const vidA: VideoProfile = {
      id: "vid-a",
      name: "Node A 视频",
      baseUrl: "https://a.example.com/v3",
      wireId: "seedance-1",
      aspectRatio: "16:9",
      protocol: "SEEDANCE",
      duration: 5,
      resolution: "720p",
      path: "",
    };
    const vidB: VideoProfile = {
      ...vidA,
      id: "vid-b",
      name: "Node B 视频",
    };
    const clientA = {
      listVideoProfiles: vi.fn().mockResolvedValue([vidA]),
      getVideoProfileAccess: vi.fn().mockResolvedValue({ profile: vidA, apiKey: "k-a" }),
      saveVideoProfile: vi.fn().mockReturnValue(saveA.promise),
    } as unknown as MioBackendClient;
    const clientB = {
      listVideoProfiles: vi.fn().mockResolvedValue([vidB]),
      getVideoProfileAccess: vi.fn().mockResolvedValue({ profile: vidB, apiKey: "k-b" }),
      saveVideoProfile: vi.fn().mockResolvedValue(true),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: clientA, activeNodeId: "node-a" });
    render(<VideoProvidersSection createSignal={0} />);
    await screen.findByDisplayValue("Node A 视频");
    const saveBtn = screen.getByRole("button", { name: "保存视频渠道" });
    await waitFor(() => expect(saveBtn).not.toBeDisabled());

    fireEvent.click(saveBtn);
    expect(saveBtn).toBeDisabled();

    act(() => {
      useNodeStore.setState({ client: clientB, activeNodeId: "node-b" });
    });
    await screen.findByDisplayValue("Node B 视频");
    await waitFor(() => expect(screen.getByRole("button", { name: "保存视频渠道" })).not.toBeDisabled());

    await act(async () => {
      saveA.resolve(true);
    });
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
  });

  it("MemorySection: Node A 保存进行中切到 Node B，重置 saving 且丢弃 Node A 迟到报错", async () => {
    const writeA = deferred<void>();
    const fileA: MemoryFile = {
      name: "a.md",
      category: "PROFILE",
      content: "content A",
      pinned: false,
      updatedAt: 1,
      scope: { type: "GLOBAL", id: "" },
    };
    const fileB: MemoryFile = {
      ...fileA,
      name: "b.md",
      content: "content B",
    };
    const clientA = {
      getGlobalConfig: vi.fn().mockResolvedValue({}),
      listModels: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      listMemoryFiles: vi.fn().mockResolvedValue([fileA]),
      listNonGlobalMemoryScopes: vi.fn().mockResolvedValue([]),
      writeMemoryFile: vi.fn().mockReturnValue(writeA.promise),
    } as unknown as MioBackendClient;
    const clientB = {
      getGlobalConfig: vi.fn().mockResolvedValue({}),
      listModels: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      listMemoryFiles: vi.fn().mockResolvedValue([fileB]),
      listNonGlobalMemoryScopes: vi.fn().mockResolvedValue([]),
      writeMemoryFile: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: clientA, activeNodeId: "node-a" });
    render(<MemorySection createSignal={0} />);
    await screen.findByDisplayValue("content A");

    fireEvent.click(screen.getByRole("button", { name: "保存记忆" }));
    expect(screen.getByRole("button", { name: "保存中…" })).toBeDisabled();

    act(() => {
      useNodeStore.setState({ client: clientB, activeNodeId: "node-b" });
    });
    await screen.findByDisplayValue("content B");
    expect(screen.getByRole("button", { name: "保存记忆" })).not.toBeDisabled();

    await act(async () => {
      writeA.reject(new Error("node-a disk full"));
    });
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
  });

  it("SkillFilesPanel / ContainerFilesPanel / ContainerSection: 跨节点切换屏蔽旧节点迟到保存与删除副作用", async () => {
    // 1. SkillFilesPanel
    const writeSkillA = deferred<boolean>();
    const onSaved = vi.fn();
    const skillClientA = {
      listSkillTree: vi.fn().mockResolvedValue([{ name: "SKILL.md", relPath: "SKILL.md", isDir: false, sizeBytes: 5 }]),
      readSkillText: vi.fn().mockResolvedValue("# A"),
      writeSkillText: vi.fn().mockReturnValue(writeSkillA.promise),
    } as unknown as MioBackendClient;
    const skillClientB = {
      listSkillTree: vi.fn().mockResolvedValue([{ name: "SKILL.md", relPath: "SKILL.md", isDir: false, sizeBytes: 5 }]),
      readSkillText: vi.fn().mockResolvedValue("# B"),
      writeSkillText: vi.fn().mockResolvedValue(true),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: skillClientA, activeNodeId: "n-sa" });
    render(<SkillFilesPanel skillName="demo" onSaved={onSaved} />);
    await screen.findByDisplayValue("# A");
    fireEvent.click(screen.getByRole("button", { name: "保存文件" }));
    expect(screen.getByRole("button", { name: "保存中…" })).toBeDisabled();

    act(() => {
      useNodeStore.setState({ client: skillClientB, activeNodeId: "n-sb" });
    });
    await screen.findByDisplayValue("# B");
    expect(screen.getByRole("button", { name: "保存文件" })).not.toBeDisabled();

    await act(async () => {
      writeSkillA.resolve(true);
    });
    expect(onSaved).not.toHaveBeenCalled();
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
    cleanup();

    // 2. ContainerFilesPanel
    const writeCtrA = deferred<void>();
    const ctr: Container = { id: "ctr-1", name: "Container", createdAt: 1, updatedAt: 1 };
    const ctrClientA = {
      listContainerFiles: vi.fn().mockResolvedValue([{ name: "a.txt", relPath: "a.txt", isDirectory: false, sizeBytes: 4 }]),
      getContainerStats: vi.fn().mockResolvedValue({ fileCount: 1, totalBytes: 4 }),
      readContainerFileText: vi.fn().mockResolvedValue({ binary: false, text: "hello A" }),
      writeContainerFileText: vi.fn().mockReturnValue(writeCtrA.promise),
    } as unknown as MioBackendClient;
    const ctrClientB = {
      listContainerFiles: vi.fn().mockResolvedValue([{ name: "b.txt", relPath: "b.txt", isDirectory: false, sizeBytes: 4 }]),
      getContainerStats: vi.fn().mockResolvedValue({ fileCount: 1, totalBytes: 4 }),
      readContainerFileText: vi.fn().mockResolvedValue({ binary: false, text: "hello B" }),
      writeContainerFileText: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: ctrClientA, activeNodeId: "n-ctra" });
    render(
      <>
        <ToastHost />
        <ContainerFilesPanel container={ctr} />
      </>,
    );
    await screen.findByText("a.txt");
    fireEvent.click(screen.getByText("a.txt"));
    await screen.findByDisplayValue("hello A");
    fireEvent.click(screen.getByRole("button", { name: "保存文件" }));

    act(() => {
      useNodeStore.setState({ client: ctrClientB, activeNodeId: "n-ctrb" });
    });
    await screen.findByText("b.txt");
    await act(async () => {
      writeCtrA.reject(new Error("node-a write failed"));
    });
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
    cleanup();

    // 3. ContainerSection deleteContainer cross-node guard
    const delCtrA = deferred<void>();
    const ctrA: Container = { id: "ctr-a", name: "NodeA容器", createdAt: 1, updatedAt: 1 };
    const ctrB: Container = { id: "ctr-b", name: "NodeB容器", createdAt: 1, updatedAt: 1 };
    const secClientA = {
      listContainers: vi.fn().mockResolvedValue([ctrA]),
      getContainerCapabilities: vi.fn().mockResolvedValue({ supportsContainer: false, osName: "Windows", abi: "x64", shellName: "pwsh", ripgrep: true }),
      deleteContainer: vi.fn().mockReturnValue(delCtrA.promise),
    } as unknown as MioBackendClient;
    const secClientB = {
      listContainers: vi.fn().mockResolvedValue([ctrB]),
      getContainerCapabilities: vi.fn().mockResolvedValue({ supportsContainer: false, osName: "Linux", abi: "x64", shellName: "bash", ripgrep: true }),
      deleteContainer: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;

    useNodeStore.setState({
      client: secClientA,
      activeNodeId: "n-sec-a",
      serverInfo: { capabilities: ["core.chat", "workspace", "linux_container"] } as never,
    });
    render(<ContainerSection createSignal={0} />);
    await screen.findByDisplayValue("NodeA容器");
    fireEvent.click(screen.getByRole("button", { name: "删除容器" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));

    act(() => {
      useNodeStore.setState({
        client: secClientB,
        activeNodeId: "n-sec-b",
        serverInfo: { capabilities: ["core.chat", "workspace", "linux_container"] } as never,
      });
    });
    await screen.findByDisplayValue("NodeB容器");
    await act(async () => {
      delCtrA.resolve(undefined);
    });
    expect(screen.queryByRole("status")).not.toBeInTheDocument();
  });
});
