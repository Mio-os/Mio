/**
 * 全站节点作用域重置中枢与按 nodeId 物理隔离的本地视图态存储：
 * 任何切节点、断开、停内核、删节点都会统一广播给所有节点作用域 Store 与缓存句柄，杜绝跨节点串味。
 */
type NodeScopeResetHandler = (nextNodeId: string) => void;

const resetHandlers = new Set<NodeScopeResetHandler>();

export function registerNodeScopeReset(handler: NodeScopeResetHandler): () => void {
  resetHandlers.add(handler);
  return () => {
    resetHandlers.delete(handler);
  };
}

export function notifyNodeScopeReset(nextNodeId: string): void {
  for (const handler of resetHandlers) {
    try {
      handler(nextNodeId);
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
    const raw = localStorage.getItem(`${PET_BINDING_PREFIX}${nodeId}`);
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
  try {
    localStorage.setItem(`${PET_BINDING_PREFIX}${nodeId}`, JSON.stringify(binding));
  } catch {
    // ignore storage errors
  }
}

export function readNodeLastWorkspaceId(nodeId: string): string | null {
  if (!nodeId) return null;
  try {
    return localStorage.getItem(`${LAST_WS_PREFIX}${nodeId}`);
  } catch {
    return null;
  }
}

export function writeNodeLastWorkspaceId(nodeId: string, workspaceId: string | null): void {
  if (!nodeId) return;
  try {
    if (workspaceId) localStorage.setItem(`${LAST_WS_PREFIX}${nodeId}`, workspaceId);
    else localStorage.removeItem(`${LAST_WS_PREFIX}${nodeId}`);
  } catch {
    // ignore storage errors
  }
}

export function readNodeUserProfileRaw(nodeId: string): string | null {
  if (!nodeId) return null;
  try {
    return localStorage.getItem(`${USER_PROFILE_PREFIX}${nodeId}`);
  } catch {
    return null;
  }
}

export function writeNodeUserProfileRaw(nodeId: string, raw: string | null): void {
  if (!nodeId) return;
  try {
    if (raw) localStorage.setItem(`${USER_PROFILE_PREFIX}${nodeId}`, raw);
    else localStorage.removeItem(`${USER_PROFILE_PREFIX}${nodeId}`);
  } catch {
    // ignore storage errors
  }
}

export function purgeNodeLocalViewState(nodeId: string): void {
  if (!nodeId) return;
  try {
    localStorage.removeItem(`${LAST_WS_PREFIX}${nodeId}`);
    localStorage.removeItem(`${USER_PROFILE_PREFIX}${nodeId}`);
    localStorage.removeItem(`${PET_BINDING_PREFIX}${nodeId}`);
  } catch {
    // ignore storage errors
  }
}
