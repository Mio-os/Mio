import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { SessionCompressTab } from "@/features/chat/composer/sessionConfig/SessionCompressTab";
import { SessionMemoryTab } from "@/features/chat/composer/sessionConfig/SessionMemoryTab";
import { ContainerFilesPanel } from "@/features/container/ContainerFilesPanel";
import { ContainerSection } from "@/features/container/ContainerSection";
import { useCreationStore } from "@/features/creation/creationStore";
import { NodesSection } from "@/features/settings/NodesSection";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { usePetStore } from "@/store/petStore";

afterEach(() => {
  cleanup();
  useNodeStore.setState({ client: null, serverInfo: null });
  usePageCacheStore.getState().switchNode("");
});

describe("ContainerSection (ADR-0003 alignment & remote Linux container management)", () => {
  it("hides deprecated extension switches and handles uninstalled PRoot container gracefully with 暂无", async () => {
    const startInstallContainer = vi.fn().mockResolvedValue({ accepted: true });
    const listContainerFiles = vi.fn().mockRejectedValue(new Error("HTTP 404: Directory not found"));
    const fakeClient = {
      listContainers: vi.fn().mockResolvedValue([
        {
          id: "ctr-proot-1",
          name: "Python 容器",
          createdAt: 1,
          updatedAt: 1,
        },
      ]),
      getContainerCapabilities: vi.fn().mockResolvedValue({
        abi: "arm64-v8a",
        ripgrep: true,
        toybox: true,
        detail: "Android PRoot",
        proot: true,
        rootfsStatus: "Alpine",
        osName: "Android",
        shellName: "/system/bin/sh",
        supportsContainer: true,
      }),
      getContainerRuntimeSnapshot: vi.fn().mockResolvedValue({
        defaultContainerUrl: "https://example.com/alpine-aarch64.tar.gz",
        statuses: { "ctr-proot-1": { type: "not_installed" } },
        installFailures: {},
      }),
      getContainerPath: vi.fn().mockResolvedValue(""),
      startInstallContainer,
      listContainerFiles,
      getContainerStats: vi.fn().mockResolvedValue({ fileCount: 0, totalBytes: 0 }),
    } as unknown as MioBackendClient;

    useNodeStore.setState({
      client: fakeClient,
      serverInfo: { capabilities: ["linux_container", "linux_container.proot"] } as never,
    });

    render(<ContainerSection createSignal={0} />);

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "安装容器" })).toBeInTheDocument();
    });

    // Deprecated extension switches must never appear
    expect(screen.queryByText("全局共享容器")).toBeNull();
    expect(screen.queryByText("宿主机原生终端")).toBeNull();

    // Open inline install form and confirm install
    fireEvent.click(screen.getByRole("button", { name: "安装容器" }));
    const urlInput = screen.getByDisplayValue("https://example.com/alpine-aarch64.tar.gz");
    expect(urlInput).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "开始安装" }));
    await waitFor(() => {
      expect(startInstallContainer).toHaveBeenCalledWith(
        "ctr-proot-1",
        "https://example.com/alpine-aarch64.tar.gz",
      );
    });

    // Switch to 文件 tab while container is uninstalled -> shows 暂无 with zero error banner
    fireEvent.click(screen.getByRole("tab", { name: "文件" }));
    await waitFor(() => {
      expect(screen.getByText("暂无")).toBeInTheDocument();
    });
    expect(screen.queryByText(/HTTP 404/i)).toBeNull();
    expect(listContainerFiles).not.toHaveBeenCalled();
  });

  it("renders unsupported empty state and omits container calls on non-container host nodes", async () => {
    const listContainers = vi.fn();
    const getContainerCapabilities = vi.fn();
    const getContainerRuntimeSnapshot = vi.fn();
    const fakeClient = {
      listContainers,
      getContainerCapabilities,
      getContainerRuntimeSnapshot,
    } as unknown as MioBackendClient;

    useNodeStore.setState({
      client: fakeClient,
      serverInfo: { capabilities: ["core.chat", "workspace"] } as never,
    });

    render(<ContainerSection createSignal={0} />);

    expect(screen.getByText("当前节点不支持独立 Linux 容器")).toBeInTheDocument();
    expect(listContainers).not.toHaveBeenCalled();
    expect(getContainerCapabilities).not.toHaveBeenCalled();
    expect(getContainerRuntimeSnapshot).not.toHaveBeenCalled();
    expect(screen.queryByText("全局共享容器")).toBeNull();
    expect(screen.queryByText("宿主机原生终端")).toBeNull();
    expect(screen.queryByRole("button", { name: "安装容器" })).toBeNull();
    expect(screen.queryByRole("button", { name: "创建" })).toBeNull();
  });

  it("does not clobber clicking 安装容器 immediately after async mount, yet resets form when switching containers", async () => {
    let resolveSnap!: (value: unknown) => void;
    const snapPromise = new Promise((resolve) => {
      resolveSnap = resolve;
    });
    const fakeClient = {
      listContainers: vi.fn().mockResolvedValue([
        {
          id: "ctr-proot-race",
          name: "Race 容器",
          createdAt: 1,
          updatedAt: 1,
        },
        {
          id: "ctr-proot-second",
          name: "Second 容器",
          createdAt: 2,
          updatedAt: 2,
        },
      ]),
      getContainerCapabilities: vi.fn().mockResolvedValue({
        abi: "arm64-v8a",
        ripgrep: true,
        toybox: true,
        detail: "Android PRoot",
        proot: true,
        rootfsStatus: "Alpine",
        osName: "Android",
        shellName: "/system/bin/sh",
        supportsContainer: true,
      }),
      getContainerRuntimeSnapshot: vi.fn(() => snapPromise),
      getContainerPath: vi.fn().mockResolvedValue(""),
    } as unknown as MioBackendClient;

    useNodeStore.setState({
      client: fakeClient,
      serverInfo: { capabilities: ["linux_container", "linux_container.proot"] } as never,
    });

    render(<ContainerSection createSignal={0} />);

    // Negative counterexample: click synchronously on DOM commit before React passive mount effects flush
    await new Promise<void>((resolve, reject) => {
      const obs = new MutationObserver(() => {
        const btn = screen.queryByRole("button", { name: "安装容器" });
        if (!btn) return;
        obs.disconnect();
        try {
          fireEvent.click(btn);
          resolve();
        } catch (err) {
          reject(err);
        }
      });
      obs.observe(document.body, { childList: true, subtree: true });
      resolveSnap({
        defaultContainerUrl: "https://example.com/alpine-race.tar.gz",
        statuses: {
          "ctr-proot-race": { type: "not_installed" },
          "ctr-proot-second": { type: "not_installed" },
        },
        installFailures: {},
      });
    });

    expect(screen.getByDisplayValue("https://example.com/alpine-race.tar.gz")).toBeInTheDocument();

    // Positive boundary: switching to another container still resets the inline install form
    fireEvent.click(screen.getByRole("button", { name: /Second 容器/ }));
    expect(screen.queryByDisplayValue("https://example.com/alpine-race.tar.gz")).toBeNull();
  });

  it("keeps file editor open and shows error when writeContainerFileText returns false", async () => {
    const writeContainerFileText = vi.fn().mockResolvedValue(false);
    const fakeClient = {
      listContainerFiles: vi.fn().mockResolvedValue([
        {
          name: "notes.txt",
          relPath: "notes.txt",
          isDirectory: false,
          sizeBytes: 5,
          lastModified: 1,
        },
      ]),
      getContainerStats: vi.fn().mockResolvedValue({ fileCount: 1, totalBytes: 5 }),
      readContainerFileText: vi.fn().mockResolvedValue({
        text: "old content",
        truncated: false,
        totalBytes: 11,
        binary: false,
        encoding: "UTF-8",
      }),
      writeContainerFileText,
    } as unknown as MioBackendClient;

    useNodeStore.setState({
      client: fakeClient,
      serverInfo: { capabilities: [] } as never,
    });

    render(
      <ContainerFilesPanel
        container={{
          id: "ctr-write-fail",
          name: "测试容器",
          createdAt: 1,
          updatedAt: 1,
        }}
        containerReady
      />,
    );

    await waitFor(() => {
      expect(screen.getByText("notes.txt")).toBeInTheDocument();
    });
    fireEvent.click(screen.getByText("notes.txt"));
    await waitFor(() => {
      expect(screen.getByDisplayValue("old content")).toBeInTheDocument();
    });
    fireEvent.change(screen.getByDisplayValue("old content"), {
      target: { value: "unsaved user draft" },
    });
    fireEvent.click(screen.getByRole("button", { name: "保存文件" }));

    await waitFor(() => {
      expect(screen.getByText("保存「notes.txt」失败")).toBeInTheDocument();
    });
    // Editor stays open with the user's draft intact
    expect(screen.getByDisplayValue("unsaved user draft")).toBeInTheDocument();
  });

  it("shows error and does not falsely succeed when importContainerFile returns null", async () => {
    const importContainerFile = vi.fn().mockResolvedValue(null);
    const fakeClient = {
      listContainerFiles: vi.fn().mockResolvedValue([]),
      getContainerStats: vi.fn().mockResolvedValue({ fileCount: 0, totalBytes: 0 }),
      importContainerFile,
    } as unknown as MioBackendClient;

    useNodeStore.setState({
      client: fakeClient,
      serverInfo: { capabilities: [] } as never,
    });

    const { container } = render(
      <ContainerFilesPanel
        container={{
          id: "ctr-import-fail",
          name: "测试容器",
          createdAt: 1,
          updatedAt: 1,
        }}
        containerReady
      />,
    );

    await waitFor(() => {
      expect(fakeClient.listContainerFiles).toHaveBeenCalled();
    });
    const fileInput = container.querySelector('input[type="file"]') as HTMLInputElement;
    expect(fileInput).not.toBeNull();
    const file = new File(["hello"], "sample.txt", { type: "text/plain" });
    fireEvent.change(fileInput, { target: { files: [file] } });

    await waitFor(() => {
      expect(screen.getByText("导入「sample.txt」失败")).toBeInTheDocument();
    });
  });

  it("Round 18: ComposerBar restores draft when idle onSend returns false and SessionCompressTab supports offline draft save", async () => {
    const onSend = vi.fn().mockResolvedValue(false);
    useNodeStore.setState({ client: null, serverInfo: null });
    useChatStore.getState().resetForNodeSwitch();

    render(
      <ComposerBar
        activeSessionId={null}
        models={[]}
        selectedModelId=""
        generating={false}
        disabled={false}
        onSelectModel={() => {}}
        onSend={onSend}
        onStop={() => {}}
      />,
    );

    const textarea = screen.getByPlaceholderText(/输入消息/);
    fireEvent.change(textarea, { target: { value: "keep my draft" } });
    fireEvent.click(screen.getByRole("button", { name: "发送" }));

    await waitFor(() => {
      expect(onSend).toHaveBeenCalledWith("keep my draft", []);
      expect(screen.getByDisplayValue("keep my draft")).toBeInTheDocument();
    });

    // Disconnected new-chat draft save in SessionCompressTab succeeds locally
    const onStatus = vi.fn();
    render(<SessionCompressTab onStatus={onStatus} />);
    fireEvent.click(screen.getByRole("button", { name: "保存本会话参数" }));
    await waitFor(() => {
      expect(onStatus).toHaveBeenCalledWith("本会话压缩参数已保存");
    });
  });

  it("Round 19: resets uploadingCount on same-node client rotation, guards offline permission/workspace/memory ops, and clears stale errors on notices", async () => {
    let resolveUpload!: (v: unknown) => void;
    const uploadAttachmentDocument = vi.fn().mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveUpload = resolve;
        }),
    );
    const clientA = { uploadAttachmentDocument } as unknown as MioBackendClient;
    const clientB = { uploadAttachmentDocument: vi.fn() } as unknown as MioBackendClient;
    useNodeStore.setState({ activeNodeId: "node-r19", client: clientA, serverInfo: null });

    const { container, unmount } = render(
      <ComposerBar
        activeSessionId="s-r19"
        models={[]}
        selectedModelId=""
        generating={false}
        disabled={false}
        onSelectModel={() => {}}
        onSend={vi.fn().mockResolvedValue(true)}
        onStop={() => {}}
      />,
    );
    const fileInput = container.querySelectorAll('input[type="file"]')[1] as HTMLInputElement;
    fireEvent.change(fileInput, {
      target: { files: [new File(["abc"], "doc.txt", { type: "text/plain" })] },
    });
    await waitFor(() => {
      expect(screen.getByText("处理附件中…")).toBeInTheDocument();
    });
    useNodeStore.setState({ activeNodeId: "node-r19", client: null });
    useNodeStore.setState({ activeNodeId: "node-r19", client: clientB });
    resolveUpload({ url: "file:///a1", name: "doc.txt" });
    await waitFor(() => {
      expect(screen.queryByText("处理附件中…")).not.toBeInTheDocument();
    });
    unmount();

    useChatStore.getState().resetForNodeSwitch();
    useChatStore.setState({ activeSessionId: "s-existing", sessionPermission: "GUARDED" });
    await useChatStore.getState().selectPermission(null, "FULL");
    expect(useChatStore.getState().sessionPermission).toBe("GUARDED");
    expect(useChatStore.getState().bannerError).toContain("未连接到服务器节点");
    const createErr = await useChatStore.getState().createWorkspace(null, "MyWS", "/tmp/ws");
    expect(createErr).toContain("未连接到服务器节点");

    useNodeStore.setState({ client: null, serverInfo: null });
    const onMemStatus = vi.fn();
    const memView = render(
      <SessionMemoryTab workspaceId="ws-1" workspaceName="WS" onStatus={onMemStatus} />,
    );
    fireEvent.click(screen.getByRole("button", { name: "新建记忆" }));
    fireEvent.change(screen.getByPlaceholderText(/project-notes/), {
      target: { value: "offline.md" },
    });
    fireEvent.click(screen.getByRole("button", { name: "创建" }));
    await waitFor(() => {
      expect(onMemStatus).toHaveBeenCalledWith(null, expect.stringContaining("未连接到服务器节点"));
    });
    memView.unmount();

    const creationClient = {
      deleteVideoTask: vi.fn().mockResolvedValue(undefined),
    } as unknown as MioBackendClient;
    useCreationStore.setState({
      error: "stale video error",
      notice: null,
      videoTasks: [{ id: "v1", phase: "FAILED" } as never],
    });
    await useCreationStore.getState().deleteVideo(creationClient, "v1");
    expect(useCreationStore.getState().error).toBeNull();
    expect(useCreationStore.getState().notice).toBe("已删除视频任务");

    usePetStore.setState({
      running: false,
      inAppEnabled: false,
      desktopOverlayEnabled: false,
      error: "stale pet error",
      notice: null,
    });
    usePetStore.getState().toggleRunning();
    expect(usePetStore.getState().error).toBeNull();
    expect(usePetStore.getState().notice).toContain("已自动开启应用内显示");

    useNodeStore.setState({
      nodes: [{ id: "n1", name: "本机", baseUrl: "http://127.0.0.1:8765", token: "" }],
      activeNodeId: "n1",
      status: "error",
      error: "stale connection error",
      client: null,
    });
    render(<NodesSection onConnect={() => {}} createSignal={0} />);
    expect(screen.getByText("stale connection error")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "仅保存" }));
    await waitFor(() => {
      expect(screen.queryByText("stale connection error")).not.toBeInTheDocument();
      expect(screen.getByText("节点配置已保存")).toBeInTheDocument();
    });
  });

  it("Round 20: guards offline selectModel/selectThinkingLevel without spoofing or stale bannerError leaks, disables model trigger when offline, and clears creationStore hydrate error on recovery", async () => {
    useChatStore.getState().resetForNodeSwitch();
    useChatStore.setState({
      activeSessionId: "s-r20",
      selectedModelId: "m-old",
      models: [{ id: "m-old", wireId: "gpt-4o", name: "GPT-4o", providerId: "p1", type: "CHAT" } as never],
      bannerError: "unrelated old error",
    });
    await useChatStore.getState().selectModel(null, "m-new");
    expect(useChatStore.getState().selectedModelId).toBe("m-old");
    expect(useChatStore.getState().bannerError).toContain("未连接到服务器节点");

    useChatStore.setState({ bannerError: "stale unrelated error" });
    expect(await useChatStore.getState().selectThinkingLevel(null, 2)).toBe(false);
    expect(useChatStore.getState().bannerError).toContain("未连接到服务器节点");

    const dummyClient = {} as unknown as MioBackendClient;
    useChatStore.setState({ selectedModelId: "", models: [], bannerError: "stale unrelated error" });
    expect(await useChatStore.getState().selectThinkingLevel(dummyClient, 2)).toBe(false);
    expect(useChatStore.getState().bannerError).toContain("尚未选择模型");

    useNodeStore.setState({ client: null, serverInfo: null });
    render(
      <ComposerBar
        activeSessionId={null}
        models={[]}
        selectedModelId=""
        generating={false}
        disabled
        onSelectModel={() => {}}
        onSend={vi.fn().mockResolvedValue(true)}
        onStop={() => {}}
      />,
    );
    expect(screen.getByRole("button", { name: "选择模型" })).toBeDisabled();

    const okClient = {
      listModels: vi.fn().mockResolvedValue([]),
      listProviders: vi.fn().mockResolvedValue([]),
      listImageProfiles: vi.fn().mockResolvedValue([]),
      listVideoProfiles: vi.fn().mockResolvedValue([]),
      listMediaImages: vi.fn().mockResolvedValue([]),
      listComfyImageJobs: vi.fn().mockResolvedValue([]),
      listVideoTasks: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;
    useCreationStore.setState({ hydratedAt: 1, error: "previous hydrate failure", loading: false });
    await useCreationStore.getState().hydrate(okClient, true);
    expect(useCreationStore.getState().error).toBeNull();
  });
});
