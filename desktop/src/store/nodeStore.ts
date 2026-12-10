import { create } from "zustand";
import { HttpMioClient, type MioBackendClient } from "@/api/mioClient";
import { PreviewMioClient } from "@/api/previewClient";
import type { SavedNodeProfile, ServerInfoResponse } from "@/api/types";

const STORAGE_NODES_KEY = "mio.desktop.nodes.v1";
const STORAGE_ACTIVE_KEY = "mio.desktop.activeNodeId.v1";
const STORAGE_LAST_MODE_KEY = "mio.desktop.lastMode.v1";

export type LastConnectionMode = "node" | "preview" | "";

export function readLastConnectionMode(): LastConnectionMode {
  const v = localStorage.getItem(STORAGE_LAST_MODE_KEY);
  return v === "node" || v === "preview" ? v : "";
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
  previewMode: boolean;
  status: ConnectionStatus;
  error: string | null;
  serverInfo: ServerInfoResponse | null;
  lastHeartbeatMs: number | null;
  client: MioBackendClient | null;
  unsubscribeSse: (() => void) | null;

  upsertNode: (profile: SavedNodeProfile) => void;
  removeNode: (id: string) => void;
  selectNode: (id: string) => void;
  setHeartbeat: (ms: number) => void;
  setError: (msg: string | null) => void;
  disconnect: () => void;
  connectActiveNode: (onConnected: (client: MioBackendClient) => Promise<void>, onEvent: Parameters<MioBackendClient["subscribeEvents"]>[0]) => Promise<void>;
  enablePreviewMode: (onConnected: (client: MioBackendClient) => Promise<void>, onEvent: Parameters<MioBackendClient["subscribeEvents"]>[0]) => Promise<void>;
}

export const useNodeStore = create<NodeState>((set, get) => {
  const initialNodes = loadSavedNodes();
  const savedActive = localStorage.getItem(STORAGE_ACTIVE_KEY);
  const initialActive = initialNodes.some((n) => n.id === savedActive)
    ? savedActive!
    : initialNodes[0].id;

  return {
    nodes: initialNodes,
    activeNodeId: initialActive,
    previewMode: false,
    status: "disconnected",
    error: null,
    serverInfo: null,
    lastHeartbeatMs: null,
    client: null,
    unsubscribeSse: null,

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
      set({ activeNodeId: id, previewMode: false });
    },

    setHeartbeat(ms) {
      set({ lastHeartbeatMs: ms });
    },

    setError(msg) {
      set({ error: msg });
    },

    disconnect() {
      get().unsubscribeSse?.();
      localStorage.setItem(STORAGE_LAST_MODE_KEY, "");
      set({
        status: "disconnected",
        error: null,
        serverInfo: null,
        lastHeartbeatMs: null,
        client: null,
        unsubscribeSse: null,
        previewMode: false,
      });
    },

    async connectActiveNode(onConnected, onEvent) {
      get().unsubscribeSse?.();
      const profile =
        get().nodes.find((n) => n.id === get().activeNodeId) ?? get().nodes[0];
      if (!profile) return;

      set({
        previewMode: false,
        status: "connecting",
        error: null,
        serverInfo: null,
        lastHeartbeatMs: null,
        unsubscribeSse: null,
      });

      const client = new HttpMioClient(profile.baseUrl, profile.token);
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
        });
        localStorage.setItem(STORAGE_LAST_MODE_KEY, "node");
        await onConnected(client);
      } catch (err) {
        set({
          client: null,
          serverInfo: null,
          status: "error",
          error: err instanceof Error ? err.message : String(err),
        });
      }
    },

    async enablePreviewMode(onConnected, onEvent) {
      get().unsubscribeSse?.();
      const client = new PreviewMioClient();
      set({
        previewMode: true,
        status: "connecting",
        error: null,
        lastHeartbeatMs: null,
      });
      const serverInfo = await client.info();
      const unsub = client.subscribeEvents(onEvent, () => {});
      set({
        client,
        serverInfo,
        status: "connected",
        error: null,
        unsubscribeSse: unsub,
      });
      localStorage.setItem(STORAGE_LAST_MODE_KEY, "preview");
      await onConnected(client);
    },
  };
});
