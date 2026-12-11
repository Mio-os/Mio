import { create } from "zustand";
import {
  LOCAL_SIDECAR_NODE_ID,
  startLocalSidecar,
  stopLocalSidecar,
  type SidecarSessionInfo,
} from "@/api/localSidecar";
import { HttpMioClient, type MioBackendClient } from "@/api/mioClient";
import type { SavedNodeProfile, ServerInfoResponse } from "@/api/types";
import { purgeNodeSwrSnapshots } from "./pageCacheStore";

export { LOCAL_SIDECAR_NODE_ID };

const STORAGE_NODES_KEY = "mio.desktop.nodes.v1";
const STORAGE_ACTIVE_KEY = "mio.desktop.activeNodeId.v1";
const STORAGE_AUTO_CONNECT_KEY = "mio.desktop.connectedBefore.v1";

export function hadPreviousNodeConnection(): boolean {
  return localStorage.getItem(STORAGE_AUTO_CONNECT_KEY) === "1";
}

const DEFAULT_NODE: SavedNodeProfile = {
  id: "local-default",
  name: "本机服务",
  baseUrl: "http://127.0.0.1:8765",
  token: "",
};

function loadSavedNodes(): SavedNodeProfile[] {
  try {
    const raw = localStorage.getItem(STORAGE_NODES_KEY);
    if (!raw) return [DEFAULT_NODE];
    const parsed = JSON.parse(raw) as SavedNodeProfile[];
    return Array.isArray(parsed) && parsed.length > 0 ? parsed : [DEFAULT_NODE];
  } catch {
    return [DEFAULT_NODE];
  }
}

function persistNodes(nodes: SavedNodeProfile[]) {
  localStorage.setItem(STORAGE_NODES_KEY, JSON.stringify(nodes));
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
  unsubscribeSse: (() => void) | null;
  sidecarInfo: SidecarSessionInfo | null;

  upsertNode: (profile: SavedNodeProfile) => void;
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
  const savedActive = localStorage.getItem(STORAGE_ACTIVE_KEY);
  const initialActive =
    savedActive === LOCAL_SIDECAR_NODE_ID
      ? LOCAL_SIDECAR_NODE_ID
      : initialNodes.some((n) => n.id === savedActive)
        ? savedActive!
        : initialNodes[0].id;

  async function connectWithEndpoint(
    baseUrl: string,
    token: string,
    onConnected: (client: MioBackendClient) => Promise<void>,
    onEvent: Parameters<MioBackendClient["subscribeEvents"]>[0],
    extraPatch?: Partial<NodeState>,
  ) {
    const client = new HttpMioClient(baseUrl, token);
    try {
      await client.health();
      const serverInfo = await client.info();
      const unsub = client.subscribeEvents(onEvent, (err) => {
        set({ error: `事件流异常：${err.message}` });
      });
      set({
        client,
        serverInfo,
        status: "connected",
        error: null,
        unsubscribeSse: unsub,
        ...extraPatch,
      });
      localStorage.setItem(STORAGE_AUTO_CONNECT_KEY, "1");
      await onConnected(client);
    } catch (err) {
      set({
        client: null,
        serverInfo: null,
        status: "error",
        error: err instanceof Error ? err.message : String(err),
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
    unsubscribeSse: null,
    sidecarInfo: null,

    upsertNode(profile) {
      const prev = get().nodes;
      const exists = prev.some((n) => n.id === profile.id);
      const next = exists
        ? prev.map((n) => (n.id === profile.id ? profile : n))
        : [...prev, profile];
      persistNodes(next);
      set({ nodes: next });
    },

    removeNode(id) {
      purgeNodeSwrSnapshots(id);
      const prev = get().nodes.filter((n) => n.id !== id);
      const next = prev.length > 0 ? prev : [DEFAULT_NODE];
      persistNodes(next);
      const activeNodeId = next.some((n) => n.id === get().activeNodeId)
        ? get().activeNodeId
        : next[0].id;
      localStorage.setItem(STORAGE_ACTIVE_KEY, activeNodeId);
      set({ nodes: next, activeNodeId });
    },

    selectNode(id) {
      localStorage.setItem(STORAGE_ACTIVE_KEY, id);
      set({ activeNodeId: id });
    },

    setHeartbeat(ms) {
      set({ lastHeartbeatMs: ms });
    },

    setError(msg) {
      set({ error: msg });
    },

    disconnect() {
      get().unsubscribeSse?.();
      localStorage.removeItem(STORAGE_AUTO_CONNECT_KEY);
      set({
        status: "disconnected",
        error: null,
        serverInfo: null,
        lastHeartbeatMs: null,
        client: null,
        unsubscribeSse: null,
      });
    },

    async connectActiveNode(onConnected, onEvent) {
      get().unsubscribeSse?.();
      if (get().activeNodeId === LOCAL_SIDECAR_NODE_ID) {
        await get().connectLocalSidecar(onConnected, onEvent);
        return;
      }
      const profile =
        get().nodes.find((n) => n.id === get().activeNodeId) ?? get().nodes[0];
      if (!profile) return;

      set({
        status: "connecting",
        error: null,
        serverInfo: null,
        lastHeartbeatMs: null,
        unsubscribeSse: null,
      });

      await connectWithEndpoint(profile.baseUrl, profile.token, onConnected, onEvent);
    },

    async connectLocalSidecar(onConnected, onEvent) {
      get().unsubscribeSse?.();
      localStorage.setItem(STORAGE_ACTIVE_KEY, LOCAL_SIDECAR_NODE_ID);
      set({
        activeNodeId: LOCAL_SIDECAR_NODE_ID,
        status: "connecting",
        error: null,
        serverInfo: null,
        lastHeartbeatMs: null,
        unsubscribeSse: null,
      });

      try {
        const info = await startLocalSidecar();
        await connectWithEndpoint(info.baseUrl, info.token, onConnected, onEvent, {
          sidecarInfo: info,
        });
      } catch (err) {
        set({
          client: null,
          serverInfo: null,
          sidecarInfo: null,
          status: "error",
          error: err instanceof Error ? err.message : String(err),
        });
      }
    },

    async stopLocalSidecar() {
      const wasSidecar = get().activeNodeId === LOCAL_SIDECAR_NODE_ID;
      if (wasSidecar) {
        get().unsubscribeSse?.();
      }
      await stopLocalSidecar();
      set((s) => ({
        sidecarInfo: null,
        ...(wasSidecar
          ? {
              status: "disconnected" as const,
              serverInfo: null,
              client: null,
              unsubscribeSse: null,
              lastHeartbeatMs: null,
            }
          : { status: s.status }),
      }));
    },
  };
});
