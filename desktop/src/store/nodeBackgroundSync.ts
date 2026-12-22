import type { NodeBackground, NodeBackgroundSlot } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/socketContract";
import type { captureEpoch } from "./epochGuard";

export interface NodeBgSlotSlice {
  nodeBg: NodeBackground | null;
  nodeBgSyncing: boolean;
  nodeBgLandscapeUrl: string;
  nodeBgLandscapeVer: string;
  nodeBgPortraitUrl: string;
  nodeBgPortraitVer: string;
}

export function revokeBlobUrl(url: string) {
  if (url && url.startsWith("blob:")) {
    URL.revokeObjectURL(url);
  }
}

/**
 * 并发拉取缺失或版本变化的云端双槽壁纸（零 ObjectURL 泄漏 + 零 Use-After-Revoke）：
 * 1. 异步阶段只把新 Blob 拉进局部变量，绝不提前 revoke 仍在 Store/DOM 渲染中的旧 URL；
 * 2. 若等待期间代次过期，直接丢弃并不创建 ObjectURL；
 * 3. 提交时先写入新 URL 到 Store，再只释放被替换掉的旧 URL。
 */
export async function hydrateNodeSlotBlobs<S extends NodeBgSlotSlice>(
  client: MioBackendClient,
  dto: NodeBackground,
  guard: ReturnType<typeof captureEpoch>,
  get: () => S,
  set: (partial: Partial<S>) => void,
  onCommitted: () => void,
) {
  const initial = get();
  const needLand =
    dto.hasLandscape &&
    Boolean(dto.landscapeVersion) &&
    (initial.nodeBgLandscapeVer !== dto.landscapeVersion || !initial.nodeBgLandscapeUrl);
  const needPort =
    dto.hasPortrait &&
    Boolean(dto.portraitVersion) &&
    (initial.nodeBgPortraitVer !== dto.portraitVersion || !initial.nodeBgPortraitUrl);

  if (needLand || needPort) {
    set({ nodeBgSyncing: true } as Partial<S>);
  }

  const [landBlob, portBlob] = await Promise.all([
    needLand
      ? client.fetchNodeBackgroundBlob("landscape", false).catch((err) => {
          console.warn("[nodeBackgroundSync] 拉取节点横屏壁纸失败:", err);
          return null;
        })
      : Promise.resolve(null),
    needPort
      ? client.fetchNodeBackgroundBlob("portrait", false).catch((err) => {
          console.warn("[nodeBackgroundSync] 拉取节点竖屏壁纸失败:", err);
          return null;
        })
      : Promise.resolve(null),
  ]);

  if (!guard.isFresh()) return;

  const cur = get();
  const prevLandUrl = cur.nodeBgLandscapeUrl;
  const prevPortUrl = cur.nodeBgPortraitUrl;

  let nextLandUrl = prevLandUrl;
  let nextLandVer = cur.nodeBgLandscapeVer;
  if (!dto.hasLandscape || !dto.landscapeVersion) {
    nextLandUrl = "";
    nextLandVer = "";
  } else if (landBlob) {
    nextLandUrl = URL.createObjectURL(landBlob);
    nextLandVer = dto.landscapeVersion;
  }

  let nextPortUrl = prevPortUrl;
  let nextPortVer = cur.nodeBgPortraitVer;
  if (!dto.hasPortrait || !dto.portraitVersion) {
    nextPortUrl = "";
    nextPortVer = "";
  } else if (portBlob) {
    nextPortUrl = URL.createObjectURL(portBlob);
    nextPortVer = dto.portraitVersion;
  }

  set({
    nodeBg: dto,
    nodeBgLandscapeUrl: nextLandUrl,
    nodeBgLandscapeVer: nextLandVer,
    nodeBgPortraitUrl: nextPortUrl,
    nodeBgPortraitVer: nextPortVer,
    nodeBgSyncing: false,
  } as Partial<S>);
  onCommitted();

  if (prevLandUrl && prevLandUrl !== nextLandUrl) {
    revokeBlobUrl(prevLandUrl);
  }
  if (prevPortUrl && prevPortUrl !== nextPortUrl) {
    revokeBlobUrl(prevPortUrl);
  }
}

export function detectViewportSlot(): NodeBackgroundSlot {
  if (typeof window === "undefined") return "landscape";
  return window.innerHeight > window.innerWidth ? "portrait" : "landscape";
}
