import { afterEach, describe, expect, it, vi } from "vitest";
import type { NodeBackground, NodeBackgroundSlot } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/socketContract";
import { buildLockWallpaperUrl, logoutWebSession } from "@/api/webAuth";
import { optimizeImageForUpload, purgeUserAvatarCache, seedUserAvatarCache } from "@/shared";
import { notifyNodeScopeReset } from "./nodeScopeReset";
import { resolveEffectiveBgView, usePreferencesStore } from "./preferencesStore";
import {
  clearAllCachedNodeWallpapers,
  readCachedLockWallpaper,
  readCachedNodeBackgroundMeta,
  writeCachedLockWallpaper,
} from "./wallpaperStorage";

describe("node background sync & orientation fallback", () => {
  afterEach(async () => {
    vi.restoreAllMocks();
    writeCachedLockWallpaper(null);
    await clearAllCachedNodeWallpapers("cloud-node-1");
    await clearAllCachedNodeWallpapers("cloud-node-2");
    purgeUserAvatarCache();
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
    expect(fetchBlob).toHaveBeenCalledWith("landscape", false, "v1_land");
    expect(readCachedNodeBackgroundMeta("cloud-node-1")?.landscapeVersion).toBe("v1_land");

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

  it("uploads wallpaper without redundant re-download, seeds lock wallpaper seamlessly, and optimizes uploads", async () => {
    let counter = 0;
    const revokes: string[] = [];
    vi.spyOn(URL, "createObjectURL").mockImplementation(() => `blob:opt-${++counter}`);
    vi.spyOn(URL, "revokeObjectURL").mockImplementation((u) => {
      revokes.push(u);
    });

    // 1. 锁屏壁纸元数据缓存写入与关闭/隐身清空
    writeCachedLockWallpaper({
      hasLandscape: true,
      landscapeVersion: "v_lock_1",
      hasPortrait: false,
      portraitVersion: "",
      imageOpacity: 0.35,
    });
    expect(readCachedLockWallpaper()?.landscapeVersion).toBe("v_lock_1");
    usePreferencesStore.getState().seedFromLockWallpaper(readCachedLockWallpaper());
    expect(usePreferencesStore.getState().nodeBgLandscapeUrl).toBe(
      "/api/v1/auth/lock-wallpaper/landscape?v=v_lock_1",
    );
    writeCachedLockWallpaper(null);
    expect(readCachedLockWallpaper()).toBeNull();

    // 2. 上传壁纸后直接绑定本地 Blob，零重复回源下载
    const fetchBlob = vi.fn(async () => new Blob(["should-not-download"]));
    const uploadedDto: NodeBackground = {
      mode: "image",
      solidColor: "",
      gradientId: "aurora",
      imageOpacity: 0.35,
      showOnLockScreen: true,
      hasLandscape: true,
      landscapeVersion: "v2_uploaded",
      hasPortrait: false,
      portraitVersion: "",
      updatedAt: 2000,
    };
    const mockClient = {
      uploadNodeBackgroundImage: vi.fn(async () => uploadedDto),
      fetchNodeBackgroundBlob: fetchBlob,
    } as unknown as MioBackendClient;

    notifyNodeScopeReset("cloud-node-1");
    await usePreferencesStore
      .getState()
      .uploadNodeWallpaper(mockClient, "landscape", new Blob(["tiny-img"], { type: "image/jpeg" }));
    expect(fetchBlob).not.toHaveBeenCalled();
    expect(usePreferencesStore.getState().nodeBgLandscapeUrl).toBe("blob:opt-1");
    expect(usePreferencesStore.getState().nodeBgLandscapeVer).toBe("v2_uploaded");

    // 3. GIF 动图与小图走零重编码快路径；用户头像缓存按节点隔离并可原子清零
    const gif = new File([new Uint8Array(200_000)], "anim.gif", { type: "image/gif" });
    const gifRes = await optimizeImageForUpload(gif, "avatar");
    expect(gifRes.optimized).toBe(false);
    expect(gifRes.ext).toBe("gif");

    const seededAvatar = seedUserAvatarCache("cloud-node-1", "av_1", new Blob(["jpg"]));
    expect(seededAvatar).toBe("blob:opt-2");
    purgeUserAvatarCache("cloud-node-1");
    expect(revokes).toContain("blob:opt-2");

    // 4. 上传期间并发收到 SSE invalidate("node_background")：延迟合并，绝不回源重下刚上传的槽位
    let resolveUpload!: (dto: NodeBackground) => void;
    const sseFetchBlob = vi.fn(async () => new Blob(["should-not-redownload"]));
    const sseDto: NodeBackground = {
      ...uploadedDto,
      landscapeVersion: "v3_sse_race",
    };
    const raceClient = {
      uploadNodeBackgroundImage: vi.fn(
        () =>
          new Promise<NodeBackground>((r) => {
            resolveUpload = r;
          }),
      ),
      getNodeBackground: vi.fn(async () => sseDto),
      fetchNodeBackgroundBlob: sseFetchBlob,
    } as unknown as MioBackendClient;

    notifyNodeScopeReset("cloud-node-1");
    const uploadTask = usePreferencesStore
      .getState()
      .uploadNodeWallpaper(raceClient, "landscape", new Blob(["fast-img"], { type: "image/jpeg" }));
    // 模拟服务端在 HTTP 响应前先推 SSE invalidate
    await usePreferencesStore.getState().syncNodeBackground(raceClient, undefined, { fromSse: true });
    expect(raceClient.getNodeBackground).not.toHaveBeenCalled();
    resolveUpload(sseDto);
    await uploadTask;
    // 即使尾随合并同步跑完，也命中已提交的本地 blob，零回源重下
    await vi.waitFor(() => expect(raceClient.getNodeBackground).toHaveBeenCalledTimes(1));
    expect(sseFetchBlob).not.toHaveBeenCalled();
    expect(usePreferencesStore.getState().nodeBgLandscapeVer).toBe("v3_sse_race");
  });
});
