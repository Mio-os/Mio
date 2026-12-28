import { subscribeStylePackRegistry, unregisterStylePack } from "./stylePackRegistry";

/**
 * 开发态 UI 风格包试金石异步桥接器（生产构建 0 字节物理裁剪守门）：
 * - 严禁静态导入试金石子目录，严禁硬编码任何具体试金石包名；
 * - 通过编译期常量 `__MIO_DEV_STYLE_PACKS__` 守卫动态加载，在 `vite build` 中被死代码消除，
 *   并与 `mioStripDevStylePacksPlugin` 形成双重保险，确保生产产物严格 0 字节残留。
 */

type DevStylePacksListener = () => void;

const listeners = new Set<DevStylePacksListener>();
const registeredPackIds = new Set<string>();
let enabledState = false;
let toggleEpoch = 0;

function notifyListeners(): void {
  for (const listener of listeners) {
    try {
      listener();
    } catch {
      // 单个监听方异常不得阻断其余调试面板状态同步
    }
  }
}

if (__MIO_DEV_STYLE_PACKS__) {
  subscribeStylePackRegistry((event) => {
    if (event.type !== "unregister") return;
    if (!registeredPackIds.delete(event.id)) return;
    if (registeredPackIds.size === 0 && enabledState) {
      enabledState = false;
      notifyListeners();
    }
  });
}

/** 当前运行环境是否具备开发态风格包试金石能力（`vite build` 恒为 `false`）。 */
export function isDevStylePacksAvailable(): boolean {
  if (!__MIO_DEV_STYLE_PACKS__) return false;
  return true;
}

/** 同步快照：当前是否已注册开发态风格包试金石（供 `useSyncExternalStore` 消费）。 */
export function areDevStylePacksEnabled(): boolean {
  return enabledState;
}

/** 订阅开发态风格包试金石开关状态变化。 */
export function subscribeDevStylePacks(listener: DevStylePacksListener): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** 可测核心：在给定可用性标志下执行注册/卸载，不可用态（Release）恒短路返回 `false` 且绝不触发模块加载。 */
export async function applyDevStylePacksEnabled(
  enabled: boolean,
  available: boolean,
  loadModule: () => Promise<{ registerDevStylePacks(): readonly string[] }>,
): Promise<boolean> {
  if (!available) return false;

  toggleEpoch += 1;
  const currentEpoch = toggleEpoch;

  if (!enabled) {
    const ids = Array.from(registeredPackIds);
    registeredPackIds.clear();
    for (const id of ids) {
      unregisterStylePack(id);
    }
    if (enabledState) {
      enabledState = false;
      notifyListeners();
    }
    return false;
  }

  const mod = await loadModule();
  if (currentEpoch !== toggleEpoch) {
    return enabledState;
  }

  const ids = mod.registerDevStylePacks();
  registeredPackIds.clear();
  for (const id of ids) {
    registeredPackIds.add(id);
  }
  const nextEnabled = registeredPackIds.size > 0;
  if (nextEnabled !== enabledState) {
    enabledState = nextEnabled;
    notifyListeners();
  }
  return enabledState;
}

/** 动态注册或卸载开发态风格包试金石（生产构建经顶层 `__MIO_DEV_STYLE_PACKS__` 常量折叠恒返回 `false`）。 */
export function setDevStylePacksEnabled(enabled: boolean): Promise<boolean> {
  if (!__MIO_DEV_STYLE_PACKS__) return Promise.resolve(false);
  return applyDevStylePacksEnabled(enabled, true, () => import("./packs/dev"));
}
