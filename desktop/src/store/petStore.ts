import { create } from "zustand";
import { getShellCapabilities } from "@/api/capabilities";
import type { PetAgentMood } from "@/features/pets/core/petBehaviorEngine";
import {
  BUILTIN_PACK_ID,
  isBuiltInPetPackId,
  type LoadedPetPack,
  type PetPackEntry,
} from "@/features/pets/core/petPackSpec";
import {
  deletePetPack,
  importPetPackZip,
  listPetPacks,
  loadPetPack,
} from "@/features/pets/core/petPackStorage";
import {
  readNodePetBinding,
  registerNodeScopeReset,
  writeNodePetBinding,
} from "./nodeScopeReset";

const SETTINGS_KEY = "mio.desktop.petSettings.v1";

export type PetBindKind = "active" | "session" | "assistant";

export interface PetSettings {
  running: boolean;
  inAppEnabled: boolean;
  desktopOverlayEnabled: boolean;
  autoRoam: boolean;
  speechBubble: boolean;
  ttsAutoRead: boolean;
  sizePx: number;
  selectedPackId: string;
  bindKind: PetBindKind;
  bindId: string;
}

const DEFAULT_SETTINGS: PetSettings = {
  running: false,
  inAppEnabled: true,
  desktopOverlayEnabled: false,
  autoRoam: true,
  speechBubble: true,
  ttsAutoRead: false,
  sizePx: 148,
  selectedPackId: BUILTIN_PACK_ID,
  bindKind: "active",
  bindId: "",
};

function loadSavedSettings(): PetSettings {
  try {
    const raw = localStorage.getItem(SETTINGS_KEY);
    if (!raw) return DEFAULT_SETTINGS;
    return { ...DEFAULT_SETTINGS, ...(JSON.parse(raw) as Partial<PetSettings>) };
  } catch {
    return DEFAULT_SETTINGS;
  }
}

function saveSettings(next: PetSettings) {
  try {
    localStorage.setItem(SETTINGS_KEY, JSON.stringify(next));
  } catch {
    // 忽略受限存储
  }
}

export interface PetOverlaySyncPayload {
  packId: string;
  sizePx: number;
  autoRoam: boolean;
  speechBubble: boolean;
  mood: PetAgentMood;
  bubbleText: string | null;
  clickable: boolean;
  sessionTitle?: string | null;
}

/** 统一管理 Windows 独立透明桌宠小窗：支持单宿主交接临时隐藏（hide）、彻底关停（close）与实时状态推送（open）。 */
export async function syncDesktopOverlayWindow(
  mode: "open" | "hide" | "close",
  payload?: PetOverlaySyncPayload,
) {
  if (!getShellCapabilities().isTauri) return;
  try {
    const { invoke } = await import("@tauri-apps/api/core");
    if (mode === "close") {
      await invoke("pet_close_overlay");
      return;
    }
    if (mode === "hide") {
      await invoke("pet_hide_overlay");
      return;
    }
    if (payload) {
      await invoke("pet_open_overlay", { sizePx: payload.sizePx });
      await invoke("pet_sync_state", { payload });
    }
  } catch {
    // 非 Tauri 环境或窗体尚未就绪时静默忽略
  }
}

interface PetStoreState extends PetSettings {
  packs: PetPackEntry[];
  loadedPack: LoadedPetPack | null;
  loadingPack: boolean;
  notice: string | null;
  error: string | null;

  initPacks: () => Promise<void>;
  selectPack: (packId: string) => Promise<void>;
  importZip: (file: File) => Promise<void>;
  removePack: (packId: string) => Promise<void>;
  updateSettings: (patch: Partial<PetSettings>) => void;
  toggleRunning: () => void;
  handleOverlayClosedByUser: () => void;
  clearBanner: () => void;
}

let inflightInitPacks: Promise<void> | null = null;
let packOpSeq = 0;
let petNodeScopeId = (() => {
  try {
    return localStorage.getItem("mio.desktop.activeNodeId.v1") || "";
  } catch {
    return "";
  }
})();

