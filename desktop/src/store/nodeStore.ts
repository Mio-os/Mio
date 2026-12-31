import { create } from "zustand";
import { syncAutoStartLocalSidecar } from "@/api/bootstrapBridge";
import { getShellCapabilities } from "@/api/capabilities";
import {
  LOCAL_SIDECAR_NODE_ID,
  startLocalSidecar,
  stopLocalSidecar,
  type SidecarSessionInfo,
} from "@/api/localSidecar";
import { HttpMioClient, type MioBackendClient } from "@/api/mioClient";
import type { SavedNodeProfile, ServerInfoResponse } from "@/api/types";
import { isBrowserWebRuntime, isSameOriginBaseUrl } from "@/api/webAuth";
import {
  purgeAssistantAvatarCache,
  purgeUserAvatarCache,
  stopActiveSpeech,
} from "@/shared";
import { captureEpoch, type EpochToken } from "./epochGuard";
import {
  notifyNodeScopeReset,
  purgeNodeLocalViewState,
  registerNodeScopeReset,
} from "./nodeScopeReset";
import { purgeNodeSwrSnapshots } from "./pageCacheStore";
import { clearAllCachedNodeWallpapers, clearLocalWallpaperBlob } from "./wallpaperStorage";
import { safeStorageGet, safeStorageRemove, safeStorageSet } from "./safeStorage";
import { useWebAuthStore } from "./webAuthStore";

export { LOCAL_SIDECAR_NODE_ID };
export const WEB_ORIGIN_NODE_ID = "web-origin-node";

const STORAGE_NODES_KEY = "mio.desktop.nodes.v1";
const STORAGE_ACTIVE_KEY = "mio.desktop.activeNodeId.v1";
const STORAGE_AUTO_CONNECT_KEY = "mio.desktop.connectedBefore.v1";

export function hadPreviousNodeConnection(): boolean {
  return safeStorageGet(STORAGE_AUTO_CONNECT_KEY) === "1";
}

/** 判断目标节点在纯浏览器 Web 运行态下是否属于当前同源服务端（远端跨源节点不得改写当前源锁屏壁纸/头像）。 */
export function isSameOriginWebNode(nodeId: string): boolean {
  if (!isBrowserWebRuntime()) return false;
  const clean = nodeId.trim();
  if (!clean) return false;
  const st = useNodeStore.getState();
  if (st.client && st.connectedNodeId === clean && st.connectedBaseUrl !== null) {
    return isSameOriginBaseUrl(st.connectedBaseUrl);
  }
  const node = st.nodes.find((n) => n.id === clean);
  if (node) return isSameOriginBaseUrl(node.baseUrl);
  return clean === WEB_ORIGIN_NODE_ID;
}

function buildDefaultNode(): SavedNodeProfile {
  if (
    typeof window !== "undefined" &&
    !getShellCapabilities().isTauri &&
    /^https?:$/i.test(window.location.protocol) &&
    import.meta.env?.MODE !== "test"
  ) {
    return {
      id: WEB_ORIGIN_NODE_ID,
      name: "当前服务",
      baseUrl: window.location.origin,
      token: "",
    };
  }
  return {
    id: "local-default",
    name: "本机服务",
    baseUrl: "http://127.0.0.1:8765",
    token: "",
  };
}

const DEFAULT_NODE: SavedNodeProfile = buildDefaultNode();

function loadSavedNodes(): SavedNodeProfile[] {
  try {
    const raw = safeStorageGet(STORAGE_NODES_KEY);
    if (!raw) return [DEFAULT_NODE];
    const parsed = JSON.parse(raw) as SavedNodeProfile[];
    return Array.isArray(parsed) && parsed.length > 0 ? parsed : [DEFAULT_NODE];
  } catch {
    return [DEFAULT_NODE];
  }
}

function persistNodes(nodes: SavedNodeProfile[]) {
  safeStorageSet(STORAGE_NODES_KEY, JSON.stringify(nodes));
}

export type ConnectionStatus = "disconnected" | "connecting" | "connected" | "error";

interface NodeState {
  nodes: SavedNodeProfile[];
  activeNodeId: string;
  status: ConnectionStatus;
  error: string | null;
  serverInfo: ServerInfoResponse | null;
  lastHeartbeatMs: number | null;
  client: MioBackendClient | null;
  connectedNodeId: string | null;
  connectedBaseUrl: string | null;
  unsubscribeSse: (() => void) | null;
  sidecarInfo: SidecarSessionInfo | null;

