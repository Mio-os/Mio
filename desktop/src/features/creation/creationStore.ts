import { create } from "zustand";
import type { AdvancedImageProfile, MediaImageEntry, VideoProfile } from "@/api/configTypes";
import type { ComfyImageJob, ComfyWorkflow, ImageCreationMode, VideoTask } from "@/api/creationTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ModelInfo, Provider } from "@/api/types";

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

  loading: boolean;
  hydratedAt: number;
  generatingImage: boolean;
  submittingVideo: boolean;
  notice: string | null;
  error: string | null;

  hydrate: (client: MioBackendClient, force?: boolean) => Promise<void>;
  resetForNodeSwitch: () => void;
  refreshWorks: (client: MioBackendClient) => Promise<void>;
  ensureImageBlobUrl: (client: MioBackendClient, reference: string) => Promise<string | null>;
  ensureVideoBlobUrl: (client: MioBackendClient, taskId: string) => Promise<string | null>;
  loadVideoWorkflow: (client: MioBackendClient, profileId: string) => Promise<ComfyWorkflow | null>;
  generateImage: (
    client: MioBackendClient,
    source: ImageSourceRef,
    prompt: string,
    aspectRatio: string,
    comfyFields: Record<string, string>,
  ) => Promise<void>;
  resumeComfyJob: (client: MioBackendClient, id: string) => Promise<void>;
  deleteImage: (client: MioBackendClient, reference: string) => Promise<void>;
  submitVideo: (
    client: MioBackendClient,
    profileId: string,
    prompt: string,
    comfyFields: Record<string, string>,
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

  loading: false,
  hydratedAt: 0,
  generatingImage: false,
  submittingVideo: false,
  notice: null,
  error: null,

  clearFeedback: () => set({ notice: null, error: null }),

  resetForNodeSwitch() {
    inflightCreationHydrate = null;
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
      loading: false,
      hydratedAt: 0,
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
        set({
          imageModels: models.filter((m) => m.type === "IMAGE"),
          providers,
          imageProfiles,
          videoProfiles,
          images: [...images].sort((a, b) => (b.time || 0) - (a.time || 0)),
          comfyJobs,
          videoTasks: [...videoTasks].sort((a, b) => (b.updated || 0) - (a.updated || 0)),
          loading: false,
          hydratedAt: Date.now(),
        });
      } catch (err) {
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

  async refreshWorks(client) {
    try {
      const [images, comfyJobs, videoTasks] = await Promise.all([
        client.listMediaImages(),
        client.listComfyImageJobs(),
        client.listVideoTasks(),
      ]);
      set({
        images: [...images].sort((a, b) => (b.time || 0) - (a.time || 0)),
        comfyJobs,
        videoTasks: [...videoTasks].sort((a, b) => (b.updated || 0) - (a.updated || 0)),
      });
    } catch {
      // 静默忽略后台刷新抖动
    }
  },

  async ensureImageBlobUrl(client, reference) {
    const cached = get().blobUrls[`img:${reference}`];
    if (cached) return cached;
    try {
      const blob = await client.fetchMediaBlob(reference);
      const url = URL.createObjectURL(blob);
      set((s) => ({ blobUrls: { ...s.blobUrls, [`img:${reference}`]: url } }));
      return url;
    } catch {
      return null;
    }
  },

  async ensureVideoBlobUrl(client, taskId) {
    const cached = get().blobUrls[`vid:${taskId}`];
    if (cached) return cached;
    try {
      const blob = await client.fetchVideoBlob(taskId);
      const url = URL.createObjectURL(blob);
      set((s) => ({ blobUrls: { ...s.blobUrls, [`vid:${taskId}`]: url } }));
      return url;
    } catch {
      return null;
    }
  },

  async loadVideoWorkflow(client, profileId) {
    if (!profileId) return null;
    if (profileId in get().videoWorkflows) return get().videoWorkflows[profileId];
    const wf = await client.getVideoWorkflow(profileId).catch(() => null);
    set((s) => ({ videoWorkflows: { ...s.videoWorkflows, [profileId]: wf } }));
    return wf;
  },

  async generateImage(client, source, rawPrompt, aspectRatio, comfyFields) {
    const prompt = rawPrompt.trim();
    if (!prompt && Object.keys(comfyFields).length === 0) return;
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
        const b64 = await blobToBase64(blob);
        await client.uploadMediaImage(b64, `mio-img-${Date.now()}.png`);
        await get().refreshWorks(client);
        set({ notice: "图片已生成并收入创作库" });
      } else {
        const profile = st.imageProfiles.find((p) => p.id === source.id);
        if (!profile) throw new Error("未找到选中的高级图像渠道");
        if (profile.protocol === "COMFYUI") {
          const args: Record<string, unknown> = { ...comfyFields };
          if (prompt) args.prompt = prompt;
          await client.submitComfyImageJob({
            source: { mode: "ADVANCED", bindingId: profile.id, origin: "LIBRARY", prompt },
            args,
            owner: "library",
            operation: makeOpId(),
          });
          await get().refreshWorks(client);
          set({ notice: "ComfyUI 生图作业已提交" });
        } else {
          const access = await client.getImageProfileAccess(profile.id);
          const blob = await client.generateAdvancedImage({
            profile,
            apiKey: access?.apiKey ?? "",
            prompt,
            aspectRatio: aspectRatio || profile.aspectRatio || "1:1",
          });
          const b64 = await blobToBase64(blob);
          await client.uploadMediaImage(b64, `mio-adv-${Date.now()}.png`);
          await get().refreshWorks(client);
          set({ notice: "图片已生成并收入创作库" });
        }
      }
    } catch (err) {
      set({ error: err instanceof Error ? err.message : String(err) });
    } finally {
      set({ generatingImage: false });
    }
  },

  async resumeComfyJob(client, id) {
    set({ error: null });
    try {
      await client.resumeComfyImageJob(id, "library");
      await get().refreshWorks(client);
      set({ notice: "已恢复 ComfyUI 作业" });
    } catch (err) {
      set({ error: err instanceof Error ? err.message : String(err) });
    }
  },

  async deleteImage(client, reference) {
    set({ error: null });
    try {
      await client.deleteMediaImages([reference]);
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
      set({ error: err instanceof Error ? err.message : String(err) });
    }
  },

  async submitVideo(client, profileId, rawPrompt, comfyFields) {
    const prompt = rawPrompt.trim();
    if (!profileId || (!prompt && Object.keys(comfyFields).length === 0)) return;
    set({ submittingVideo: true, error: null, notice: null });
    try {
      const hasExtra = Object.keys(comfyFields).length > 0;
      await client.submitVideoTask({
        profileId,
        prompt,
        owner: "library",
        operation: makeOpId(),
        arguments: hasExtra ? { ...comfyFields, ...(prompt ? { prompt } : {}) } : null,
      });
      await get().refreshWorks(client);
      set({ notice: "视频任务已提交队列" });
    } catch (err) {
      set({ error: err instanceof Error ? err.message : String(err) });
    } finally {
      set({ submittingVideo: false });
    }
  },

  async stopVideo(client, id) {
    try {
      await client.stopVideoTask(id);
      await get().refreshWorks(client);
    } catch (err) {
      set({ error: err instanceof Error ? err.message : String(err) });
    }
  },

  async resumeVideo(client, id) {
    try {
      await client.resumeVideoTask(id);
      await get().refreshWorks(client);
    } catch (err) {
      set({ error: err instanceof Error ? err.message : String(err) });
    }
  },

  async deleteVideo(client, id) {
    try {
      await client.deleteVideoTask(id);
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
      set({ error: err instanceof Error ? err.message : String(err) });
    }
  },
}));
