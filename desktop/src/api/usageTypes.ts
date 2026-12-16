import type { ImageCreationSource } from "./creationTypes";

/**
 * 统计、存储、备份、媒体、日志与后台作业域 DTO（由 `configTypes.ts` 统一 re-export）。
 */

export interface UsageMetrics {
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  userMessages: number;
  assistantMessages: number;
  requestCount: number;
  modelTimeMs: number;
  toolTimeMs: number;
  ttftSumMs: number;
  ttftCount: number;
}

export interface ModelUsageSummary {
  modelWireId: string;
  displayName: string;
  providerType: string;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  assistantMessages: number;
  requestCount: number;
  modelTimeMs: number;
}

export interface DailyUsagePoint {
  day: string;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  userMessages: number;
  assistantMessages: number;
  requestCount: number;
}

export interface AssistantUsageSummary {
  assistantId: string;
  name: string;
  avatar?: string;
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  userMessages: number;
  assistantMessages: number;
  requestCount: number;
  sessionCount: number;
}

export interface NodeUsageProfile {
  firstUsedAt: number;
  activeDays: number;
  totalSessionsCreated: number;
  currentMainSessions: number;
  currentSubagentSessions: number;
  assistantCount: number;
  modelCount: number;
  providerCount: number;
}

export interface UsageStats {
  today: UsageMetrics;
  last7Days: UsageMetrics;
  last30Days: UsageMetrics;
  total: UsageMetrics;
  dailySeries?: DailyUsagePoint[];
  byAssistant?: AssistantUsageSummary[];
  byAssistantToday?: AssistantUsageSummary[];
  byAssistant7d?: AssistantUsageSummary[];
  byAssistant30d?: AssistantUsageSummary[];
  byModel: ModelUsageSummary[];
  byModelToday: ModelUsageSummary[];
  byModel7d: ModelUsageSummary[];
  byModel30d: ModelUsageSummary[];
  nodeProfile?: NodeUsageProfile | null;
}

export interface StorageStats {
  textBytes: number;
  imageBytes: number;
  documentBytes: number;
  textCharCount: number;
  imageCount: number;
  documentCount: number;
}

export interface BackupSectionEstimate {
  name: string;
  bytes: number;
  fileCount: number;
}

export interface DataBackupEstimate {
  totalBytes: number;
  sections: BackupSectionEstimate[];
}

export interface DataBackupResult {
  type: "exported" | "needs_restart" | "failed" | string;
  bytes?: number;
  message?: string | null;
}

export interface OrphanCategoryReport {
  category: string;
  itemCount: number;
  bytes: number;
}

export interface OrphanScanReport {
  categories: OrphanCategoryReport[];
  scannedAt: number;
}

export interface OrphanCleanResult {
  deletedItems: number;
  freedBytes: number;
}

export interface MediaImageEntry {
  reference: string;
  time?: number | null;
  width?: number | null;
  height?: number | null;
  creation?: ImageCreationSource | null;
}

export interface GalleryImageStorage {
  count: number;
  localBytes: number;
}

export interface NetworkLogEntry {
  id: string;
  timestamp: number;
  method: string;
  url: string;
  requestHeaders: Record<string, string>;
  requestBodyBytes?: number | null;
  responseCode?: number | null;
  responseHeaders: Record<string, string>;
  responseBody?: string | null;
  responseBodyTruncated: boolean;
  responseBodyBytes: number;
  responseBodyDone: boolean;
  responseBodyStatus: string;
  responseBodyError?: string | null;
  runId?: string | null;
  sessionId?: string | null;
  durationMs?: number | null;
  error?: string | null;
}

export interface SessionLogRecord {
  seq?: number;
  ts?: number;
  timestamp?: number;
  sessionId?: string;
  kind?: string;
  type?: string;
  summary?: string;
  detail?: string;
  payload?: Record<string, unknown>;
  [key: string]: unknown;
}

export interface BackgroundJobArtifact {
  kind?: string;
  uri?: string;
  label?: string;
}

export interface BackgroundJobSnapshot {
  id: string;
  envId?: string;
  sessionId?: string | null;
  kind?: string;
  title?: string;
  command?: string;
  summary?: string;
  state: string;
  exit?: number | null;
  error?: string | null;
  startedAt?: number;
  finishedAt?: number | null;
  cancelAction?: string;
  artifacts?: Array<string | BackgroundJobArtifact>;
}

export interface ActiveBackgroundRun {
  runId: string;
  sessionId: string;
  title: string;
  startedAt: number;
}

export interface StoredDocumentInfo {
  url: string;
  name: string;
  sizeBytes: number;
  lastModified: number;
}
