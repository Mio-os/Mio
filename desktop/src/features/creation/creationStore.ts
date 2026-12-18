import { create } from "zustand";
import type { AdvancedImageProfile, MediaImageEntry, VideoProfile } from "@/api/configTypes";
import type { ComfyImageJob, ComfyWorkflow, ImageCreationMode, VideoTask } from "@/api/creationTypes";
import type { JsonValue } from "@/api/generated/mioModel.generated";
import type { MioBackendClient } from "@/api/mioClient";
import type { ModelInfo, Provider } from "@/api/types";
import { isWorkflowMediaProtocol } from "@/shared";
import { registerNodeScopeReset } from "@/store/nodeScopeReset";

export interface ImageSourceRef {
  mode: ImageCreationMode;
  id: string;
}

const ACTIVE_VIDEO_PHASES = new Set([
  "PENDING",
  "SUBMITTING",
  "QUEUED",
  "RUNNING",
  "DOWNLOADING",
]);

function blobToBase64(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onloadend = () => {
      const str = String(reader.result || "");
      const idx = str.indexOf(",");
      resolve(idx >= 0 ? str.slice(idx + 1) : str);
    };
    reader.onerror = () => reject(new Error("读取生成图片字节失败"));
    reader.readAsDataURL(blob);
  });
}

function filterAndSortCreationImages(images: MediaImageEntry[]): MediaImageEntry[] {
  return images
    .filter((entry) => entry.creation != null)
    .sort((a, b) => (b.time || 0) - (a.time || 0));
}

function inferImageMime(blob: Blob): string {
  const raw = blob.type?.trim().toLowerCase();
  if (raw && raw.startsWith("image/")) return raw;
  return "image/png";
}

