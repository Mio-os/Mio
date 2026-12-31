import {
  getNativeBootstrapContext,
  markNativeBootstrapComplete,
  markNativeBootstrapHealthy,
} from "@/api/bootstrapBridge";
import { BRAND_SPRITE_FINGERPRINT, runGpuCompositorWarmup } from "@/designsystem";
import { purgeAllSwrSnapshots } from "./pageCacheStore";
import { safeStorageGet, safeStorageSet } from "./safeStorage";

export const BOOTSTRAP_SCHEMA_VERSION = 1;
export const STORAGE_BOOTSTRAP_STAMP_KEY = "mio.desktop.bootstrapStamp.v1";
export const STABILITY_WINDOW_MS = 10_000;
const DEFAULT_WARMUP_TIMEOUT_MS = 600;

export interface LocalBootstrapStamp {
  schemaVersion: number;
  appVersion: string;
  assetFingerprint: string;
  runtimeFingerprint: string;
  completedAtMs: number;
}

export interface ColdBootstrapOptions {
  isPetOverlay?: boolean;
  runWarmup?: (opts?: { timeoutMs?: number }) => Promise<{ timedOut: boolean } | void>;
  timeoutMs?: number;
}

export interface ColdBootstrapResult {
  ran: boolean;
  reason: string | null;
  timedOut: boolean;
}

function isPetOverlayWindow(): boolean {
  if (typeof window === "undefined") return false;
  return new URLSearchParams(window.location.search).get("window") === "pet_overlay";
}

function getFrontendAppVersion(): string {
  return typeof __MIO_APP_VERSION__ === "string" && __MIO_APP_VERSION__.trim()
    ? __MIO_APP_VERSION__.trim()
    : "0.1.0";
}

function getRuntimeFingerprint(): string {
  if (typeof navigator !== "undefined" && typeof navigator.userAgent === "string") {
    return navigator.userAgent;
  }
  return "unknown";
}

function readLocalBootstrapStamp(): {
  stamp: Partial<LocalBootstrapStamp> | null;
  corrupt: boolean;
} {
  const raw = safeStorageGet(STORAGE_BOOTSTRAP_STAMP_KEY);
  if (!raw) return { stamp: null, corrupt: false };
  try {
    const parsed: unknown = JSON.parse(raw);
    if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
      return { stamp: parsed as Partial<LocalBootstrapStamp>, corrupt: false };
    }
    return { stamp: null, corrupt: true };
  } catch (err) {
    console.warn("[coldStartBootstrap] 解析本地引导印记失败，将触发重新预热:", err);
    return { stamp: null, corrupt: true };
  }
}

async function runWarmupWithHardCap(
  warmupFn: (opts?: { timeoutMs?: number }) => Promise<{ timedOut: boolean } | void>,
  timeoutMs: number,
): Promise<boolean> {
  let timer: ReturnType<typeof setTimeout> | null = null;
  try {
    const timeoutPromise = new Promise<{ timedOut: boolean }>((resolve) => {
      timer = setTimeout(() => {
        resolve({ timedOut: true });
      }, timeoutMs);
    });
    const warmupPromise = Promise.resolve()
      .then(() => warmupFn({ timeoutMs }))
      .then((res) => ({ timedOut: Boolean(res && res.timedOut) }))
      .catch((err) => {
        console.warn("[coldStartBootstrap] GPU 合成预热异常，已跳过:", err);
        return { timedOut: false };
      });
    const outcome = await Promise.race([warmupPromise, timeoutPromise]);
    return outcome.timedOut;
  } finally {
    if (timer !== null) {
      clearTimeout(timer);
    }
  }
}

/**
 * 桌面/Web 冷启动引导协调器：
 * - `pet_overlay` 悬浮窗直接 0ms 跳过，零存储读写与 IPC；
 * - 比对 `schemaVersion`、版本/构建哈希、品牌雪碧图指纹、运行时 UA 与原生冷启动信号；
 * - 若本地印记存在且 `schemaVersion` 变化，仅清理 `mio.desktop.swr.*` 衍生快照，严守 Tier-1 用户数据；
 * - 热启动全部命中时 0ms 直接放行；冷启动以 600ms 硬超时保护执行 GPU 合成预热并回写双端印记。
 */