export const usePetStore = create<PetStoreState>((set, get) => {
  const initialRaw = loadSavedSettings();
  const scopedInitialBinding = readNodePetBinding(petNodeScopeId);
  const initial: PetSettings = scopedInitialBinding
    ? { ...initialRaw, bindKind: scopedInitialBinding.bindKind, bindId: scopedInitialBinding.bindId }
    : initialRaw;

  function persist(patch: Partial<PetSettings>): PetSettings {
    const cur = get();
    const next: PetSettings = {
      running: patch.running ?? cur.running,
      inAppEnabled: patch.inAppEnabled ?? cur.inAppEnabled,
      desktopOverlayEnabled: patch.desktopOverlayEnabled ?? cur.desktopOverlayEnabled,
      autoRoam: patch.autoRoam ?? cur.autoRoam,
      speechBubble: patch.speechBubble ?? cur.speechBubble,
      ttsAutoRead: patch.ttsAutoRead ?? cur.ttsAutoRead,
      sizePx: patch.sizePx ?? cur.sizePx,
      selectedPackId: patch.selectedPackId ?? cur.selectedPackId,
      bindKind: patch.bindKind ?? cur.bindKind,
      bindId: patch.bindId ?? cur.bindId,
    };
    // 非 Tauri 浏览器壳禁止开启独立系统悬浮窗
    if (next.desktopOverlayEnabled && !getShellCapabilities().isTauri) {
      next.desktopOverlayEnabled = false;
    }
    // 双显示开关同时关闭时自动停止桌宠（对齐安卓双关保护）
    if (!next.inAppEnabled && !next.desktopOverlayEnabled) {
      next.running = false;
    }
    saveSettings(next);
    if (petNodeScopeId && (patch.bindKind !== undefined || patch.bindId !== undefined)) {
      writeNodePetBinding(petNodeScopeId, { bindKind: next.bindKind, bindId: next.bindId });
    }
    if (!next.running || !next.desktopOverlayEnabled) {
      void syncDesktopOverlayWindow("close");
    }
    return next;
  }

  return {
    ...initial,
    desktopOverlayEnabled: getShellCapabilities().isTauri ? initial.desktopOverlayEnabled : false,
    packs: [],
    loadedPack: null,
    loadingPack: false,
    notice: null,
    error: null,

    clearBanner: () => set({ notice: null, error: null }),

    async initPacks() {
      if (get().packs.length > 0 && get().loadedPack) return;
      if (inflightInitPacks) return inflightInitPacks;
      const opSeq = ++packOpSeq;
      set({ loadingPack: true, error: null });
      const run = (async () => {
        try {
          const packs = await listPetPacks();
          if (opSeq !== packOpSeq) return;
          const curId = get().selectedPackId;
          const validId = packs.some((p) => p.id === curId) ? curId : BUILTIN_PACK_ID;
          const loaded = await loadPetPack(validId);
          if (opSeq !== packOpSeq) {
            loaded.dispose();
            return;
          }
          const prev = get().loadedPack;
          const next = persist({ selectedPackId: validId });
          set({ ...next, packs, loadedPack: loaded, loadingPack: false });
          if (prev && prev !== loaded) prev.dispose();
        } catch (err) {
          if (opSeq !== packOpSeq) return;
          set({
            loadingPack: false,
            error: err instanceof Error ? err.message : String(err),
          });
        }
      })();
      inflightInitPacks = run;
      void run.finally(() => {
        if (inflightInitPacks === run) {
          inflightInitPacks = null;
        }
      });
      return run;
    },

    async selectPack(packId) {
      const opSeq = ++packOpSeq;
      set({ loadingPack: true, error: null, notice: null });
      try {
        const loaded = await loadPetPack(packId);
        if (opSeq !== packOpSeq) {
          loaded.dispose();
          return;
        }
        const prev = get().loadedPack;
        const next = persist({ selectedPackId: loaded.entry.id });
        set({
          ...next,
          loadedPack: loaded,
          loadingPack: false,
          notice: `已切换至「${loaded.entry.name}」`,
        });
        if (prev && prev !== loaded) prev.dispose();
      } catch (err) {
        if (opSeq !== packOpSeq) return;
        set({
          loadingPack: false,
          error: err instanceof Error ? err.message : String(err),
        });
      }
    },

    async importZip(file) {
      const opSeq = ++packOpSeq;
      set({ loadingPack: true, error: null, notice: null });
      try {
        const entry = await importPetPackZip(file);
        const packs = await listPetPacks();
        if (opSeq !== packOpSeq) return;
        const loaded = await loadPetPack(entry.id);
        if (opSeq !== packOpSeq) {
          loaded.dispose();
          return;
        }
        const prev = get().loadedPack;
        const next = persist({ selectedPackId: entry.id });
        set({
          ...next,
          packs,
          loadedPack: loaded,
          loadingPack: false,
          notice: `已导入动画包「${entry.name}」（${entry.clipCount} 个动作）`,
        });
        if (prev && prev !== loaded) prev.dispose();
      } catch (err) {
        if (opSeq !== packOpSeq) return;
        set({
          loadingPack: false,
          error: err instanceof Error ? err.message : String(err),
        });
      }
    },

    async removePack(packId) {
      if (isBuiltInPetPackId(packId)) return;
      const opSeq = ++packOpSeq;
      set({ error: null, notice: null });
      try {
        await deletePetPack(packId);
        const packs = await listPetPacks();
        if (opSeq !== packOpSeq) return;
        const wasCurrent = get().selectedPackId === packId;
        if (wasCurrent) {
          set({ loadingPack: true });
          const loaded = await loadPetPack(BUILTIN_PACK_ID);
          if (opSeq !== packOpSeq) {
            loaded.dispose();
            return;
          }
          const prev = get().loadedPack;
          const next = persist({ selectedPackId: BUILTIN_PACK_ID, running: false });
          set({
            ...next,
            packs,
            loadedPack: loaded,
            loadingPack: false,
            notice: "已删除动画包并回退至 Mio 小团子",
          });
          if (prev && prev !== loaded) prev.dispose();
        } else {
          set({ packs, loadingPack: false, notice: "已删除动画包" });
        }
      } catch (err) {
        if (opSeq !== packOpSeq) return;
        set({
          loadingPack: false,
          error: err instanceof Error ? err.message : String(err),
        });
      }
    },

    updateSettings(patch) {
      const next = persist(patch);
      let notice: string | null = null;
      if (patch.desktopOverlayEnabled && !getShellCapabilities().isTauri) {
        notice = "系统级桌面悬浮窗仅在 Tauri 桌面客户端内生效，当前浏览器中请使用「应用内显示」。";
      }
      set({ ...next, ...(notice ? { notice } : {}) });
    },

    toggleRunning() {
      const cur = get();
      if (!cur.running && !cur.inAppEnabled && !cur.desktopOverlayEnabled) {
        const next = persist({ inAppEnabled: true, running: true });
        set({ ...next, notice: "已自动开启应用内显示并启动伙伴" });
        return;
      }
      const next = persist({ running: !cur.running });
      set(next);
    },

    handleOverlayClosedByUser() {
      const cur = get();
      if (!cur.desktopOverlayEnabled) return;
      const next: PetSettings = {
        running: cur.inAppEnabled ? cur.running : false,
        inAppEnabled: cur.inAppEnabled,
        desktopOverlayEnabled: false,
        autoRoam: cur.autoRoam,
        speechBubble: cur.speechBubble,
        ttsAutoRead: cur.ttsAutoRead,
        sizePx: cur.sizePx,
        selectedPackId: cur.selectedPackId,
        bindKind: cur.bindKind,
        bindId: cur.bindId,
      };
      saveSettings(next);
      set({ ...next, notice: next.running ? "已关闭桌面悬浮窗，保留应用内伙伴" : "桌面伙伴已关闭" });
    },
  };
});

registerNodeScopeReset((nextNodeId) => {
  petNodeScopeId = nextNodeId;
  const scoped = readNodePetBinding(nextNodeId);
  usePetStore.setState({
    bindKind: scoped?.bindKind ?? "active",
    bindId: scoped?.bindId ?? "",
  });
});
