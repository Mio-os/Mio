/**
 * 受保护的 localStorage 读写工具：
 * 在隐私浏览、WebView 禁用存储或配额满（SecurityError / QuotaExceededError）时，
 * 记录轻量告警并优雅降级为内存态，绝不中断连接流程、布局拖拽或外观切换。
 */

let storageWarningLogged = false;

function warnStorageOnce(op: string, key: string, err: unknown): void {
  if (storageWarningLogged) return;
  storageWarningLogged = true;
  if (typeof console !== "undefined" && typeof console.warn === "function") {
    const msg = err instanceof Error ? err.message : String(err);
    console.warn(`[safeStorage] localStorage.${op}(${key}) 失败，已降级为内存态：${msg}`);
  }
}

export function safeStorageGet(key: string): string | null {
  try {
    return localStorage.getItem(key);
  } catch (err) {
    warnStorageOnce("getItem", key, err);
    return null;
  }
}

export function safeStorageSet(key: string, value: string): boolean {
  try {
    localStorage.setItem(key, value);
    return true;
  } catch (err) {
    warnStorageOnce("setItem", key, err);
    return false;
  }
}

export function safeStorageRemove(key: string): boolean {
  try {
    localStorage.removeItem(key);
    return true;
  } catch (err) {
    warnStorageOnce("removeItem", key, err);
    return false;
  }
}

export function safeStorageKeysWithPrefix(prefix: string): string[] {
  try {
    const matched: string[] = [];
    for (let i = 0; i < localStorage.length; i += 1) {
      const key = localStorage.key(i);
      if (typeof key === "string" && key.startsWith(prefix)) {
        matched.push(key);
      }
    }
    return matched;
  } catch (err) {
    warnStorageOnce("key", prefix, err);
    return [];
  }
}
