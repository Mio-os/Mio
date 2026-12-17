import { useEffect, useMemo, useState } from "react";
import type { RegexScript } from "@/api/configTypes";
import type { SessionConfig } from "@/api/types";
import { selectActiveDisplayRegexScripts } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

const EMPTY_SCRIPTS: readonly RegexScript[] = [];

interface UseDisplayRegexScriptsArgs {
  effectiveConfig: SessionConfig;
  assistantId: string | null;
}

/**
 * 聊天页纯显示正则脚本实时缓存钩子（1:1 对齐安卓 `ChatDisplayScripts.kt`）：
 * - 按 `activeNodeId` 严格隔离，切节点瞬间清空旧节点脚本；
 * - 订阅服务端 SSE `regex` / `config` / `assistants` 失效域，在设置页编辑或启停后切回聊天立即生效；
 * - 仅返回当前会话（全局默认 + 会话覆盖 + 当前助手私有）经筛选并按 `(sortOrder, id)` 排序后的生效列表。
 */
export function useDisplayRegexScripts({
  effectiveConfig,
  assistantId,
}: UseDisplayRegexScriptsArgs): readonly RegexScript[] {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const regexRev = useScopeRevision("regex", "config", "assistants");

  const [fetched, setFetched] = useState<{ nodeId: string; scripts: RegexScript[] }>({
    nodeId: activeNodeId,
    scripts: [],
  });

  const regexEnabled = effectiveConfig.regexEnabled ?? true;
  const regexGroupIds = effectiveConfig.regexGroupIds;
  const normalizedAssistantId = assistantId?.trim() || null;

  useEffect(() => {
    if (!client || typeof client.listRegexScripts !== "function") {
      setFetched({ nodeId: activeNodeId, scripts: [] });
      return;
    }
    let cancelled = false;
    const tasks: Promise<RegexScript[]>[] = [
      client.listRegexScripts().catch(() => [] as RegexScript[]),
    ];
    if (normalizedAssistantId) {
      tasks.push(
        client
          .listRegexScripts({ assistantId: normalizedAssistantId })
          .catch(() => [] as RegexScript[]),
      );
    }
    Promise.all(tasks)
      .then((chunks) => {
        if (cancelled) return;
        const merged: RegexScript[] = [];
        const seen = new Set<string>();
        for (const list of chunks) {
          for (const item of list) {
            if (!item || seen.has(item.id)) continue;
            seen.add(item.id);
            merged.push(item);
          }
        }
        setFetched({ nodeId: activeNodeId, scripts: merged });
      })
      .catch(() => {
        if (!cancelled) {
          setFetched({ nodeId: activeNodeId, scripts: [] });
        }
      });

    return () => {
      cancelled = true;
    };
  }, [client, activeNodeId, normalizedAssistantId, regexRev]);

  const nodeScripts = fetched.nodeId === activeNodeId ? fetched.scripts : EMPTY_SCRIPTS;

  return useMemo(() => {
    if (!regexEnabled || nodeScripts.length === 0) return EMPTY_SCRIPTS;
    const active = selectActiveDisplayRegexScripts(nodeScripts, {
      regexEnabled,
      regexGroupIds,
      assistantId: normalizedAssistantId,
    });
    return active.length > 0 ? active : EMPTY_SCRIPTS;
  }, [nodeScripts, regexEnabled, regexGroupIds, normalizedAssistantId]);
}