export async function runColdStartBootstrap(
  options?: ColdBootstrapOptions,
): Promise<ColdBootstrapResult> {
  const petOverlay = options?.isPetOverlay ?? isPetOverlayWindow();
  if (petOverlay) {
    return { ran: false, reason: "pet_overlay", timedOut: false };
  }

  // 必须在任何 await（含原生 IPC）之前同步完成本地印记读取与 schema 变更/损坏时的 SWR 清理，
  // 防止紧随其后的 `usePageCacheStore.getState().switchNode()` 先读入旧版或不可信快照。
  const { stamp: stored, corrupt } = readLocalBootstrapStamp();
  if (corrupt || (stored && stored.schemaVersion !== BOOTSTRAP_SCHEMA_VERSION)) {
    purgeAllSwrSnapshots();
  }

  const nativeCtx = await getNativeBootstrapContext();

  const frontendVersion = getFrontendAppVersion();
  const nativeVersion = nativeCtx?.appVersion?.trim();
  const versionPart =
    nativeVersion && nativeVersion !== frontendVersion
      ? `${frontendVersion}/${nativeVersion}`
      : frontendVersion;
  const currentAppVersion = nativeCtx?.buildHash
    ? `${versionPart}+${nativeCtx.buildHash}`
    : versionPart;
  const currentAssetFingerprint = BRAND_SPRITE_FINGERPRINT;
  const currentRuntimeFingerprint = getRuntimeFingerprint();

  let coldReason: string | null = null;
  if (nativeCtx?.nativeColdReason) {
    coldReason = nativeCtx.nativeColdReason;
  } else if (corrupt) {
    coldReason = "corrupt_stamp";
  } else if (!stored) {
    coldReason = "first_install";
  } else if (stored.schemaVersion !== BOOTSTRAP_SCHEMA_VERSION) {
    coldReason = "schema_changed";
  } else if (stored.appVersion !== currentAppVersion) {
    coldReason = "version_changed";
  } else if (stored.assetFingerprint !== currentAssetFingerprint) {
    coldReason = "asset_changed";
  } else if (stored.runtimeFingerprint !== currentRuntimeFingerprint) {
    coldReason = "runtime_changed";
  }

  if (!coldReason) {
    return { ran: false, reason: null, timedOut: false };
  }

  const rawTimeout = options?.timeoutMs ?? DEFAULT_WARMUP_TIMEOUT_MS;
  const timeoutMs = Number.isFinite(rawTimeout) && rawTimeout >= 0
    ? rawTimeout
    : DEFAULT_WARMUP_TIMEOUT_MS;
  const warmupFn = options?.runWarmup ?? runGpuCompositorWarmup;
  const timedOut = await runWarmupWithHardCap(warmupFn, timeoutMs);

  // 若预热因窗口最小化/遮挡暂停 rAF 或主线程卡顿而超时中止，绝不永久盖章完成，留待下次可见启动重试。
  if (timedOut) {
    return { ran: true, reason: coldReason, timedOut: true };
  }

  const nextStamp: LocalBootstrapStamp = {
    schemaVersion: BOOTSTRAP_SCHEMA_VERSION,
    appVersion: currentAppVersion,
    assetFingerprint: currentAssetFingerprint,
    runtimeFingerprint: currentRuntimeFingerprint,
    completedAtMs: Date.now(),
  };
  safeStorageSet(STORAGE_BOOTSTRAP_STAMP_KEY, JSON.stringify(nextStamp));

  await markNativeBootstrapComplete({
    assetFingerprint: currentAssetFingerprint,
    runtimeFingerprint: currentRuntimeFingerprint,
    schemaVersion: BOOTSTRAP_SCHEMA_VERSION,
  });

  return { ran: true, reason: coldReason, timedOut };
}

/**
 * 启动 10 秒稳定看门狗：主窗口存活满 `STABILITY_WINDOW_MS` 后通知原生层标记健康，
 * 避免偶发早崩循环误判或持续累加早崩计数。
 */
export function startStabilityWatchdog(): () => void {
  if (typeof window === "undefined" || isPetOverlayWindow()) {
    return () => {};
  }
  const timer = window.setTimeout(() => {
    void markNativeBootstrapHealthy();
  }, STABILITY_WINDOW_MS);
  return () => {
    window.clearTimeout(timer);
  };
}
