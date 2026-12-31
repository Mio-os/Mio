import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { hasNodeCapability, NODE_CAPABILITY_LIST } from "@/api/capabilities";
import type { Container } from "@/api/configTypes";
import { HttpMioClient, type MioBackendClient } from "@/api/mioClient";
import type { ServerInfoResponse, SessionConfig } from "@/api/types";
import { SessionBindingTab } from "@/features/chat/composer/sessionConfig/SessionBindingTab";
import { ContainerSection } from "@/features/container/ContainerSection";
import { DataBackupSection } from "@/features/data/DataBackupSection";
import { GlobalConfigSection } from "@/features/settings/GlobalConfigSection";
import {
  getLocalToolGroupMeta,
  LOCAL_TOOL_SECTIONS,
} from "@/shared/tools/localToolMeta";
import { SettingsPage } from "@/shell/SettingsPage";
import { SettingsTreeNav } from "@/shell/SettingsTreeNav";
import { useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

const PC_SERVER_INFO: ServerInfoResponse = {
  name: "mio-desktop",
  osName: "windows",
  arch: "x86_64",
  platform: "windows",
  runtimeMode: "server",
  nodeId: "node-pc",
  protocolVersion: 1,
  capabilities: ["core.chat", "workspace", "knowledge"],
};

const ANDROID_CONTAINER_SERVER_INFO: ServerInfoResponse = {
  name: "mio-android",
  osName: "android",
  arch: "aarch64",
  platform: "android",
  runtimeMode: "server",
  nodeId: "node-android",
  protocolVersion: 1,
  // 明确不含 linux_container.proot，验证 100% 由 linux_container 单源门控
  capabilities: ["core.chat", "workspace", "linux_container", "knowledge"],
};

const SAMPLE_CONTAINERS: Container[] = [
  {
    id: "ctr-android-1",
    name: "Alpine 开发容器",
    createdAt: 1,
    updatedAt: 1,
  },
];

function makeMockClient(overrides: Partial<Record<keyof MioBackendClient, unknown>> = {}): MioBackendClient {
  return {
    getGlobalConfig: vi.fn().mockResolvedValue({
      regexEnabled: true,
      containerId: "legacy-ctr-id",
    } as SessionConfig),
    updateGlobalConfig: vi.fn().mockImplementation(async (next: SessionConfig) => next),
    listModels: vi.fn().mockResolvedValue([]),
    listAssistants: vi.fn().mockResolvedValue([]),
    listPresets: vi.fn().mockResolvedValue([]),
    listKnowledgeBases: vi.fn().mockResolvedValue([]),
    listContainers: vi.fn().mockResolvedValue(SAMPLE_CONTAINERS),
    getContainerCapabilities: vi.fn().mockResolvedValue({
      abi: "arm64-v8a",
      ripgrep: true,
      toybox: true,
      detail: "Android PRoot",
      proot: false,
      rootfsStatus: "Alpine",
      osName: "Android",
      shellName: "/system/bin/sh",
      supportsContainer: true,
    }),
    getContainerRuntimeSnapshot: vi.fn().mockResolvedValue({
      defaultContainerUrl: "https://example.com/alpine.tar.gz",
      statuses: { "ctr-android-1": { type: "not_installed" } },
      installFailures: {},
    }),
    getContainerPath: vi.fn().mockResolvedValue(""),
    listImageProfiles: vi.fn().mockResolvedValue([]),
    listVideoProfiles: vi.fn().mockResolvedValue([]),
    listRegexGroups: vi.fn().mockResolvedValue([]),
    listRegexScripts: vi.fn().mockResolvedValue([]),
    getWorkspaceHooks: vi.fn().mockResolvedValue({ exists: false, trusted: false, hooks: [] }),
    getStorageStats: vi.fn().mockResolvedValue({
      textBytes: 0,
      textCharCount: 0,
      imageBytes: 0,
      imageCount: 0,
      documentBytes: 0,
      documentCount: 0,
    }),
    estimateBackup: vi.fn().mockResolvedValue({ totalBytes: 0 }),
    ...overrides,
  } as unknown as MioBackendClient;
}

beforeEach(() => {
  vi.clearAllMocks();
  usePageCacheStore.getState().switchNode("node-t13");
  useNavStore.setState({ settingsSection: "global_config", settingsSubTab: null });
  useChatStore.getState().resetForNodeSwitch();
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  useNodeStore.setState({ client: null, activeNodeId: "", serverInfo: null });
});

describe("T13: Desktop Linux 容器声明式能力门控（linux_container）、containerId 与 /host-fs + /containers 路由", () => {
  it("能力词典将 workspace / linux_container / linux_container.proot 正确归入 core 与 platform 组", () => {
    const byId = new Map(NODE_CAPABILITY_LIST.map((item) => [item.id, item]));
    expect(byId.get("workspace")).toEqual({ id: "workspace", group: "core", label: "文件与终端" });
    expect(byId.get("linux_container")).toEqual({
      id: "linux_container",
      group: "platform",
      label: "Linux 容器",
    });
    expect(byId.get("linux_container.proot")).toEqual({
      id: "linux_container.proot",
      group: "platform",
      label: "PRoot 就绪",
    });
    // 未连接节点时：core 能力默认可见，platform 能力默认隐藏
    expect(hasNodeCapability(null, "workspace")).toBe(true);
    expect(hasNodeCapability(null, "linux_container")).toBe(false);
    expect(hasNodeCapability(null, "linux_container.proot")).toBe(false);
  });

  it("PC 节点仅声明 [core.chat, workspace] 时隐藏全部容器入口且零 listContainers 请求，修改其他配置不破坏历史 containerId", async () => {
    const updateGlobalConfig = vi.fn().mockImplementation(async (next: SessionConfig) => next);
    const listContainers = vi.fn().mockResolvedValue(SAMPLE_CONTAINERS);
    const getContainerCapabilities = vi.fn();
    const getContainerRuntimeSnapshot = vi.fn();
    const client = makeMockClient({
      listContainers,
      getContainerCapabilities,
      getContainerRuntimeSnapshot,
      updateGlobalConfig,
    });

    useNodeStore.setState({
      client,
      activeNodeId: "node-pc",
      serverInfo: PC_SERVER_INFO,
    });

    // 1. SettingsTreeNav：展开「功能配置」不含「Linux 容器」也不含旧名「工作环境」
    const { unmount: unmountNav } = render(
      <SettingsTreeNav activeSection="knowledge" onSelectSection={vi.fn()} />,
    );
    expect(screen.getByRole("button", { name: "知识库" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Linux 容器" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "工作环境" })).not.toBeInTheDocument();
    unmountNav();

    // 2. GlobalConfigSection：不渲染容器行、零 listContainers 调用、保存其他字段保留历史 containerId
    const { unmount: unmountGlobal } = render(<GlobalConfigSection />);
    const regexSwitch = await screen.findByRole("switch", { name: "启用显示正则" });
    expect(screen.queryByText("默认 Linux 容器")).not.toBeInTheDocument();
    expect(screen.queryByText("默认脚本容器")).not.toBeInTheDocument();
    expect(listContainers).toHaveBeenCalledTimes(0);

    fireEvent.click(regexSwitch);
    await waitFor(() => expect(updateGlobalConfig).toHaveBeenCalled());
    expect(updateGlobalConfig).toHaveBeenCalledWith(
      expect.objectContaining({
        regexEnabled: false,
        containerId: "legacy-ctr-id",
      }),
    );
    unmountGlobal();

    // 3. SessionBindingTab：不渲染容器下拉框且零 listContainers 调用
    const { unmount: unmountBinding } = render(<SessionBindingTab onStatus={vi.fn()} />);
    await screen.findByText("提示词注入绑定");
    expect(screen.queryByText("Linux 容器")).not.toBeInTheDocument();
    expect(screen.queryByText("脚本工作环境")).not.toBeInTheDocument();
    expect(listContainers).toHaveBeenCalledTimes(0);
    unmountBinding();

    // 4. ContainerSection：不发起容器 API 请求、展示空态提示、即使触发 createSignal 也不展示创建表单/按钮
    const { rerender } = render(<ContainerSection createSignal={0} />);
    expect(screen.getByText("当前节点不支持独立 Linux 容器")).toBeInTheDocument();
    rerender(<ContainerSection createSignal={1} />);
    expect(screen.getByText("当前节点不支持独立 Linux 容器")).toBeInTheDocument();
    expect(screen.queryByText("新建容器")).not.toBeInTheDocument();
    expect(screen.queryByText("新建工作环境")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "创建" })).not.toBeInTheDocument();
    expect(listContainers).toHaveBeenCalledTimes(0);
    expect(getContainerCapabilities).toHaveBeenCalledTimes(0);
    expect(getContainerRuntimeSnapshot).toHaveBeenCalledTimes(0);
  });

  it("Android 容器节点声明 [core.chat, workspace, linux_container]（不含 linux_container.proot）时展示侧栏/全局/会话容器绑定并拉取列表", async () => {
    const listContainers = vi.fn().mockResolvedValue(SAMPLE_CONTAINERS);
    const updateGlobalConfig = vi.fn().mockImplementation(async (next: SessionConfig) => next);
    const client = makeMockClient({ listContainers, updateGlobalConfig });

    useNodeStore.setState({
      client,
      activeNodeId: "node-android",
      serverInfo: ANDROID_CONTAINER_SERVER_INFO,
    });

    // 1. SettingsTreeNav 显示「Linux 容器」
    const { unmount: unmountNav } = render(
      <SettingsTreeNav activeSection="knowledge" onSelectSection={vi.fn()} />,
    );
    expect(screen.getByRole("button", { name: "Linux 容器" })).toBeInTheDocument();
    unmountNav();

    // 2. GlobalConfigSection 显示「默认 Linux 容器」并读写 containerId
    const { unmount: unmountGlobal } = render(<GlobalConfigSection />);
    await waitFor(() => expect(listContainers).toHaveBeenCalledTimes(1));
    const globalCombo = await screen.findByRole("combobox", { name: "默认 Linux 容器" });
    expect(screen.getByText("执行工具命令时默认绑定的独立 Linux 容器")).toBeInTheDocument();
    fireEvent.click(globalCombo);
    expect(screen.getByRole("option", { name: "宿主机原生（不使用容器）" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("option", { name: "Alpine 开发容器" }));
    await waitFor(() =>
      expect(updateGlobalConfig).toHaveBeenCalledWith(
        expect.objectContaining({ containerId: "ctr-android-1" }),
      ),
    );
    unmountGlobal();

    // 3. SessionBindingTab 显示「Linux 容器」及空选项「宿主机原生（不使用容器）」并调用 listContainers
    const { unmount: unmountBinding } = render(<SessionBindingTab onStatus={vi.fn()} />);
    await waitFor(() => expect(listContainers).toHaveBeenCalledTimes(2));
    expect(screen.getByText("Linux 容器")).toBeInTheDocument();
    const bindingCombo = screen.getByRole("combobox", { name: "Linux 容器" });
    fireEvent.click(bindingCombo);
    expect(screen.getByRole("option", { name: "宿主机原生（不使用容器）" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Alpine 开发容器" })).toBeInTheDocument();
    unmountBinding();

    // 4. ContainerSection 正常加载并展示新文案（Linux 容器 / 新建容器 / 容器名称 / 删除容器）
    const { rerender } = render(<ContainerSection createSignal={0} />);
    await waitFor(() => expect(listContainers).toHaveBeenCalledTimes(3));
    expect(await screen.findByText("Linux 容器（1）")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "删除容器" })).toBeInTheDocument();

    rerender(<ContainerSection createSignal={1} />);
    expect(screen.getByText("新建容器")).toBeInTheDocument();
    expect(screen.getByText("容器名称")).toBeInTheDocument();
  });

  it("停留在 container 页时切至无 linux_container 节点或断连（serverInfo=null）自动回退至 global_config，而核心页断连保留 DisconnectedCard", async () => {
    const client = makeMockClient();

    // 场景 A：容器节点 -> 切至无 linux_container 的 PC 节点
    useNodeStore.setState({
      client,
      activeNodeId: "node-android",
      serverInfo: ANDROID_CONTAINER_SERVER_INFO,
    });
    useNavStore.setState({ settingsSection: "container", settingsSubTab: null });

    render(<SettingsPage onConnect={vi.fn()} />);
    expect(useNavStore.getState().settingsSection).toBe("container");

    act(() => {
      useNodeStore.setState({ serverInfo: PC_SERVER_INFO });
    });
    await waitFor(() => {
      expect(useNavStore.getState().settingsSection).toBe("global_config");
    });

    // 场景 B：容器节点 -> 断开连接（serverInfo = null, client = null）自动切离 container
    act(() => {
      useNodeStore.setState({ client, serverInfo: ANDROID_CONTAINER_SERVER_INFO });
      useNavStore.setState({ settingsSection: "container", settingsSubTab: null });
    });
    expect(useNavStore.getState().settingsSection).toBe("container");

    act(() => {
      useNodeStore.setState({ client: null, serverInfo: null });
    });
    await waitFor(() => {
      expect(useNavStore.getState().settingsSection).toBe("global_config");
    });

    // 场景 C（反例守卫）：核心能力页（knowledge）断连时不得误切走，保留展示 DisconnectedCard
    act(() => {
      useNodeStore.setState({ client: null, serverInfo: null });
      useNavStore.setState({ settingsSection: "knowledge", settingsSubTab: null });
    });
    await waitFor(() => {
      expect(screen.getByText(/未连接节点/)).toBeInTheDocument();
    });
    expect(useNavStore.getState().settingsSection).toBe("knowledge");
  });

  it("HttpMioClient 路由严格对齐 /api/v1/host-fs/* 与 /api/v1/containers/*，并在 501 NOT_IMPLEMENTED 时抛出标准错误", async () => {
    const calls: Array<{ url: string; method: string; body?: string }> = [];
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      const method = init?.method ?? "GET";
      const body = typeof init?.body === "string" ? init.body : undefined;
      calls.push({ url, method, body });

      if (url.endsWith("/api/v1/containers") && method === "POST") {
        return new Response(
          JSON.stringify({ code: "NOT_IMPLEMENTED", message: "Container not supported" }),
          { status: 501, headers: { "Content-Type": "application/json" } },
        );
      }
      if (url.includes("/api/v1/host-fs/mkdir")) {
        return new Response(JSON.stringify({ value: "/tmp/demo/sub" }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        });
      }
      if (url.includes("/api/v1/host-fs/roots")) {
        return new Response(
          JSON.stringify({ osName: "Windows", defaultPath: "D:/", roots: [], hostAccessGranted: true }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        );
      }
      if (url.includes("/api/v1/host-fs/dirs")) {
        return new Response(
          JSON.stringify({ currentPath: "D:/proj", entries: [], canCreate: true }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        );
      }
      if (url.endsWith("/api/v1/containers/runtime")) {
        return new Response(
          JSON.stringify({ defaultContainerUrl: "", statuses: {}, installFailures: {} }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        );
      }
      if (url.endsWith("/api/v1/containers/ctr-1/rootfs") && method === "DELETE") {
        return new Response(
          JSON.stringify({ accepted: true, path: "" }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        );
      }
      return new Response(JSON.stringify([]), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    });

    const httpClient = new HttpMioClient("http://127.0.0.1:8765", "tok");
    await httpClient.browseHostRoots("ws-1");
    await httpClient.browseHostDirectories("ws-1", "D:/proj", true);
    const createdDir = await httpClient.createHostDirectory("ws-1", "D:/proj", "sub");
    expect(createdDir).toBe("/tmp/demo/sub");
    await httpClient.listContainers();
    await httpClient.getContainerRuntimeSnapshot();
    await httpClient.uninstallContainerRootfs("ctr-1");
    await expect(httpClient.createContainer("pc-unsupported")).rejects.toMatchObject({
      status: 501,
      code: "NOT_IMPLEMENTED",
    });

    expect(fetchMock).toHaveBeenCalled();
    expect(calls.map((c) => `${c.method} ${new URL(c.url).pathname}${new URL(c.url).search}`)).toEqual([
      "GET /api/v1/host-fs/roots?workspaceId=ws-1",
      "GET /api/v1/host-fs/dirs?workspaceId=ws-1&path=D%3A%2Fproj&includeFiles=true",
      "POST /api/v1/host-fs/mkdir",
      "GET /api/v1/containers",
      "GET /api/v1/containers/runtime",
      "DELETE /api/v1/containers/ctr-1/rootfs",
      "POST /api/v1/containers",
    ]);
    expect(JSON.parse(calls[2].body ?? "{}")).toEqual({
      workspaceId: "ws-1",
      parentPath: "D:/proj",
      name: "sub",
    });
  });

  it("工具目录与备份文案统一为「文件与终端」「图像与视频」与「Linux 容器」，20 标准组零旧名泄漏", async () => {
    expect(LOCAL_TOOL_SECTIONS).toHaveLength(9);
    expect(LOCAL_TOOL_SECTIONS.flatMap((s) => s.groupIds)).toHaveLength(20);

    const workspaceSection = LOCAL_TOOL_SECTIONS.find((s) => s.id === "workspace");
    expect(workspaceSection?.title).toBe("文件与终端");
    expect(workspaceSection?.groupIds).toEqual(["workspace"]);

    const workspaceMeta = getLocalToolGroupMeta("workspace");
    expect(workspaceMeta.name).toBe("文件与终端");
    expect(workspaceMeta.subtitle).toBe("读写工作区文件、搜索代码与执行终端命令");
    expect(workspaceMeta.icon).toBe("Container");

    const contextMeta = getLocalToolGroupMeta("context");
    expect(contextMeta.icon).toBe("ContainerInfo");

    const mediaSection = LOCAL_TOOL_SECTIONS.find((s) => s.id === "media");
    expect(mediaSection?.title).toBe("图像与视频");
    expect(mediaSection?.groupIds).toEqual(["media"]);
    expect(getLocalToolGroupMeta("media").name).toBe("图像与视频");

    const webFetchMeta = getLocalToolGroupMeta("web_fetch");
    expect(webFetchMeta.icon).toBe("ToolWebFetch");

    const jobMeta = getLocalToolGroupMeta("job");
    expect(jobMeta.subtitle).toContain("输入");
    expect(jobMeta.subtitle).toContain("取消");

    const inspectBackupZip = vi.fn().mockResolvedValue({
      formatVersion: 1,
      manifest: {
        device: "Android",
        exportedAt: 1700000000000,
        databases: [],
        sections: [{ name: "containers", fileCount: 2, bytes: 1024 }],
      },
    });
    const client = makeMockClient({ inspectBackupZip });
    useNodeStore.setState({
      client,
      activeNodeId: "node-backup",
      serverInfo: ANDROID_CONTAINER_SERVER_INFO,
    });

    const { container } = render(<DataBackupSection />);
    await waitFor(() => expect(client.getStorageStats).toHaveBeenCalled());
    const fileInput = container.querySelector('input[type="file"]') as HTMLInputElement;
    const zipFile = new File(["zip"], "backup.zip", { type: "application/zip" });
    fireEvent.change(fileInput, { target: { files: [zipFile] } });

    expect(await screen.findByText("Linux 容器")).toBeInTheDocument();
    expect(screen.queryByText("工作环境")).not.toBeInTheDocument();
  });
});
