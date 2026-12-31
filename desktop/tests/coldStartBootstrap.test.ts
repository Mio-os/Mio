import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { BRAND_SPRITE_FINGERPRINT, runGpuCompositorWarmup, Z_LAYER } from "@/designsystem";
import {
  BOOTSTRAP_SCHEMA_VERSION,
  runColdStartBootstrap,
  STABILITY_WINDOW_MS,
  startStabilityWatchdog,
  STORAGE_BOOTSTRAP_STAMP_KEY,
} from "@/store/coldStartBootstrap";
import { safeStorageGet, safeStorageSet } from "@/store/safeStorage";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { LOCAL_SIDECAR_NODE_ID, useNodeStore } from "@/store/nodeStore";

const tauriInvokeMock = vi.fn();

vi.mock("@tauri-apps/api/core", () => ({
  invoke: (...args: unknown[]) => tauriInvokeMock(...args),
}));

function clearTauriRuntime() {
  delete (window as unknown as Record<string, unknown>).__TAURI_INTERNALS__;
}

function enableTauriRuntime() {
  (window as unknown as Record<string, unknown>).__TAURI_INTERNALS__ = {};
}

describe("coldStartBootstrap & real GPU warmup", () => {
  const initialUrl = window.location.href;

  beforeEach(() => {
    localStorage.clear();
    clearTauriRuntime();
    tauriInvokeMock.mockReset();
    window.history.replaceState({}, "", "/");
    document.querySelectorAll('[data-mio-gpu-warmup="true"]').forEach((el) => el.remove());
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    clearTauriRuntime();
    window.history.replaceState({}, "", initialUrl);
    document.querySelectorAll('[data-mio-gpu-warmup="true"]').forEach((el) => el.remove());
  });

  it("runs warmup on first launch, persists stamp, and skips in 0ms on second warm launch", async () => {
    const runWarmup = vi.fn(async () => ({ timedOut: false }));

    const first = await runColdStartBootstrap({ runWarmup });
    expect(first.ran).toBe(true);
    expect(first.timedOut).toBe(false);
    expect(runWarmup).toHaveBeenCalledTimes(1);

    const rawStamp = safeStorageGet(STORAGE_BOOTSTRAP_STAMP_KEY);
    expect(rawStamp).not.toBeNull();
    const stamp = JSON.parse(rawStamp!) as {
      schemaVersion: number;
      appVersion: string;
      assetFingerprint: string;
      runtimeFingerprint: string;
    };
    expect(stamp.schemaVersion).toBe(BOOTSTRAP_SCHEMA_VERSION);
    expect(stamp.schemaVersion).toBe(1);
    expect(stamp.assetFingerprint).toBe(BRAND_SPRITE_FINGERPRINT);
    expect(stamp.runtimeFingerprint).toBe(navigator.userAgent);

    const second = await runColdStartBootstrap({ runWarmup });
    expect(second.ran).toBe(false);
    expect(second.timedOut).toBe(false);
    expect(runWarmup).toHaveBeenCalledTimes(1);
  });

  it("re-runs warmup and prunes stale SWR keys when schemaVersion changes while preserving Tier-1 node storage", async () => {
    const nodesPayload = JSON.stringify([
      { id: "n1", name: "My Node", baseUrl: "http://127.0.0.1:8765", token: "tok" },
    ]);
    safeStorageSet("mio.desktop.swr.usage.v1:n1", JSON.stringify({ totalTokens: 42 }));
    safeStorageSet("mio.desktop.swr.extra.v1:n2", JSON.stringify({ ok: true }));
    safeStorageSet("mio.desktop.nodes.v1", nodesPayload);
    safeStorageSet(
      STORAGE_BOOTSTRAP_STAMP_KEY,
      JSON.stringify({
        schemaVersion: 0,
        appVersion: "0.1.0",
        assetFingerprint: BRAND_SPRITE_FINGERPRINT,
        runtimeFingerprint: navigator.userAgent,
      }),
    );

    const runWarmup = vi.fn(async () => ({ timedOut: false }));
    const res = await runColdStartBootstrap({ runWarmup });

    expect(res.ran).toBe(true);
    expect(runWarmup).toHaveBeenCalledTimes(1);
    expect(safeStorageGet("mio.desktop.swr.usage.v1:n1")).toBeNull();
    expect(safeStorageGet("mio.desktop.swr.extra.v1:n2")).toBeNull();
    expect(safeStorageGet("mio.desktop.nodes.v1")).toBe(nodesPayload);

    const updated = JSON.parse(safeStorageGet(STORAGE_BOOTSTRAP_STAMP_KEY)!) as {
      schemaVersion: number;
    };
    expect(updated.schemaVersion).toBe(BOOTSTRAP_SCHEMA_VERSION);
  });

  it("hard-timeout caps stalled warmup at 600ms without hanging and does NOT certify incomplete warmup", async () => {
    vi.useFakeTimers();
    enableTauriRuntime();
    tauriInvokeMock.mockImplementation(async (cmd: string) => {
      if (cmd === "bootstrap_get_context") {
        return {
          appVersion: "0.1.0",
          buildHash: "hash-timeout",
          nativeColdReason: "first_install",
          portableMode: true,
          prunedOnBoot: false,
          autoStartLocalSidecar: true,
        };
      }
      return undefined;
    });
    const stalledWarmup = vi.fn(() => new Promise<void>(() => {}));

    const promise = runColdStartBootstrap({ runWarmup: stalledWarmup });
    await vi.advanceTimersByTimeAsync(600);
    const result = await promise;

    expect(stalledWarmup).toHaveBeenCalledTimes(1);
    expect(result.ran).toBe(true);
    expect(result.timedOut).toBe(true);
    expect(safeStorageGet(STORAGE_BOOTSTRAP_STAMP_KEY)).toBeNull();
    expect(tauriInvokeMock).not.toHaveBeenCalledWith("bootstrap_mark_complete", expect.anything());

    // Subsequent visible launch retries warmup, succeeds, and persists stamp
    vi.useRealTimers();
    const okWarmup = vi.fn(async () => ({ timedOut: false }));
    const retry = await runColdStartBootstrap({ runWarmup: okWarmup });
    expect(retry.ran).toBe(true);
    expect(retry.timedOut).toBe(false);
    expect(okWarmup).toHaveBeenCalledTimes(1);
    expect(safeStorageGet(STORAGE_BOOTSTRAP_STAMP_KEY)).not.toBeNull();
    expect(tauriInvokeMock).toHaveBeenCalledWith("bootstrap_mark_complete", {
      assetFingerprint: BRAND_SPRITE_FINGERPRINT,
      runtimeFingerprint: navigator.userAgent,
      schemaVersion: BOOTSTRAP_SCHEMA_VERSION,
    });
  });

  it("skips completely for pet_overlay window and falls back safely in Browser Web mode (no Tauri IPC)", async () => {
    const runWarmup = vi.fn(async () => ({ timedOut: false }));

    const overlayResult = await runColdStartBootstrap({ isPetOverlay: true, runWarmup });
    expect(overlayResult).toEqual({
      ran: false,
      reason: "pet_overlay",
      timedOut: false,
    });
    expect(runWarmup).not.toHaveBeenCalled();
    expect(localStorage.length).toBe(0);
    expect(tauriInvokeMock).not.toHaveBeenCalled();

    // Also skips when URL query has ?window=pet_overlay
    window.history.replaceState({}, "", "/?window=pet_overlay");
    const queryOverlayResult = await runColdStartBootstrap({ runWarmup });
    expect(queryOverlayResult.ran).toBe(false);
    expect(queryOverlayResult.reason).toBe("pet_overlay");
    expect(localStorage.length).toBe(0);

    // Browser Web mode (no __TAURI_INTERNALS__) runs cleanly with zero Tauri IPC
    window.history.replaceState({}, "", "/");
    const webResult = await runColdStartBootstrap({ runWarmup });
    expect(webResult.ran).toBe(true);
    expect(runWarmup).toHaveBeenCalledTimes(1);
    expect(tauriInvokeMock).not.toHaveBeenCalled();
  });

  it("runGpuCompositorWarmup mounts realistic 280x220 compositor host without z-index:-1 or contain:strict and cleans up after 3 rAFs", async () => {
    const rafQueue: FrameRequestCallback[] = [];
    let nextRafId = 1;
    vi.spyOn(window, "requestAnimationFrame").mockImplementation((cb) => {
      rafQueue.push(cb);
      return nextRafId++;
    });
    vi.spyOn(window, "cancelAnimationFrame").mockImplementation(() => {});

    const warmupPromise = runGpuCompositorWarmup({ timeoutMs: 600 });

    const host = document.body.querySelector<HTMLDivElement>('[data-mio-gpu-warmup="true"]');
    expect(host).not.toBeNull();
    expect(host!.getAttribute("aria-hidden")).toBe("true");
    expect(host!.style.width).toBe("280px");
    expect(host!.style.height).toBe("220px");
    expect(host!.style.opacity).toBe("0.005");
    expect(Number(host!.style.zIndex)).toBeGreaterThan(Z_LAYER.toast);
    expect(host!.style.background || host!.style.backgroundColor).toContain("var(--mio-bg)");
    expect(host!.style.cssText.toLowerCase()).not.toContain("contain:strict");
    expect(host!.style.cssText.toLowerCase()).not.toContain("contain: strict");

    const floatSlot = host!.querySelector<HTMLElement>(".mio-slot-dialog-surface.rounded-mio-xl");
    expect(floatSlot).not.toBeNull();
    expect(host!.querySelector(".mio-slot-control-raised.rounded-mio-xl")).not.toBeNull();
    expect(host!.querySelector(".mio-slot-pill.rounded-mio-pill")).not.toBeNull();
    expect(host!.querySelector(".mio-modal-backdrop")).not.toBeNull();
    expect(host!.textContent).toContain("AaBb0123模型提供商");
    expect(floatSlot!.style.transform).toContain("scale(0.92)");
    expect(floatSlot!.style.borderRadius).toBe("16px");

    // Frame 1
    expect(rafQueue).toHaveLength(1);
    rafQueue.shift()!(16);
    expect(document.body.contains(host)).toBe(true);

    // Frame 2 mutates float slot transform and borderRadius
    expect(rafQueue).toHaveLength(1);
    rafQueue.shift()!(32);
    expect(floatSlot!.style.transform).toContain("scale(1)");
    expect(floatSlot!.style.borderRadius).toBe("20px");
    expect(document.body.contains(host)).toBe(true);

    // Frame 3 cleans up host and resolves { timedOut: false }
    expect(rafQueue).toHaveLength(1);
    rafQueue.shift()!(48);

    const outcome = await warmupPromise;
    expect(outcome).toEqual({ timedOut: false });
    expect(document.body.querySelector('[data-mio-gpu-warmup="true"]')).toBeNull();
  });

  it("integrates with Tauri bootstrap IPC, stability watchdog, and nodeStore auto-sidecar sync", async () => {
    vi.useFakeTimers();
    enableTauriRuntime();
    tauriInvokeMock.mockImplementation(async (cmd: string) => {
      if (cmd === "bootstrap_get_context") {
        return {
          appVersion: "0.1.0",
          buildHash: "abc123def456",
          nativeColdReason: "first_install",
          portableMode: true,
          prunedOnBoot: false,
          autoStartLocalSidecar: true,
        };
      }
      return undefined;
    });

    const runWarmup = vi.fn(async () => ({ timedOut: false }));
    const res = await runColdStartBootstrap({ runWarmup });
    expect(res.ran).toBe(true);
    expect(res.reason).toBe("first_install");
    expect(tauriInvokeMock).toHaveBeenCalledWith("bootstrap_get_context");
    expect(tauriInvokeMock).toHaveBeenCalledWith("bootstrap_mark_complete", {
      assetFingerprint: BRAND_SPRITE_FINGERPRINT,
      runtimeFingerprint: navigator.userAgent,
      schemaVersion: BOOTSTRAP_SCHEMA_VERSION,
    });

    // Stability watchdog marks healthy after 10s
    const stopWatchdog = startStabilityWatchdog();
    await vi.advanceTimersByTimeAsync(STABILITY_WINDOW_MS - 1);
    expect(tauriInvokeMock).not.toHaveBeenCalledWith("bootstrap_mark_healthy");
    await vi.advanceTimersByTimeAsync(1);
    expect(tauriInvokeMock).toHaveBeenCalledWith("bootstrap_mark_healthy");
    stopWatchdog();
    vi.useRealTimers();

    // nodeStore syncs autoStartLocalSidecar to native bootstrap state
    useNodeStore.getState().selectNode(LOCAL_SIDECAR_NODE_ID);
    await vi.waitFor(() => {
      expect(tauriInvokeMock).toHaveBeenCalledWith("bootstrap_set_auto_sidecar", { enabled: true });
    });

    useNodeStore.getState().selectNode("local-default");
    await vi.waitFor(() => {
      expect(tauriInvokeMock).toHaveBeenCalledWith("bootstrap_set_auto_sidecar", { enabled: false });
    });
  });

  it("runGpuCompositorWarmup cleans up DOM host and resolves timedOut:true when rAF stalls", async () => {
    vi.useFakeTimers();
    const cancelSpy = vi.spyOn(window, "cancelAnimationFrame").mockImplementation(() => {});
    vi.spyOn(window, "requestAnimationFrame").mockImplementation(() => 99);

    const warmupPromise = runGpuCompositorWarmup({ timeoutMs: 600 });
    expect(document.body.querySelector('[data-mio-gpu-warmup="true"]')).not.toBeNull();

    await vi.advanceTimersByTimeAsync(600);
    const outcome = await warmupPromise;

    expect(outcome).toEqual({ timedOut: true });
    expect(cancelSpy).toHaveBeenCalledWith(99);
    expect(document.body.querySelector('[data-mio-gpu-warmup="true"]')).toBeNull();
  });

  it("prunes stale SWR keys synchronously before async IPC settles and before immediate switchNode() reads them", async () => {
    enableTauriRuntime();
    let resolveContext!: (val: unknown) => void;
    tauriInvokeMock.mockImplementation((cmd: string) => {
      if (cmd === "bootstrap_get_context") {
        return new Promise((resolve) => {
          resolveContext = resolve;
        });
      }
      return Promise.resolve(undefined);
    });

    const nodesPayload = JSON.stringify([
      { id: "n1", name: "Node 1", baseUrl: "http://127.0.0.1:8765", token: "tok" },
    ]);
    safeStorageSet("mio.desktop.swr.usage.v1:n1", JSON.stringify({ totalTokens: 999 }));
    safeStorageSet("mio.desktop.nodes.v1", nodesPayload);
    safeStorageSet(
      STORAGE_BOOTSTRAP_STAMP_KEY,
      JSON.stringify({
        schemaVersion: 0,
        appVersion: "0.1.0",
        assetFingerprint: BRAND_SPRITE_FINGERPRINT,
        runtimeFingerprint: navigator.userAgent,
      }),
    );

    usePageCacheStore.getState().switchNode("");
    const runWarmup = vi.fn(async () => ({ timedOut: false }));

    // Invoke fire-and-forget just like AppShell does, WITHOUT awaiting yet
    const bootPromise = runColdStartBootstrap({ runWarmup });

    // Stale SWR key must ALREADY be purged synchronously before native IPC resolves
    expect(safeStorageGet("mio.desktop.swr.usage.v1:n1")).toBeNull();
    expect(safeStorageGet("mio.desktop.nodes.v1")).toBe(nodesPayload);

    // Immediately-following switchNode() must NOT hydrate stale pre-migration usage snapshot
    usePageCacheStore.getState().switchNode("n1");
    expect(usePageCacheStore.getState().usageStats).toBeNull();

    // Let pending Tauri IPC finish cleanly
    await vi.waitFor(() => expect(typeof resolveContext).toBe("function"));
    resolveContext({
      appVersion: "0.1.0",
      buildHash: "build-sync-test",
      nativeColdReason: null,
      portableMode: true,
      prunedOnBoot: false,
      autoStartLocalSidecar: true,
    });

    const res = await bootPromise;
    expect(res.ran).toBe(true);
    expect(runWarmup).toHaveBeenCalledTimes(1);
    usePageCacheStore.getState().switchNode("");
  });

  it("synchronously prunes stale SWR snapshots when local bootstrap stamp JSON is corrupt", async () => {
    enableTauriRuntime();
    let resolveContext!: (val: unknown) => void;
    tauriInvokeMock.mockImplementation((cmd: string) => {
      if (cmd === "bootstrap_get_context") {
        return new Promise((resolve) => {
          resolveContext = resolve;
        });
      }
      return Promise.resolve(undefined);
    });

    const nodesPayload = JSON.stringify([{ id: "n1", name: "N1", baseUrl: "http://127.0.0.1:8765", token: "t" }]);
    safeStorageSet("mio.desktop.swr.usage.v1:n1", JSON.stringify({ totalTokens: 777 }));
    safeStorageSet("mio.desktop.nodes.v1", nodesPayload);
    safeStorageSet(STORAGE_BOOTSTRAP_STAMP_KEY, "{not-valid-json");

    const runWarmup = vi.fn(async () => ({ timedOut: false }));
    const bootPromise = runColdStartBootstrap({ runWarmup });

    // Must be purged synchronously before native IPC settles
    expect(safeStorageGet("mio.desktop.swr.usage.v1:n1")).toBeNull();
    expect(safeStorageGet("mio.desktop.nodes.v1")).toBe(nodesPayload);

    await vi.waitFor(() => expect(typeof resolveContext).toBe("function"));
    resolveContext({
      appVersion: "0.1.0",
      buildHash: "hash-corrupt",
      nativeColdReason: null,
      portableMode: true,
      prunedOnBoot: false,
      autoStartLocalSidecar: true,
    });
    const res = await bootPromise;
    expect(res.ran).toBe(true);
    expect(res.reason).toBe("corrupt_stamp");
  });

  it("defines __MIO_APP_VERSION__ in Vitest and triggers cold bootstrap on version, asset, runtime, and nativeColdReason drift", async () => {
    expect(typeof __MIO_APP_VERSION__).toBe("string");
    expect(__MIO_APP_VERSION__.trim().length).toBeGreaterThan(0);

    const runWarmup = vi.fn(async () => ({ timedOut: false }));
    const seedStamp = (overrides: Record<string, unknown>) => {
      safeStorageSet(
        STORAGE_BOOTSTRAP_STAMP_KEY,
        JSON.stringify({
          schemaVersion: BOOTSTRAP_SCHEMA_VERSION,
          appVersion: __MIO_APP_VERSION__,
          assetFingerprint: BRAND_SPRITE_FINGERPRINT,
          runtimeFingerprint: navigator.userAgent,
          completedAtMs: Date.now(),
          ...overrides,
        }),
      );
    };

    seedStamp({ appVersion: "0.0.1-old" });
    expect((await runColdStartBootstrap({ runWarmup })).reason).toBe("version_changed");

    seedStamp({ assetFingerprint: "0000000000000000" });
    expect((await runColdStartBootstrap({ runWarmup })).reason).toBe("asset_changed");

    seedStamp({ runtimeFingerprint: "OldWebView/1.0" });
    expect((await runColdStartBootstrap({ runWarmup })).reason).toBe("runtime_changed");

    // Native cold reason overrides an otherwise matching warm local stamp
    enableTauriRuntime();
    tauriInvokeMock.mockImplementation(async (cmd: string) => {
      if (cmd === "bootstrap_get_context") {
        return {
          appVersion: __MIO_APP_VERSION__,
          buildHash: "build-override",
          nativeColdReason: "missing_tier2_cache",
          portableMode: true,
          prunedOnBoot: false,
          autoStartLocalSidecar: true,
        };
      }
      return undefined;
    });
    seedStamp({ appVersion: `${__MIO_APP_VERSION__}+build-override` });
    expect((await runColdStartBootstrap({ runWarmup })).reason).toBe("missing_tier2_cache");
  });

  it("stopLocalSidecar disables future native auto-sidecar pre-spawn", async () => {
    enableTauriRuntime();
    tauriInvokeMock.mockResolvedValue(undefined);

    await useNodeStore.getState().stopLocalSidecar();

    expect(tauriInvokeMock).toHaveBeenCalledWith("sidecar_stop");
    expect(tauriInvokeMock).toHaveBeenCalledWith("bootstrap_set_auto_sidecar", { enabled: false });
  });
});
