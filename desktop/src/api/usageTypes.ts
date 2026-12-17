import type * as Generated from "./generated/mioModel.generated";

/**
 * 统计、存储、备份、媒体、日志与后台作业域 DTO（由 `configTypes.ts` 统一 re-export）。
 * 全部线协议类型均由 Rust `core-rs/crates/mio-model` 单源自动生成，严禁手工重复抄写。
 */

export type {
  AssistantUsageSummary,
  BackupSectionEstimate,
  DailyUsagePoint,
  DataBackupEstimate,
  DataBackupResult,
  ModelUsageSummary,
  NetworkLogEntry,
  StorageStats,
  UsageMetrics,
  UsageStats,
} from "./generated/mioModel.generated";

export type NodeUsageProfile = Generated.UsageNodeProfile;
export type OrphanCategoryReport = Generated.OrphanCategoryReportDto;
export type OrphanScanReport = Generated.OrphanScanReportDto;
export type OrphanCleanResult = Generated.OrphanCleanResultDto;
export type MediaImageEntry = Generated.MediaImageEntryDto;
export type GalleryImageStorage = Generated.GalleryImageStorageDto;
export type BackgroundJobArtifact = Generated.JobArtifactDto;
export type BackgroundJobSnapshot = Generated.BackgroundJobSnapshotDto;
export type ActiveBackgroundRun = Generated.ActiveBackgroundRunDto;
export type StoredDocumentInfo = Generated.StoredDocumentDto;

/** 前端通用 JSONL 会话日志查看器宽泛条目（非固定 Rust 结构体）。 */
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
