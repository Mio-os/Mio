import type {
  AdvancedImageGenRequest,
  ComfyImageJob,
  ComfyImageJobSubmitRequest,
  ComfyWorkflow,
  ConnectR2Request,
  MediaSettingsDto,
  MediaUploadResult,
  PublishCreationRequest,
  SimpleImageGenRequest,
  VideoSubmitRequest,
  VideoTask,
} from "./creationTypes";
import type {
  ActiveBackgroundRun,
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
  StoredDocumentInfo,
  UsageStats,
} from "./configTypes";
import { dispatchFlowSseFrame, type FlowSnapshot, type FlowStreamHandlers } from "./flowTypes";
import { HttpMioP1OpsClient } from "./httpMioP1Ops";
import type {
  ChatMessagePart,
  ChatSession,
  PendingMessageItem,
  SessionBranchResponse,
  SessionPermissionState,
  TodoItemInfo,
} from "./types";

const enc = encodeURIComponent;

/**
 * 桌面端 HTTP 总插座的运维/创作/观测分片（用量、备份、清理、媒体、生图/视频、日志与活体探针），
 * 供 `HttpMioClient` 继承聚合，保持单文件结构紧凑清晰。
 */
export class HttpMioMediaOpsClient extends HttpMioP1OpsClient {
  constructor(baseUrl: string, token: string) {
    super(baseUrl, token);
  }

  // ── 13. 用量、数据备份、存储清理与媒体中转 ──
  getUsageStats = (): Promise<UsageStats | null> => {
    const rawOffset = -new Date().getTimezoneOffset();
    const tzOffsetMinutes = rawOffset === 0 ? 0 : rawOffset;
    return this.http.getOptionalJson<UsageStats | null>(
      `/stats/usage?tzOffsetMinutes=${tzOffsetMinutes}`,
      null,
    );
  };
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
  publishCreation = (req: PublishCreationRequest): Promise<MediaUploadResult> =>
    this.http.requestJson("POST", "/media/creations", {
      base64: req.base64,
      mime: req.mime || "image/png",
      source: req.source,
    });
  deleteMediaImages = async (ids: string[]): Promise<number> => {
    const res = await this.http.requestJson<{ value?: number }>("POST", "/media/images/delete", {
      ids,
    });
    return res.value ?? 0;
  };
  getMediaSettings = (): Promise<MediaSettingsDto> =>
    this.http.getOptionalJson<MediaSettingsDto>("/media/settings", {
      cloudOutput: false,
      r2Endpoint: "",
      r2Bucket: "",
      connected: false,
    });
  connectMediaR2 = (req: ConnectR2Request): Promise<MediaSettingsDto> =>
    this.http.requestJson("PUT", "/media/settings/r2", req);
  testMediaR2 = async (): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>("POST", "/media/settings/test", {});
    return Boolean(res?.ok);
  };
  setMediaCloudOutput = (enabled: boolean): Promise<MediaSettingsDto> =>
    this.http.requestJson("PATCH", "/media/settings/cloud-output", { enabled });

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
    this.http.requestJson("GET", `/sessions?parentSessionId=${enc(parentSessionId)}`);
  listRuns = (): Promise<
    Array<{ runId: string; sessionId: string; state: string; failureCode?: string | null }>
  > => this.http.getOptionalJson("/runs", []);
  listBackgroundJobs = (): Promise<BackgroundJobSnapshot[]> =>
    this.http.requestJson("GET", "/background-jobs");
  readBackgroundJobOutput = async (jobId: string): Promise<string> => {
    const res = await this.http.requestJson<{ output?: string }>(
      "GET",
      `/background-jobs/${enc(jobId)}/output`,
    );
    return res.output ?? "";
  };
  cancelBackgroundJob = async (jobId: string): Promise<void> => {
    await this.http.requestJson("POST", `/background-jobs/${enc(jobId)}/cancel`, {});
  };
  listActiveAutomations = (): Promise<ActiveBackgroundRun[]> =>
    this.http.requestJson("GET", "/runs/active-automations");

  // ── 15. 消息编辑/分支/重置/展开、运行中排队、待办与文档附件 ──
  cancelSessionPermission = (
    sid: string,
    challengeId: string,
  ): Promise<SessionPermissionState> =>
    this.http.requestJson("POST", `/sessions/${enc(sid)}/permission/cancel`, { challengeId });
  branchSession = (sid: string): Promise<SessionBranchResponse> =>
    this.http.requestJson("POST", `/sessions/${enc(sid)}/branch`, {});
  editMessage = async (sid: string, messageId: string, text: string): Promise<void> => {
    await this.http.requestJson("POST", `/sessions/${enc(sid)}/edit`, { messageId, text });
  };
  resetAfterMessage = async (messageId: string): Promise<void> => {
    await this.http.requestJson("POST", `/messages/${enc(messageId)}/reset-after`, {});
  };
  unfoldSummary = async (summaryId: string): Promise<void> => {
    await this.http.requestJson("POST", "/messages/unfold-summary", { summaryId });
  };
  enqueueMessage = async (sid: string, parts: ChatMessagePart[]): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "POST",
      `/sessions/${enc(sid)}/enqueue`,
      { parts },
    );
    return Boolean(res?.ok);
  };
  listPendingMessages = (sid: string): Promise<PendingMessageItem[]> =>
    this.http.getOptionalJson(`/sessions/${enc(sid)}/pending`, []);
  stopAndSendPending = async (
    sid: string,
    expectedRunId: string,
    pendingId: string,
  ): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "POST",
      `/sessions/${enc(sid)}/pending/stop-and-send`,
      { expectedRunId, pendingId },
    );
    return Boolean(res?.ok);
  };
  promotePending = async (sid: string, pendingId: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "POST",
      `/sessions/${enc(sid)}/pending/${enc(pendingId)}/promote`,
      {},
    );
    return Boolean(res?.ok);
  };
  deletePending = async (sid: string, pendingId: string): Promise<boolean> => {
    const res = await this.http.requestJson<{ ok?: boolean }>(
      "DELETE",
      `/sessions/${enc(sid)}/pending/${enc(pendingId)}`,
    );
    return Boolean(res?.ok);
  };
  listTodos = (sid: string): Promise<TodoItemInfo[]> =>
    this.http.getOptionalJson(`/sessions/${enc(sid)}/todos`, []);
  uploadAttachmentDocument = (file: Blob, fileName: string): Promise<StoredDocumentInfo> =>
    this.http.postBinaryJson(
      `/attachments/documents/upload?name=${enc(fileName || "file.bin")}`,
      file,
    );
  listAttachmentDocuments = (): Promise<StoredDocumentInfo[]> =>
    this.http.getOptionalJson("/attachments/documents", []);
}