function makeOpId(): string {
  return typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
    ? crypto.randomUUID()
    : `op-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
}

interface CreationState {
  imageModels: ModelInfo[];
  providers: Provider[];
  imageProfiles: AdvancedImageProfile[];
  videoProfiles: VideoProfile[];
  images: MediaImageEntry[];
  comfyJobs: ComfyImageJob[];
  videoTasks: VideoTask[];
  videoWorkflows: Record<string, ComfyWorkflow | null>;
  blobUrls: Record<string, string>;
  failedBlobs: Record<string, boolean>;

  loading: boolean;
  hydratedAt: number;
  generatingImage: boolean;
  submittingVideo: boolean;
  notice: string | null;
  error: string | null;

  hydrate: (client: MioBackendClient, force?: boolean) => Promise<void>;
  resetForNodeSwitch: () => void;
  refreshWorks: (client: MioBackendClient, expectedEpoch?: number) => Promise<void>;
  invalidateProfiles: () => void;
  ensureImageBlobUrl: (client: MioBackendClient, reference: string) => Promise<string | null>;
  ensureVideoBlobUrl: (client: MioBackendClient, taskId: string) => Promise<string | null>;
  loadVideoWorkflow: (client: MioBackendClient, profileId: string) => Promise<ComfyWorkflow | null>;
  generateImage: (
    client: MioBackendClient,
    source: ImageSourceRef,
    prompt: string,
    aspectRatio: string,
    comfyArgs: Record<string, JsonValue> | null,
  ) => Promise<void>;
  resumeComfyJob: (client: MioBackendClient, id: string) => Promise<void>;
  deleteImage: (client: MioBackendClient, reference: string) => Promise<void>;
  submitVideo: (
    client: MioBackendClient,
    profileId: string,
    prompt: string,
    comfyArgs: Record<string, JsonValue> | null,
  ) => Promise<void>;
  stopVideo: (client: MioBackendClient, id: string) => Promise<void>;
  resumeVideo: (client: MioBackendClient, id: string) => Promise<void>;
  deleteVideo: (client: MioBackendClient, id: string) => Promise<void>;
  clearFeedback: () => void;
}

export function isVideoTaskActive(task: VideoTask): boolean {
  return ACTIVE_VIDEO_PHASES.has(task.phase);
}

const CREATION_STALE_MS = 15_000;
let inflightCreationHydrate: Promise<void> | null = null;
let creationEpoch = 0;
const inflightCreationBlobs = new Map<string, Promise<string | null>>();

export const useCreationStore = create<CreationState>((set, get) => ({
  imageModels: [],
  providers: [],
  imageProfiles: [],
  videoProfiles: [],
  images: [],
  comfyJobs: [],
  videoTasks: [],
  videoWorkflows: {},
  blobUrls: {},
  failedBlobs: {},

  loading: false,
  hydratedAt: 0,
  generatingImage: false,
  submittingVideo: false,
  notice: null,
  error: null,

  clearFeedback: () => set({ notice: null, error: null }),
  invalidateProfiles: () => set({ hydratedAt: 0, videoWorkflows: {} }),

  resetForNodeSwitch() {
    creationEpoch += 1;
    inflightCreationHydrate = null;
    inflightCreationBlobs.clear();
    for (const url of Object.values(get().blobUrls)) {
      if (url.startsWith("blob:")) URL.revokeObjectURL(url);
    }
    set({
      imageModels: [],
      providers: [],
      imageProfiles: [],
      videoProfiles: [],
      images: [],
      comfyJobs: [],
      videoTasks: [],
      videoWorkflows: {},
      blobUrls: {},
      failedBlobs: {},
      loading: false,
      hydratedAt: 0,
      generatingImage: false,
      submittingVideo: false,
      error: null,
      notice: null,
    });
  },

  async hydrate(client, force = false) {
    const now = Date.now();
    if (!force && get().hydratedAt > 0 && now - get().hydratedAt < CREATION_STALE_MS) {
      return;
    }
    if (inflightCreationHydrate) {
      return inflightCreationHydrate;
    }
    const epoch = creationEpoch;
    const showLoading = get().hydratedAt === 0;
    if (showLoading) set({ loading: true, error: null });
    const run = (async () => {
      try {
        const [models, providers, imageProfiles, videoProfiles, images, comfyJobs, videoTasks] =
          await Promise.all([
            client.listModels(),
            client.listProviders(),
            client.listImageProfiles(),
            client.listVideoProfiles(),
            client.listMediaImages(),
            client.listComfyImageJobs(),
            client.listVideoTasks(),
          ]);
        if (epoch !== creationEpoch) return;
        set({
          imageModels: models.filter((m) => m.type === "IMAGE"),
          providers,
          imageProfiles,
          videoProfiles,
          images: filterAndSortCreationImages(images),
          comfyJobs,
          videoTasks: [...videoTasks].sort((a, b) => (b.updated || 0) - (a.updated || 0)),
          loading: false,
          hydratedAt: Date.now(),
        });
      } catch (err) {
        if (epoch !== creationEpoch) return;
        set({
          loading: false,
          error: err instanceof Error ? err.message : String(err),
        });
      }
    })();
    inflightCreationHydrate = run;
    void run.finally(() => {
      if (inflightCreationHydrate === run) {
        inflightCreationHydrate = null;
      }
    });
    return run;
  },

  async refreshWorks(client, expectedEpoch) {
    const epoch = expectedEpoch ?? creationEpoch;
    if (epoch !== creationEpoch) return;
    try {
      const [images, comfyJobs, videoTasks] = await Promise.all([
        client.listMediaImages(),
        client.listComfyImageJobs(),
        client.listVideoTasks(),
      ]);
      if (epoch !== creationEpoch) return;
      set({
        images: filterAndSortCreationImages(images),
        comfyJobs,
        videoTasks: [...videoTasks].sort((a, b) => (b.updated || 0) - (a.updated || 0)),
      });
    } catch {
      // 静默忽略后台刷新抖动
    }
  },

  async ensureImageBlobUrl(client, reference) {
    const key = `img:${reference}`;
    const cached = get().blobUrls[key];
    if (cached) return cached;
    const existing = inflightCreationBlobs.get(key);
    if (existing) return existing;
    const epoch = creationEpoch;
    const task: Promise<string | null> = (async () => {
      try {
        const blob = await client.fetchMediaBlob(reference);
        if (epoch !== creationEpoch) return null;
        const url = URL.createObjectURL(blob);
        set((s) => {
          const prevUrl = s.blobUrls[key];
          if (prevUrl && prevUrl !== url && prevUrl.startsWith("blob:")) {
            URL.revokeObjectURL(prevUrl);
          }
          const nextFailed = { ...s.failedBlobs };
          delete nextFailed[key];
          return { blobUrls: { ...s.blobUrls, [key]: url }, failedBlobs: nextFailed };
        });
        return url;
      } catch {
        if (epoch === creationEpoch) {
          set((s) => ({ failedBlobs: { ...s.failedBlobs, [key]: true } }));
        }
        return null;
      }
    })();
    inflightCreationBlobs.set(key, task);
    void task.finally(() => {
      if (inflightCreationBlobs.get(key) === task) {
        inflightCreationBlobs.delete(key);
      }
    });
    return task;
  },

  async ensureVideoBlobUrl(client, taskId) {
    const key = `vid:${taskId}`;
    const cached = get().blobUrls[key];
    if (cached) return cached;
    const existing = inflightCreationBlobs.get(key);
    if (existing) return existing;
    const epoch = creationEpoch;
    const task: Promise<string | null> = (async () => {
      try {
        const blob = await client.fetchVideoBlob(taskId);
        if (epoch !== creationEpoch) return null;
        const url = URL.createObjectURL(blob);
        set((s) => {
          const prevUrl = s.blobUrls[key];
          if (prevUrl && prevUrl !== url && prevUrl.startsWith("blob:")) {
            URL.revokeObjectURL(prevUrl);
          }
          const nextFailed = { ...s.failedBlobs };
          delete nextFailed[key];
          return { blobUrls: { ...s.blobUrls, [key]: url }, failedBlobs: nextFailed };
        });
        return url;
      } catch {
        if (epoch === creationEpoch) {
          set((s) => ({ failedBlobs: { ...s.failedBlobs, [key]: true } }));
        }
        return null;
      }
    })();
    inflightCreationBlobs.set(key, task);
    void task.finally(() => {
      if (inflightCreationBlobs.get(key) === task) {
        inflightCreationBlobs.delete(key);
      }
    });
    return task;
  },

  async loadVideoWorkflow(client, profileId) {
    if (!profileId) return null;
    if (profileId in get().videoWorkflows) return get().videoWorkflows[profileId];
    const epoch = creationEpoch;
    try {
      const wf = await client.getVideoWorkflow(profileId);
      if (epoch !== creationEpoch) return null;
      set((s) => ({ videoWorkflows: { ...s.videoWorkflows, [profileId]: wf } }));
      return wf;
    } catch (err) {
      if (epoch === creationEpoch) {
        set({ error: err instanceof Error ? err.message : String(err) });
      }
      return null;
    }
  },

  async generateImage(client, source, rawPrompt, aspectRatio, comfyArgs) {
    if (get().generatingImage) return;
    const prompt = rawPrompt.trim();
    const isComfy =
      source.mode === "ADVANCED" &&
      isWorkflowMediaProtocol(get().imageProfiles.find((p) => p.id === source.id)?.protocol);
    if (!prompt && !isComfy) return;
    const epoch = creationEpoch;
    set({ generatingImage: true, error: null, notice: null });
    try {
      const st = get();
      if (source.mode === "SIMPLE") {
        const model = st.imageModels.find((m) => m.id === source.id);
        if (!model) throw new Error("未找到选中的生图模型");
        const provider = st.providers.find((p) => p.id === model.providerId);
        if (!provider) throw new Error("未找到模型所属服务商");
        const blob = await client.generateSimpleImage({
          provider,
          modelName: model.wireId,
          prompt,
        });
        if (epoch !== creationEpoch) return;
        const b64 = await blobToBase64(blob);
        if (epoch !== creationEpoch) return;
        await client.publishCreation({
          base64: b64,
          mime: inferImageMime(blob),
          source: {
            mode: "SIMPLE",
            bindingId: model.id,
            origin: "LIBRARY",
            prompt,
          },
        });
        if (epoch !== creationEpoch) return;
        await get().refreshWorks(client, epoch);
        if (epoch !== creationEpoch) return;
        set({ notice: "图片已生成并收入创作库" });
      } else {
        const profile = st.imageProfiles.find((p) => p.id === source.id);
        if (!profile) throw new Error("未找到选中的高级图像渠道");
        if (isWorkflowMediaProtocol(profile.protocol)) {
          const args: Record<string, JsonValue> = comfyArgs ? { ...comfyArgs } : {};
          await client.submitComfyImageJob({
            source: { mode: "ADVANCED", bindingId: profile.id, origin: "LIBRARY", prompt },
            args,
            owner: "library",
            operation: makeOpId(),
          });
          if (epoch !== creationEpoch) return;
          await get().refreshWorks(client, epoch);
          if (epoch !== creationEpoch) return;
          set({ notice: "ComfyUI 生图作业已提交" });
        } else {
          const access = await client.getImageProfileAccess(profile.id);
          if (epoch !== creationEpoch) return;
          const blob = await client.generateAdvancedImage({
            profile,
            apiKey: access?.apiKey ?? "",
            prompt,
            aspectRatio: aspectRatio || profile.aspectRatio || "1:1",
          });
          if (epoch !== creationEpoch) return;
          const b64 = await blobToBase64(blob);
          if (epoch !== creationEpoch) return;
          await client.publishCreation({
            base64: b64,
            mime: inferImageMime(blob),
            source: {
              mode: "ADVANCED",
              bindingId: profile.id,
              origin: "LIBRARY",
              prompt,
            },
          });
          if (epoch !== creationEpoch) return;
          await get().refreshWorks(client, epoch);
          if (epoch !== creationEpoch) return;
          set({ notice: "图片已生成并收入创作库" });
        }
      }
    } catch (err) {
      if (epoch === creationEpoch) {
        set({ error: err instanceof Error ? err.message : String(err) });
      }
    } finally {
      if (epoch === creationEpoch) {
        set({ generatingImage: false });
      }
    }
  },

  async resumeComfyJob(client, id) {
    const epoch = creationEpoch;
    set({ error: null });
    try {
      await client.resumeComfyImageJob(id, "library");
      if (epoch !== creationEpoch) return;
      await get().refreshWorks(client, epoch);
      if (epoch !== creationEpoch) return;
      set({ notice: "已恢复 ComfyUI 作业" });
    } catch (err) {
      if (epoch === creationEpoch) {
        set({ error: err instanceof Error ? err.message : String(err) });
      }
    }
  },

  async deleteImage(client, reference) {
    const epoch = creationEpoch;
    set({ error: null });
    try {
      await client.deleteMediaImages([reference]);
      if (epoch !== creationEpoch) return;
      const oldUrl = get().blobUrls[`img:${reference}`];
      if (oldUrl) URL.revokeObjectURL(oldUrl);
      set((s) => {
        const nextBlobs = { ...s.blobUrls };
        delete nextBlobs[`img:${reference}`];
        return {
          images: s.images.filter((i) => i.reference !== reference),
          blobUrls: nextBlobs,
          notice: "已删除图片作品",
        };
      });
    } catch (err) {
      if (epoch === creationEpoch) {
        set({ error: err instanceof Error ? err.message : String(err) });
      }
    }
  },

  async submitVideo(client, profileId, rawPrompt, comfyArgs) {
    if (get().submittingVideo) return;
    const prompt = rawPrompt.trim();
    if (!profileId || (!prompt && !comfyArgs)) return;
    const epoch = creationEpoch;
    set({ submittingVideo: true, error: null, notice: null });
    try {
      await client.submitVideoTask({
        profileId,
        prompt,
        owner: "library",
        operation: makeOpId(),
        arguments: comfyArgs,
      });
      if (epoch !== creationEpoch) return;
      await get().refreshWorks(client, epoch);
      if (epoch !== creationEpoch) return;
      set({ notice: "视频任务已提交队列" });
    } catch (err) {
      if (epoch === creationEpoch) {
        set({ error: err instanceof Error ? err.message : String(err) });
      }
    } finally {
      if (epoch === creationEpoch) {
        set({ submittingVideo: false });
      }
    }
  },

  async stopVideo(client, id) {
    const epoch = creationEpoch;
    try {
      await client.stopVideoTask(id);
      if (epoch !== creationEpoch) return;
      await get().refreshWorks(client, epoch);
    } catch (err) {
      if (epoch === creationEpoch) {
        set({ error: err instanceof Error ? err.message : String(err) });
      }
    }
  },

  async resumeVideo(client, id) {
    const epoch = creationEpoch;
    try {
      await client.resumeVideoTask(id);
      if (epoch !== creationEpoch) return;
      await get().refreshWorks(client, epoch);
    } catch (err) {
      if (epoch === creationEpoch) {
        set({ error: err instanceof Error ? err.message : String(err) });
      }
    }
  },

  async deleteVideo(client, id) {
    const epoch = creationEpoch;
    try {
      await client.deleteVideoTask(id);
      if (epoch !== creationEpoch) return;
      const oldUrl = get().blobUrls[`vid:${id}`];
      if (oldUrl) URL.revokeObjectURL(oldUrl);
      set((s) => {
        const nextBlobs = { ...s.blobUrls };
        delete nextBlobs[`vid:${id}`];
        return {
          videoTasks: s.videoTasks.filter((t) => t.id !== id),
          blobUrls: nextBlobs,
          notice: "已删除视频任务",
        };
      });
    } catch (err) {
      if (epoch === creationEpoch) {
        set({ error: err instanceof Error ? err.message : String(err) });
      }
    }
  },
}));

registerNodeScopeReset(() => {
  useCreationStore.getState().resetForNodeSwitch();
});
