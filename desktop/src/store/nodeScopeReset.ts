/**
 * 全站节点作用域重置中枢与按 nodeId 物理隔离的本地视图态存储：
 * 任何切节点、断开、停内核、删节点都会统一广播给所有节点作用域 Store 与缓存句柄，杜绝跨节点串味。
 */
import { safeStorageGet, safeStorageRemove, safeStorageSet } from "./safeStorage";

export interface NodeScopeResetOptions {
  /** 是否同步从磁盘水合目标节点的 SWR 页面快照（仅在进入连接中/已连接态时置 true；断开或切节点未连时置 false 防残留旧用量）。 */
  hydratePageCache?: boolean;
}

type NodeScopeResetHandler = (nextNodeId: string, options?: NodeScopeResetOptions) => void;

const resetHandlers = new Set<NodeScopeResetHandler>();

export function registerNodeScopeReset(handler: NodeScopeResetHandler): () => void {
  resetHandlers.add(handler);
  return () => {
    resetHandlers.delete(handler);
  };
}

export function notifyNodeScopeReset(nextNodeId: string, options?: NodeScopeResetOptions): void {
  for (const handler of resetHandlers) {
    try {
      handler(nextNodeId, options);
    } catch {
      // 单个 Store 重置异常不得阻断其余 Store 清理
    }
  }
}

const LAST_WS_PREFIX = "mio.desktop.lastWorkspaceId.v2:";
const USER_PROFILE_PREFIX = "mio.desktop.user.profile.v2:";
const PET_BINDING_PREFIX = "mio.desktop.petBinding.v1:";

export interface NodePetBinding {
  bindKind: "active" | "session" | "assistant";
  bindId: string;
}

export function readNodePetBinding(nodeId: string): NodePetBinding | null {
  if (!nodeId) return null;
  try {
    const raw = safeStorageGet(`${PET_BINDING_PREFIX}${nodeId}`);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<NodePetBinding>;
    if (
      parsed.bindKind === "active" ||
      parsed.bindKind === "session" ||
      parsed.bindKind === "assistant"
    ) {
      return { bindKind: parsed.bindKind, bindId: typeof parsed.bindId === "string" ? parsed.bindId : "" };
    }
    return null;
  } catch {
    return null;
  }
}

export function writeNodePetBinding(nodeId: string, binding: NodePetBinding): void {
  if (!nodeId) return;
  safeStorageSet(`${PET_BINDING_PREFIX}${nodeId}`, JSON.stringify(binding));
}

export function readNodeLastWorkspaceId(nodeId: string): string | null {
  if (!nodeId) return null;
  return safeStorageGet(`${LAST_WS_PREFIX}${nodeId}`);
}

export function writeNodeLastWorkspaceId(nodeId: string, workspaceId: string | null): void {
  if (!nodeId) return;
  if (workspaceId) safeStorageSet(`${LAST_WS_PREFIX}${nodeId}`, workspaceId);
  else safeStorageRemove(`${LAST_WS_PREFIX}${nodeId}`);
}

export function readNodeUserProfileRaw(nodeId: string): string | null {
  if (!nodeId) return null;
  return safeStorageGet(`${USER_PROFILE_PREFIX}${nodeId}`);
}

export function writeNodeUserProfileRaw(nodeId: string, raw: string | null): void {
  if (!nodeId) return;
  if (raw) safeStorageSet(`${USER_PROFILE_PREFIX}${nodeId}`, raw);
  else safeStorageRemove(`${USER_PROFILE_PREFIX}${nodeId}`);
}

export function purgeNodeLocalViewState(nodeId: string): void {
  if (!nodeId) return;
  safeStorageRemove(`${LAST_WS_PREFIX}${nodeId}`);
  safeStorageRemove(`${USER_PROFILE_PREFIX}${nodeId}`);
  safeStorageRemove(`${PET_BINDING_PREFIX}${nodeId}`);
}
