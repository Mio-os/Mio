import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import { WorkEnvSection } from "@/features/workenv/WorkEnvSection";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

afterEach(() => {
  cleanup();
  useNodeStore.setState({ client: null, serverInfo: null });
  usePageCacheStore.getState().switchNode("");
});

describe("WorkEnvSection (ADR-0003 alignment & remote Linux container management)", () => {
  it("hides deprecated extension switches and handles uninstalled PRoot container gracefully with 暂无", async () => {
    const startInstallLinuxEnv = vi.fn().mockResolvedValue({ accepted: true });
    const listWorkEnvFiles = vi.fn().mockRejectedValue(new Error("HTTP 404: Directory not found"));
    const fakeClient = {
      listWorkEnvs: vi.fn().mockResolvedValue([
        {
          id: "env-proot-1",
          name: "Python 容器",
          createdAt: 1,
          updatedAt: 1,
          kind: "ANDROID_PROOT",
          hostPath: "",
        },
      ]),
      getWorkEnvCapabilities: vi.fn().mockResolvedValue({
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
      getLinuxEnvSnapshot: vi.fn().mockResolvedValue({
        defaultContainerUrl: "https://example.com/alpine-aarch64.tar.gz",
        statuses: { "env-proot-1": { type: "not_installed" } },
        installFailures: {},
      }),
      getLinuxEnvPath: vi.fn().mockResolvedValue(""),
      startInstallLinuxEnv,
      listWorkEnvFiles,
      getWorkEnvStats: vi.fn().mockResolvedValue({ fileCount: 0, totalBytes: 0 }),
    } as unknown as MioBackendClient;

    useNodeStore.setState({
      client: fakeClient,
      serverInfo: { capabilities: ["workenv.proot"] } as never,
    });

    render(<WorkEnvSection createSignal={0} />);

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
      expect(startInstallLinuxEnv).toHaveBeenCalledWith(
        "env-proot-1",
        "https://example.com/alpine-aarch64.tar.gz",
      );
    });

    // Switch to 文件 tab while container is uninstalled -> shows 暂无 with zero error banner
    fireEvent.click(screen.getByRole("tab", { name: "文件" }));
    await waitFor(() => {
      expect(screen.getByText("暂无")).toBeInTheDocument();
    });
    expect(screen.queryByText(/HTTP 404/i)).toBeNull();
    expect(listWorkEnvFiles).not.toHaveBeenCalled();
  });

  it("renders installed container info and omits linux-env calls on non-container host nodes", async () => {
    const getLinuxEnvSnapshot = vi.fn();
    const fakeClient = {
      listWorkEnvs: vi.fn().mockResolvedValue([
        {
          id: "env-win-1",
          name: "Win 隔离区",
          createdAt: 1,
          updatedAt: 1,
          kind: "HOST_SANDBOX",
          hostPath: "",
        },
      ]),
      getWorkEnvCapabilities: vi.fn().mockResolvedValue({
        abi: "x86_64",
        ripgrep: true,
        toybox: false,
        detail: "native host (windows)",
        proot: false,
        rootfsStatus: "HOST_NATIVE",
        osName: "windows",
        shellName: "powershell",
        supportsContainer: false,
      }),
      getLinuxEnvSnapshot,
    } as unknown as MioBackendClient;

    useNodeStore.setState({
      client: fakeClient,
      serverInfo: { capabilities: [] } as never,
    });

    render(<WorkEnvSection createSignal={0} />);

    await waitFor(() => {
      expect(screen.getByText("windows · x86_64")).toBeInTheDocument();
      expect(screen.getByText("powershell")).toBeInTheDocument();
      expect(screen.getByText("ripgrep 就绪")).toBeInTheDocument();
    });
    expect(getLinuxEnvSnapshot).not.toHaveBeenCalled();
    expect(screen.queryByText("全局共享容器")).toBeNull();
    expect(screen.queryByText("宿主机原生终端")).toBeNull();
    expect(screen.queryByRole("button", { name: "安装容器" })).toBeNull();
  });

  it("does not clobber clicking 安装容器 immediately after async mount, yet resets form when switching workenvs", async () => {
    let resolveSnap!: (value: unknown) => void;
    const snapPromise = new Promise((resolve) => {
      resolveSnap = resolve;
    });
    const fakeClient = {
      listWorkEnvs: vi.fn().mockResolvedValue([
        {
          id: "env-proot-race",
          name: "Race 容器",
          createdAt: 1,
          updatedAt: 1,
          kind: "ANDROID_PROOT",
          hostPath: "",
        },
        {
          id: "env-proot-second",
          name: "Second 容器",
          createdAt: 2,
          updatedAt: 2,
          kind: "ANDROID_PROOT",
          hostPath: "",
        },
      ]),
      getWorkEnvCapabilities: vi.fn().mockResolvedValue({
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
      getLinuxEnvSnapshot: vi.fn(() => snapPromise),
      getLinuxEnvPath: vi.fn().mockResolvedValue(""),
    } as unknown as MioBackendClient;

    useNodeStore.setState({
      client: fakeClient,
      serverInfo: { capabilities: ["workenv.proot"] } as never,
    });

    render(<WorkEnvSection createSignal={0} />);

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
          "env-proot-race": { type: "not_installed" },
          "env-proot-second": { type: "not_installed" },
        },
        installFailures: {},
      });
    });

    expect(screen.getByDisplayValue("https://example.com/alpine-race.tar.gz")).toBeInTheDocument();

    // Positive boundary: switching to another workenv still resets the inline install form
    fireEvent.click(screen.getByRole("button", { name: /Second 容器/ }));
    expect(screen.queryByDisplayValue("https://example.com/alpine-race.tar.gz")).toBeNull();
  });
});