  upsertNode: (profile: SavedNodeProfile) => void;
  ensureWebOriginNode: (displayName?: string) => string;
  removeNode: (id: string) => void;
  selectNode: (id: string) => void;
  setHeartbeat: (ms: number) => void;
  setError: (msg: string | null) => void;
  disconnect: () => void;
  connectActiveNode: (
    onConnected: (client: MioBackendClient) => Promise<void>,
    onEvent: Parameters<MioBackendClient["subscribeEvents"]>[0],
  ) => Promise<void>;
  connectLocalSidecar: (
    onConnected: (client: MioBackendClient) => Promise<void>,
    onEvent: Parameters<MioBackendClient["subscribeEvents"]>[0],
  ) => Promise<void>;
  stopLocalSidecar: () => Promise<void>;
}

export const useNodeStore = create<NodeState>((set, get) => {
  const initialNodes = loadSavedNodes();
  const savedActive = safeStorageGet(STORAGE_ACTIVE_KEY);
  const initialActive =
    savedActive === LOCAL_SIDECAR_NODE_ID
      ? LOCAL_SIDECAR_NODE_ID
      : initialNodes.some((n) => n.id === savedActive)
        ? savedActive!
        : initialNodes[0].id;

  let connectEpoch = 0;
  let connectingNodeId: string | null = null;
  const nextConnectGuard = (): EpochToken => {
    connectEpoch += 1;
    return captureEpoch(() => connectEpoch);
  };

  async function connectWithEndpoint(
    guard: EpochToken,
    nodeId: string,
    baseUrl: string,
    token: string,
    onConnected: (client: MioBackendClient) => Promise<void>,
    onEvent: Parameters<MioBackendClient["subscribeEvents"]>[0],
    extraPatch?: Partial<NodeState>,
  ) {
    const client = new HttpMioClient(baseUrl, token);
    let unsub: (() => void) | null = null;
    try {
      await client.health();
      if (!guard.isFresh()) return;
      const serverInfo = await client.info();
      if (!guard.isFresh()) return;
      get().unsubscribeSse?.();
      unsub = client.subscribeEvents(
        (env) => {
          guard.apply(() => {
            if (get().error) set({ error: null });
            onEvent(env);
          });
        },
        (err) => {
          guard.apply(() => set({ error: `事件流异常：${err.message}` }));
        },
      );
      connectingNodeId = null;
      set({
        client,
        connectedNodeId: nodeId,
        connectedBaseUrl: baseUrl,
        serverInfo,
        status: "connected",
        error: null,
        unsubscribeSse: unsub,
        ...extraPatch,
      });
      safeStorageSet(STORAGE_AUTO_CONNECT_KEY, "1");
      await onConnected(client);
      if (!guard.isFresh()) {
        unsub();
      }
    } catch (err) {
      unsub?.();
      guard.apply(() => {
        connectingNodeId = null;
        set({
          client: null,
          connectedNodeId: null,
          connectedBaseUrl: null,
          serverInfo: null,
          unsubscribeSse: null,
          status: "error",
          error: err instanceof Error ? err.message : String(err),
        });
      });
    }
  }

  return {
    nodes: initialNodes,
    activeNodeId: initialActive,
    status: "disconnected",
    error: null,
    serverInfo: null,
    lastHeartbeatMs: null,
    client: null,
    connectedNodeId: null,
    connectedBaseUrl: null,
    unsubscribeSse: null,
    sidecarInfo: null,

    upsertNode(profile) {
      const prev = get().nodes;
      const prevProfile = prev.find((n) => n.id === profile.id);
      const next = prevProfile
        ? prev.map((n) => (n.id === profile.id ? profile : n))
        : [...prev, profile];
      persistNodes(next);
      set({ nodes: next });
      // 若修改了当前活跃节点的 baseUrl，立即销毁绑定该节点的内存管理员令牌，防止向新主机泄露 X-Mio-Admin-Session
      if (
        prevProfile &&
        profile.id === get().activeNodeId &&
        prevProfile.baseUrl.trim().replace(/\/+$/, "") !== profile.baseUrl.trim().replace(/\/+$/, "")
      ) {
        useWebAuthStore.getState().setScopedAdminToken(profile.id, null);
      }
    },

    ensureWebOriginNode(displayName) {
      const origin =
        typeof window !== "undefined" && /^https?:$/i.test(window.location.protocol)
          ? window.location.origin
          : "http://127.0.0.1:8765";
      const profile: SavedNodeProfile = {
        id: WEB_ORIGIN_NODE_ID,
        name: displayName?.trim() || "当前服务",
        baseUrl: origin,
        token: "",
      };
      const prev = get().nodes;
      const exists = prev.some((n) => n.id === WEB_ORIGIN_NODE_ID);
      const next = exists
        ? prev.map((n) => (n.id === WEB_ORIGIN_NODE_ID ? profile : n))
        : [profile, ...prev];
      persistNodes(next);
      safeStorageSet(STORAGE_ACTIVE_KEY, WEB_ORIGIN_NODE_ID);
      void syncAutoStartLocalSidecar(false);
      set({ nodes: next, activeNodeId: WEB_ORIGIN_NODE_ID });
      return WEB_ORIGIN_NODE_ID;
    },

    removeNode(id) {
      const deletingActive = get().activeNodeId === id;
      const deletingLive =
        deletingActive || get().connectedNodeId === id || connectingNodeId === id;
      purgeNodeSwrSnapshots(id);
      purgeNodeLocalViewState(id);
      purgeAssistantAvatarCache(id);
      purgeUserAvatarCache(id);
      void clearLocalWallpaperBlob(id);
      void clearAllCachedNodeWallpapers(id);
      const prev = get().nodes.filter((n) => n.id !== id);
      const next = prev.length > 0 ? prev : [DEFAULT_NODE];
      persistNodes(next);
      const curActive = get().activeNodeId;
      const activeNodeId =
        !deletingActive && curActive === LOCAL_SIDECAR_NODE_ID
          ? LOCAL_SIDECAR_NODE_ID
          : next.some((n) => n.id === curActive)
            ? curActive
            : next[0].id;
      safeStorageSet(STORAGE_ACTIVE_KEY, activeNodeId);
      if (deletingLive) {
        connectEpoch += 1;
        connectingNodeId = null;
        get().unsubscribeSse?.();
        safeStorageRemove(STORAGE_AUTO_CONNECT_KEY);
        set({
          nodes: next,
          activeNodeId,
          status: "disconnected",
          error: null,
          serverInfo: null,
          lastHeartbeatMs: null,
          client: null,
          connectedNodeId: null,
          connectedBaseUrl: null,
          unsubscribeSse: null,
        });
        notifyNodeScopeReset(activeNodeId, { hydratePageCache: false });
      } else {
        set({ nodes: next, activeNodeId });
      }
    },

    selectNode(id) {
      safeStorageSet(STORAGE_ACTIVE_KEY, id);
      void syncAutoStartLocalSidecar(id === LOCAL_SIDECAR_NODE_ID);
      const cur = get();
      if (id === cur.activeNodeId) return;
      const hadLiveState =
        cur.status !== "disconnected" || cur.client !== null || cur.connectedNodeId !== null;
      if (hadLiveState) {
        connectEpoch += 1;
        connectingNodeId = null;
        cur.unsubscribeSse?.();
      }
      purgeAssistantAvatarCache();
      purgeUserAvatarCache();
      set({
        activeNodeId: id,
        status: "disconnected",
        error: null,
        serverInfo: null,
        lastHeartbeatMs: null,
        client: null,
        connectedNodeId: null,
        connectedBaseUrl: null,
        unsubscribeSse: null,
      });
      notifyNodeScopeReset(id, { hydratePageCache: false });
    },

    setHeartbeat(ms) {
      set((s) => ({ lastHeartbeatMs: ms, error: s.status === "connected" ? null : s.error }));
    },

    setError(msg) {
      set({ error: msg });
    },

    disconnect() {
      connectEpoch += 1;
      connectingNodeId = null;
      get().unsubscribeSse?.();
      safeStorageRemove(STORAGE_AUTO_CONNECT_KEY);
      purgeAssistantAvatarCache();
      purgeUserAvatarCache();
      const currentActiveId = get().activeNodeId;
      set({
        status: "disconnected",
        error: null,
        serverInfo: null,
        lastHeartbeatMs: null,
        client: null,
        connectedNodeId: null,
        connectedBaseUrl: null,
        unsubscribeSse: null,
      });
      notifyNodeScopeReset(currentActiveId, { hydratePageCache: false });
    },

    async connectActiveNode(onConnected, onEvent) {
      if (get().activeNodeId === LOCAL_SIDECAR_NODE_ID) {
        await get().connectLocalSidecar(onConnected, onEvent);
        return;
      }
      const profile =
        get().nodes.find((n) => n.id === get().activeNodeId) ?? get().nodes[0];
      if (!profile) return;

      const guard = nextConnectGuard();
      connectingNodeId = profile.id;
      get().unsubscribeSse?.();
      purgeAssistantAvatarCache();
      purgeUserAvatarCache();
      if (profile.id !== get().activeNodeId) {
        safeStorageSet(STORAGE_ACTIVE_KEY, profile.id);
      }
      void syncAutoStartLocalSidecar(profile.id === LOCAL_SIDECAR_NODE_ID);
      set({
        activeNodeId: profile.id,
        client: null,
        connectedNodeId: null,
        connectedBaseUrl: null,
        status: "connecting",
        error: null,
        serverInfo: null,
        lastHeartbeatMs: null,
        unsubscribeSse: null,
      });
      notifyNodeScopeReset(profile.id, { hydratePageCache: true });

      await connectWithEndpoint(
        guard,
        profile.id,
        profile.baseUrl,
        profile.token,
        onConnected,
        onEvent,
      );
    },

    async connectLocalSidecar(onConnected, onEvent) {
      const guard = nextConnectGuard();
      connectingNodeId = LOCAL_SIDECAR_NODE_ID;
      get().unsubscribeSse?.();
      purgeAssistantAvatarCache();
      purgeUserAvatarCache();
      safeStorageSet(STORAGE_ACTIVE_KEY, LOCAL_SIDECAR_NODE_ID);
      void syncAutoStartLocalSidecar(true);
      set({
        activeNodeId: LOCAL_SIDECAR_NODE_ID,
        client: null,
        connectedNodeId: null,
        connectedBaseUrl: null,
        status: "connecting",
        error: null,
        serverInfo: null,
        lastHeartbeatMs: null,
        unsubscribeSse: null,
      });
      notifyNodeScopeReset(LOCAL_SIDECAR_NODE_ID, { hydratePageCache: true });

      try {
        const info = await startLocalSidecar();
        if (!guard.isFresh()) return;
        await connectWithEndpoint(
          guard,
          LOCAL_SIDECAR_NODE_ID,
          info.baseUrl,
          info.token,
          onConnected,
          onEvent,
          { sidecarInfo: info },
        );
      } catch (err) {
        guard.apply(() => {
          connectingNodeId = null;
          set({
            client: null,
            connectedNodeId: null,
            connectedBaseUrl: null,
            serverInfo: null,
            sidecarInfo: null,
            unsubscribeSse: null,
            status: "error",
            error: err instanceof Error ? err.message : String(err),
          });
        });
      }
    },

    async stopLocalSidecar() {
      const wasSidecar =
        get().activeNodeId === LOCAL_SIDECAR_NODE_ID ||
        get().connectedNodeId === LOCAL_SIDECAR_NODE_ID ||
        connectingNodeId === LOCAL_SIDECAR_NODE_ID;
      let guard: EpochToken | null = null;
      if (wasSidecar) {
        guard = nextConnectGuard();
        connectingNodeId = null;
        get().unsubscribeSse?.();
        purgeAssistantAvatarCache();
        purgeUserAvatarCache();
        set({
          sidecarInfo: null,
          status: "disconnected",
          serverInfo: null,
          client: null,
          connectedNodeId: null,
          connectedBaseUrl: null,
          unsubscribeSse: null,
          lastHeartbeatMs: null,
        });
        notifyNodeScopeReset(get().activeNodeId, { hydratePageCache: false });
      }
      void syncAutoStartLocalSidecar(false);
      await stopLocalSidecar();
      if (guard) {
        guard.apply(() => set({ sidecarInfo: null }));
      } else if (get().activeNodeId !== LOCAL_SIDECAR_NODE_ID) {
        set({ sidecarInfo: null });
      }
    },
  };
});

registerNodeScopeReset(() => {
  stopActiveSpeech();
});
