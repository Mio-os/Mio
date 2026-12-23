import { useEffect, useSyncExternalStore } from "react";
import type { MioBackendClient } from "@/api/mioClient";

/**
 * 节点隔离的用户头像 ObjectURL 共享缓存（key = `${nodeId}::${version}`）：
 * - 侧边栏与聊天时间线共用单份缓存与并发去重，杜绝重复拉取 `/user-profile/avatar`；
 * - 通过 `useSyncExternalStore` 订阅缓存变更，杜绝 StrictMode/并发挂载卡空态或残留已撤销 `blob:` URL；
 * - 上传头像后可直接 `seedUserAvatarCache` 零延迟回显，无需回源重下；
 * - 按 `nodeId` 隔离 epoch 并以 `activeKeyRefs` 引用计数守护在挂消费者与 `nodeLatestKey` 最新上传版本，
 *   既避免其他节点清理或旧缓存抽屉挂载误杀活跃拉取，也防止乱序迟到旧版本驱逐当前头像。
 */
const userAvatarCache = new Map<string, string>();
const inflightUserAvatar = new Map<string, Promise<string | null>>();
const cacheListeners = new Set<() => void>();
const activeKeyRefs = new Map<string, number>();
let globalAvatarEpoch = 0;
const nodeAvatarEpochs = new Map<string, number>();
const nodeLatestKey = new Map<string, string>();

function normalizeScopeNode(nodeId: string): string {
  return nodeId.trim() || "default";
}

function makeKey(nodeId: string, version: string): string {
  return `${normalizeScopeNode(nodeId)}::${version.trim() || "current"}`;
}

function notifyAvatarCacheListeners() {
  for (const listener of cacheListeners) {
    listener();
  }
}

function subscribeUserAvatarCache(listener: () => void): () => void {
  cacheListeners.add(listener);
  return () => {
    cacheListeners.delete(listener);
  };
}

function pruneOldNodeEntries(nodeId: string, keepKey: string) {
  const scopeNode = normalizeScopeNode(nodeId);
  const prefix = `${scopeNode}::`;
  const latestKey = nodeLatestKey.get(scopeNode);
  const stale: Array<[string, string]> = [];
  for (const [k, url] of userAvatarCache.entries()) {
    if (
      k.startsWith(prefix) &&
      k !== keepKey &&
      k !== latestKey &&
      (activeKeyRefs.get(k) ?? 0) === 0
    ) {
      stale.push([k, url]);
    }
  }
  // 保留最近 1 个未被引用的旧版本供退场组件平滑过渡，超过 1 个即刻释放避免内存累积
  while (stale.length > 1) {
    const oldest = stale.shift();
    if (!oldest) break;
    userAvatarCache.delete(oldest[0]);
    if (oldest[1].startsWith("blob:")) {
      URL.revokeObjectURL(oldest[1]);
    }
  }
}

export function seedUserAvatarCache(nodeId: string, version: string, blob: Blob): string {
  const scopeNode = normalizeScopeNode(nodeId);
  const key = makeKey(nodeId, version);
  nodeLatestKey.set(scopeNode, key);
  inflightUserAvatar.delete(key);
  const existing = userAvatarCache.get(key);
  const objUrl = URL.createObjectURL(blob);
  userAvatarCache.delete(key);
  userAvatarCache.set(key, objUrl);
  if (existing && existing !== objUrl && existing.startsWith("blob:")) {
    URL.revokeObjectURL(existing);
  }
  pruneOldNodeEntries(nodeId, key);
  notifyAvatarCacheListeners();
  return objUrl;
}

export function purgeUserAvatarCache(nodeId?: string) {
  const cleanNode = nodeId?.trim() ?? "";
  const prefix = cleanNode ? `${cleanNode}::` : null;
  if (!prefix) {
    globalAvatarEpoch += 1;
    nodeAvatarEpochs.clear();
    nodeLatestKey.clear();
  } else {
    nodeAvatarEpochs.set(cleanNode, (nodeAvatarEpochs.get(cleanNode) ?? 0) + 1);
    nodeLatestKey.delete(cleanNode);
  }
  let changed = false;
  for (const [key, url] of userAvatarCache.entries()) {
    if (!prefix || key.startsWith(prefix)) {
      if (url.startsWith("blob:")) {
        URL.revokeObjectURL(url);
      }
      userAvatarCache.delete(key);
      changed = true;
    }
  }
  if (!prefix) {
    inflightUserAvatar.clear();
  } else {
    for (const key of inflightUserAvatar.keys()) {
      if (key.startsWith(prefix)) inflightUserAvatar.delete(key);
    }
  }
  if (changed) {
    notifyAvatarCacheListeners();
  }
}

async function resolveUserAvatar(
  client: MioBackendClient,
  nodeId: string,
  version: string,
): Promise<string | null> {
  const scopeNode = normalizeScopeNode(nodeId);
  const key = makeKey(nodeId, version);
  const cached = userAvatarCache.get(key);
  if (cached) return cached;
  const pending = inflightUserAvatar.get(key);
  if (pending) return pending;

  const reqGlobalEpoch = globalAvatarEpoch;
  const reqNodeEpoch = nodeAvatarEpochs.get(scopeNode) ?? 0;
  const task = client
    .fetchUserAvatarBlob(version || undefined)
    .then((blob) => {
      if (
        !blob ||
        blob.size === 0 ||
        reqGlobalEpoch !== globalAvatarEpoch ||
        (nodeAvatarEpochs.get(scopeNode) ?? 0) !== reqNodeEpoch ||
        (activeKeyRefs.get(key) ?? 0) === 0
      ) {
        return null;
      }
      // 若期间已由上传逻辑 seedUserAvatarCache 注入同版本本地 Blob，直接复用避免重复分配与 ObjectURL 泄漏
      const existing = userAvatarCache.get(key);
      if (existing) return existing;
      const objUrl = URL.createObjectURL(blob);
      userAvatarCache.delete(key);
      userAvatarCache.set(key, objUrl);
      pruneOldNodeEntries(nodeId, key);
      notifyAvatarCacheListeners();
      return objUrl;
    })
    .catch(() => null)
    .finally(() => {
      if (inflightUserAvatar.get(key) === task) {
        inflightUserAvatar.delete(key);
      }
    });

  inflightUserAvatar.set(key, task);
  return task;
}

export function useUserAvatarUrl(
  client: MioBackendClient | null,
  nodeId: string,
  hasAvatar: boolean,
  avatarVersion: string,
): string | null {
  const cacheKey = client && hasAvatar ? makeKey(nodeId, avatarVersion) : null;
  const url = useSyncExternalStore(
    subscribeUserAvatarCache,
    () => (cacheKey ? (userAvatarCache.get(cacheKey) ?? null) : null),
    () => null,
  );

  useEffect(() => {
    if (!client || !hasAvatar || !cacheKey) return;
    activeKeyRefs.set(cacheKey, (activeKeyRefs.get(cacheKey) ?? 0) + 1);
    if (!userAvatarCache.has(cacheKey)) {
      void resolveUserAvatar(client, nodeId, avatarVersion);
    }
    return () => {
      const next = (activeKeyRefs.get(cacheKey) ?? 0) - 1;
      if (next <= 0) {
        activeKeyRefs.delete(cacheKey);
      } else {
        activeKeyRefs.set(cacheKey, next);
      }
    };
  }, [client, nodeId, hasAvatar, avatarVersion, cacheKey]);

  return url;
}
