import type {
  AdvancedImageGenRequest,
  ComfyImageJob,
  ComfyImageJobSubmitRequest,
  ComfyWorkflow,
  MediaUploadResult,
  SimpleImageGenRequest,
  VideoSubmitRequest,
  VideoTask,
} from "./creationTypes";
import type {
  BackgroundJobSnapshot,
  DataBackupEstimate,
  DataBackupResult,
  GalleryImageStorage,
  MediaImageEntry,
  NetworkLogEntry,
  OrphanCleanResult,
  OrphanScanReport,
  SessionLogRecord,
  StorageStats,
  UsageStats,
} from "./configTypes";
import { dispatchFlowSseFrame, type FlowSnapshot, type FlowStreamHandlers } from "./flowTypes";
import { HttpTransport } from "./httpTransport";
import type { ChatSession } from "./types";

const enc = encodeURIComponent;

/**
 * 桌面端 HTTP 总插座的运维/创作/观测分片（用量、备份、清理、媒体、生图/视频、日志与活体探针），
 * 供 `HttpMioClient` 继承聚合，保持单文件结构紧凑清晰。
 */
export class HttpMioMediaOpsClient {
  protected readonly http: HttpTransport;

  constructor(baseUrl: string, token: string) {
    this.http = new HttpTransport(baseUrl, token);
  }

  // ── 13. 用量、数据备份、存储清理与媒体中转 ──
  getUsageStats = (): Promise<UsageStats | null> =>
    this.http.getOptionalJson<UsageStats | null>("/stats/usage", null);
  getStorageStats = (): Promise<StorageStats | null> =>
    this.http.getOptionalJson<StorageStats | null>("/stats/storage", null);
  estimateBackup = (): Promise<DataBackupEstimate | null> =>
    this.http.getOptionalJson<DataBackupEstimate | null>("/backup/estimate", null);
  exportBackupZip = (): Promise<Blob> => this.http.postDownloadBlob("/backup/export");
  importBackupZip = (file: Blob): Promise<DataBackupResult> =>
    this.http.postBinaryJson<DataBackupResult>("/backup/import", file);
  scanStorageOrphans = (): Promise<OrphanScanReport | null> =>
    this.http.getOptionalJson<OrphanScanReport | null>("/storage/cleaner/scan", null);
  cleanStorageOrphans = (categories: string[] = []): Promise<OrphanCleanResult> =>
    this.http.requestJson("POST", "/storage/cleaner/clean", { categories });
  listMediaImages = (): Promise<MediaImageEntry[]> =>
    this.http.getOptionalJson("/media/images", []);
  getMediaImageStorage = (): Promise<GalleryImageStorage | null> =>
    this.http.getOptionalJson<GalleryImageStorage | null>("/media/images/storage", null);
  fetchMediaBlob = (reference: string): Promise<Blob> =>
    this.http.getBlob(`/media/content?ref=${enc(reference)}`);
  uploadMediaImage = (base64: string, name = "creation.png"): Promise<MediaUploadResult> =>
    this.http.requestJson("POST", "/media/upload", { base64, name });
  deleteMediaImages = async (ids: string[]): Promise<number> => {
    const res = await this.http.requestJson<{ value?: number }>("POST", "/media/images/delete", {
      ids,
    });
    return res.value ?? 0;
  };

  // ── 13.5 创作库（生图 / ComfyUI / 视频） ──
  generateSimpleImage = (req: SimpleImageGenRequest): Promise<Blob> =>
    this.http.postJsonBlob("/creation/image/simple", req);
  generateAdvancedImage = (req: AdvancedImageGenRequest): Promise<Blob> =>
    this.http.postJsonBlob("/creation/image/advanced", req);
  listComfyImageJobs = (): Promise<ComfyImageJob[]> =>
    this.http.getOptionalJson("/creation/comfy/jobs", []);
  submitComfyImageJob = (req: ComfyImageJobSubmitRequest): Promise<ComfyImageJob> =>
    this.http.requestJson("POST", "/creation/comfy/jobs/submit", req);
  resumeComfyImageJob = async (id: string, owner = "library"): Promise<void> => {
    await this.http.requestJson(
      "POST",
      `/creation/comfy/jobs/${enc(id)}/resume?owner=${enc(owner)}`,
      {},
    );
  };
  listVideoTasks = (): Promise<VideoTask[]> =>
    this.http.getOptionalJson("/creation/videos", []);
  getVideoWorkflow = (profileId: string): Promise<ComfyWorkflow | null> =>
    this.http.getOptionalJson<ComfyWorkflow | null>(
      `/creation/videos/profiles/${enc(profileId)}/workflow`,
      null,
    );
  submitVideoTask = (req: VideoSubmitRequest): Promise<VideoTask> =>
    this.http.requestJson("POST", "/creation/videos/submit", req);
  stopVideoTask = async (id: string): Promise<void> => {
    await this.http.requestJson("POST", `/creation/videos/${enc(id)}/stop`, {});
  };
  resumeVideoTask = async (id: string): Promise<void> => {
    await this.http.requestJson("POST", `/creation/videos/${enc(id)}/resume`, {});
  };
  deleteVideoTask = async (id: string): Promise<void> => {
    await this.http.requestJson("DELETE", `/creation/videos/${enc(id)}`);
  };
  fetchVideoBlob = (id: string): Promise<Blob> =>
    this.http.getBlob(`/creation/videos/${enc(id)}/file`);

  // ── 14. 调试、活体流探针与后台中心 ──
  listNetworkLogs = (): Promise<NetworkLogEntry[]> =>
    this.http.getOptionalJson("/network-logs", []);
  clearNetworkLogs = async (): Promise<void> => {
    await this.http.requestJson("DELETE", "/network-logs");
  };
  readSessionLogs = (sessionId: string): Promise<SessionLogRecord[]> =>
    this.http.getOptionalJson(`/session-logs/${enc(sessionId)}?limit=1000`, []);
  getPromptSnapshot = async (hash: string): Promise<string | null> => {
    const res = await this.http.getOptionalJson<{ value?: string } | null>(
      `/session-logs/snapshots/${enc(hash)}`,
      null,
    );
    return res?.value ?? null;
  };
  getFlowSnapshot = (sessionId?: string | null): Promise<FlowSnapshot | null> => {
    const q = sessionId ? `?sessionId=${enc(sessionId)}` : "";
    return this.http.getOptionalJson<FlowSnapshot | null>(`/flow/snapshot${q}`, null);
  };
  subscribeFlowStream = (sessionId: string | null, handlers: FlowStreamHandlers): (() => void) => {
    const q = sessionId ? `?sessionId=${enc(sessionId)}` : "";
    return this.http.subscribeNamedSse(
      `/flow/stream${q}`,
      (eventName, data) => dispatchFlowSseFrame(eventName, data, handlers),
      (err) => handlers.onError?.(err),
    );
  };
  listSubagentSessions = (parentSessionId: string): Promise<ChatSession[]> =>
    this.http.getOptionalJson(`/sessions?parentSessionId=${enc(parentSessionId)}`, []);
  listBackgroundJobs = (): Promise<BackgroundJobSnapshot[]> =>
    this.http.getOptionalJson("/background-jobs", []);
  cancelBackgroundJob = async (jobId: string): Promise<void> => {
    await this.http.requestJson("POST", `/background-jobs/${enc(jobId)}/cancel`, {});
  };
}
