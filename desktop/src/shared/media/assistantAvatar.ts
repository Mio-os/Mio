import { useEffect, useMemo, useState } from "react";
import type { MioBackendClient } from "@/api/mioClient";

const DIRECT_URL_RE = /^(https?:\/\/|data:image\/|blob:|\/)/i;

/** 节点隔离的角色头像 ObjectURL 缓存（key = `${nodeId}::${assistantId}::${avatar}`）。 */
const avatarUrlCache = new Map<string, string>();
const inflightAvatar = new Map<string, Promise<string | null>>();

export function isDirectAvatarUrl(raw?: string | null): boolean {
  if (!raw) return false;
  return DIRECT_URL_RE.test(raw.trim());
}

export function purgeAssistantAvatarCache(nodeId?: string) {
  for (const [key, url] of avatarUrlCache.entries()) {
    if (!nodeId || key.startsWith(`${nodeId}::`)) {
      URL.revokeObjectURL(url);
      avatarUrlCache.delete(key);
    }
  }
}

export function invalidateAssistantAvatar(nodeId: string, assistantId: string) {
  const prefix = `${nodeId}::${assistantId}::`;
  for (const [key, url] of avatarUrlCache.entries()) {
    if (key.startsWith(prefix)) {
      URL.revokeObjectURL(url);
      avatarUrlCache.delete(key);
    }
  }
}

async function resolveAvatarUrl(
  client: MioBackendClient,
  nodeId: string,
  assistantId: string,
  avatar: string,
): Promise<string | null> {
  const trimmed = avatar.trim();
  if (!trimmed) return null;
  if (isDirectAvatarUrl(trimmed)) return trimmed;

  const cacheKey = `${nodeId}::${assistantId}::${trimmed}`;
  const cached = avatarUrlCache.get(cacheKey);
  if (cached) return cached;

  const existing = inflightAvatar.get(cacheKey);
  if (existing) return existing;

  const task = client
    .fetchAssistantAvatarBlob(assistantId)
    .then((blob) => {
      if (!blob || blob.size === 0) return null;
      const objUrl = URL.createObjectURL(blob);
      avatarUrlCache.set(cacheKey, objUrl);
      return objUrl;
    })
    .catch(() => null)
    .finally(() => {
      inflightAvatar.delete(cacheKey);
    });

  inflightAvatar.set(cacheKey, task);
  return task;
}

export interface AvatarRefItem {
  id: string;
  avatar?: string | null;
}

/**
 * 批量解析角色卡头像（直接 URL 零开销透传；服务端相对路径走节点隔离缓存经 `fetchAssistantAvatarBlob` 拉取）。
 * 同时供设置「角色卡」列表与主页「用量分布」排行共用，杜绝头像退回首字。
 */
export function useAssistantAvatarMap(
  client: MioBackendClient | null,
  nodeId: string,
  items: readonly AvatarRefItem[],
): Record<string, string> {
  const signature = useMemo(
    () => items.map((i) => `${i.id}:${i.avatar ?? ""}`).join("|"),
    [items],
  );

  const [resolved, setResolved] = useState<Record<string, string>>({});

  useEffect(() => {
    const immediate: Record<string, string> = {};
    const pending: Array<{ id: string; avatar: string }> = [];

    for (const item of items) {
      const av = item.avatar?.trim() ?? "";
      if (!av) continue;
      if (isDirectAvatarUrl(av)) {
        immediate[item.id] = av;
      } else {
        const key = `${nodeId}::${item.id}::${av}`;
        const hit = avatarUrlCache.get(key);
        if (hit) {
          immediate[item.id] = hit;
        } else if (client) {
          pending.push({ id: item.id, avatar: av });
        }
      }
    }

    setResolved(immediate);
    if (!client || pending.length === 0) return;

    let cancelled = false;
    void Promise.all(
      pending.map(async ({ id, avatar }) => {
        const url = await resolveAvatarUrl(client, nodeId, id, avatar);
        return url ? ([id, url] as const) : null;
      }),
    ).then((pairs) => {
      if (cancelled) return;
      const next: Record<string, string> = { ...immediate };
      for (const pair of pairs) {
        if (pair) next[pair[0]] = pair[1];
      }
      setResolved(next);
    });

    return () => {
      cancelled = true;
    };
  }, [client, nodeId, signature]);

  return resolved;
}
