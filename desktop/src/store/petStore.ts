import { create } from "zustand";
import {
  BUILTIN_PACK_ID,
  type LoadedPetPack,
  type PetClipId,
  type PetPackEntry,
} from "@/features/pets/core/petPackSpec";
import {
  deletePetPack,
  importPetPackZip,
  listPetPacks,
  loadPetPack,
} from "@/features/pets/core/petPackStorage";

const SETTINGS_KEY = "mio.desktop.petSettings.v1";

export type PetBindKind = "active" | "session" | "assistant";

export interface PetSettings {
  running: boolean;
  inAppEnabled: boolean;
  desktopOverlayEnabled: boolean;
  autoRoam: boolean;
  speechBubble: boolean;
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

export function isTauriDesktop(): boolean {
  return typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;
}

async function syncNativeOverlay(settings: PetSettings, moodText?: string) {
  if (!isTauriDesktop()) return;
  try {
    const { invoke } = await import("@tauri-apps/api/core");
    if (settings.running && settings.desktopOverlayEnabled) {
      await invoke("pet_open_overlay", { sizePx: settings.sizePx });
      await invoke("pet_sync_state", {
        payload: {
          packId: settings.selectedPackId,
          sizePx: settings.sizePx,
          autoRoam: settings.autoRoam,
          speechBubble: settings.speechBubble,
          moodText: moodText ?? null,
        },
      });
    } else {
      await invoke("pet_close_overlay");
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
  pendingAction: { clip: PetClipId; seq: number } | null;

  initPacks: () => Promise<void>;
  selectPack: (packId: string) => Promise<void>;
  importZip: (file: File) => Promise<void>;
  removePack: (packId: string) => Promise<void>;
  updateSettings: (patch: Partial<PetSettings>) => void;
  toggleRunning: () => void;
  triggerHostAction: (clip: PetClipId) => void;
  clearBanner: () => void;
}

let inflightInitPacks: Promise<void> | null = null;

export const usePetStore = create<PetStoreState>((set, get) => {
  const initial = loadSavedSettings();

  function persist(patch: Partial<PetSettings>): PetSettings {
    const cur = get();
    const next: PetSettings = {
      running: patch.running ?? cur.running,
      inAppEnabled: patch.inAppEnabled ?? cur.inAppEnabled,
      desktopOverlayEnabled: patch.desktopOverlayEnabled ?? cur.desktopOverlayEnabled,
      autoRoam: patch.autoRoam ?? cur.autoRoam,
      speechBubble: patch.speechBubble ?? cur.speechBubble,
      sizePx: patch.sizePx ?? cur.sizePx,
      selectedPackId: patch.selectedPackId ?? cur.selectedPackId,
      bindKind: patch.bindKind ?? cur.bindKind,
      bindId: patch.bindId ?? cur.bindId,
    };
    // 双显示开关同时关闭时自动停止桌宠（对齐安卓双关保护）
    if (!next.inAppEnabled && !next.desktopOverlayEnabled) {
      next.running = false;
    }
    saveSettings(next);
    return next;
  }

  return {
    ...initial,
    packs: [],
    loadedPack: null,
    loadingPack: false,
    notice: null,
    error: null,
    pendingAction: null,

    clearBanner: () => set({ notice: null, error: null }),

    async initPacks() {
      if (get().packs.length > 0 && get().loadedPack) return;
      if (inflightInitPacks) return inflightInitPacks;
      set({ loadingPack: true, error: null });
      const run = (async () => {
        try {
          const packs = await listPetPacks();
          const curId = get().selectedPackId;
          const validId = packs.some((p) => p.id === curId) ? curId : BUILTIN_PACK_ID;
          const prev = get().loadedPack;
          const loaded = await loadPetPack(validId);
          prev?.dispose();
          const next = persist({ selectedPackId: validId });
          set({ ...next, packs, loadedPack: loaded, loadingPack: false });
          void syncNativeOverlay(next);
        } catch (err) {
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
      set({ loadingPack: true, error: null, notice: null });
      try {
        const prev = get().loadedPack;
        const loaded = await loadPetPack(packId);
        prev?.dispose();
        const next = persist({ selectedPackId: loaded.entry.id });
        set({ ...next, loadedPack: loaded, loadingPack: false, notice: `已切换至「${loaded.entry.name}」` });
        void syncNativeOverlay(next);
      } catch (err) {
        set({
          loadingPack: false,
          error: err instanceof Error ? err.message : String(err),
        });
      }
    },

    async importZip(file) {
      set({ loadingPack: true, error: null, notice: null });
      try {
        const entry = await importPetPackZip(file);
        const packs = await listPetPacks();
        const prev = get().loadedPack;
        const loaded = await loadPetPack(entry.id);
        prev?.dispose();
        const next = persist({ selectedPackId: entry.id });
        set({
          ...next,
          packs,
          loadedPack: loaded,
          loadingPack: false,
          notice: `已导入动画包「${entry.name}」（${entry.clipCount} 个动作）`,
        });
        void syncNativeOverlay(next);
      } catch (err) {
        set({
          loadingPack: false,
          error: err instanceof Error ? err.message : String(err),
        });
      }
    },

    async removePack(packId) {
      if (packId === BUILTIN_PACK_ID) return;
      set({ error: null, notice: null });
      try {
        await deletePetPack(packId);
        const packs = await listPetPacks();
        const wasCurrent = get().selectedPackId === packId;
        if (wasCurrent) {
          const prev = get().loadedPack;
          const loaded = await loadPetPack(BUILTIN_PACK_ID);
          prev?.dispose();
          const next = persist({ selectedPackId: BUILTIN_PACK_ID, running: false });
          set({
            ...next,
            packs,
            loadedPack: loaded,
            notice: "已删除动画包并回退至 Mio 小团子",
          });
          void syncNativeOverlay(next);
        } else {
          set({ packs, notice: "已删除动画包" });
        }
      } catch (err) {
        set({ error: err instanceof Error ? err.message : String(err) });
      }
    },

    updateSettings(patch) {
      const next = persist(patch);
      let notice: string | null = null;
      if (patch.desktopOverlayEnabled && !isTauriDesktop()) {
        notice = "系统级桌面悬浮窗仅在 Tauri 桌面客户端内生效，当前浏览器中请使用「应用内显示」。";
      }
      set({ ...next, ...(notice ? { notice } : {}) });
      void syncNativeOverlay(next);
    },

    toggleRunning() {
      const cur = get();
      if (!cur.running && !cur.inAppEnabled && !cur.desktopOverlayEnabled) {
        const next = persist({ inAppEnabled: true, running: true });
        set({ ...next, notice: "已自动开启应用内显示并启动伙伴" });
        void syncNativeOverlay(next);
        return;
      }
      const next = persist({ running: !cur.running });
      set(next);
      void syncNativeOverlay(next);
    },

    triggerHostAction(clip) {
      set((s) => ({ pendingAction: { clip, seq: (s.pendingAction?.seq ?? 0) + 1 } }));
    },
  };
});
