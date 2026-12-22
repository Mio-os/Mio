import { afterEach, describe, expect, it, vi } from "vitest";
import type { NodeBackground, NodeBackgroundSlot } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/socketContract";
import { buildLockWallpaperUrl, logoutWebSession } from "@/api/webAuth";
import { notifyNodeScopeReset } from "./nodeScopeReset";
import { resolveEffectiveBgView, usePreferencesStore } from "./preferencesStore";

describe("node background sync & orientation fallback", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    notifyNodeScopeReset("local");
  });

  it("syncs node background, switches landscape/portrait with cross-slot fallback, and clears on node switch", async () => {
    const revokes: string[] = [];
    let counter = 0;
    vi.spyOn(URL, "createObjectURL").mockImplementation(() => `blob:test-${++counter}`);
    vi.spyOn(URL, "revokeObjectURL").mockImplementation((u) => {
      revokes.push(u);
    });

    const nodeDto: NodeBackground = {
      mode: "image",
      solidColor: "",
      gradientId: "aurora",
      imageOpacity: 0.4,
      showOnLockScreen: true,
      hasLandscape: true,
      landscapeVersion: "v1_land",
      hasPortrait: false,
      portraitVersion: "",
      updatedAt: 1000,
    };

    const fetchBlob = vi.fn(async (_slot: NodeBackgroundSlot) => new Blob(["png"]));
    const mockClient = {
      getNodeBackground: vi.fn(async () => nodeDto),
      fetchNodeBackgroundBlob: fetchBlob,
    } as unknown as MioBackendClient;

    usePreferencesStore.getState().update("bgSourcePolicy", "follow_node");
    await usePreferencesStore.getState().syncNodeBackground(mockClient, "cloud-node-1");

    expect(fetchBlob).toHaveBeenCalledTimes(1);
    expect(fetchBlob).toHaveBeenCalledWith("landscape", false);

    // 竖屏视口下无竖屏图时自动回退横屏图
    usePreferencesStore.getState().setViewportSlot("portrait");
    const portraitFallback = resolveEffectiveBgView(usePreferencesStore.getState());
    expect(portraitFallback.isNodeManaged).toBe(true);
    expect(portraitFallback.bgMode).toBe("image");
    expect(portraitFallback.activeImageUrl).toBe("blob:test-1");
    expect(portraitFallback.bgOpacity).toBeCloseTo(0.4);

    // 切到另一个节点时立刻释放旧节点的 ObjectURL 并清空 nodeBg
    notifyNodeScopeReset("cloud-node-2");
    expect(revokes).toContain("blob:test-1");
    expect(usePreferencesStore.getState().nodeBg).toBeNull();
    expect(usePreferencesStore.getState().activeBgNodeId).toBe("cloud-node-2");
  });

  it("builds lock wallpaper URL safely and sends all=true on global logout", async () => {
    expect(buildLockWallpaperUrl("portrait", "1734_abc")).toBe(
      "/api/v1/auth/lock-wallpaper/portrait?v=1734_abc",
    );

    const fetchSpy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValue(new Response(JSON.stringify({ ok: true }), { status: 200 }));
    const ok = await logoutWebSession(true);
    expect(ok).toBe(true);
    expect(fetchSpy).toHaveBeenCalledWith(
      "/api/v1/auth/logout?all=true",
      expect.objectContaining({ method: "POST", credentials: "same-origin" }),
    );
  });
});
