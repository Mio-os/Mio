export type ReleasePlatform = "android" | "windows";

export interface ReleaseArtifact {
  platform: ReleasePlatform;
  label: string;
  arch: string;
  version: string;
  fileName: string;
  objectKey: string;
  sizeBytes: number;
  sha256: string;
  publishedAt: string;
  minSystem: string;
  commit?: string;
  downloadPath: string;
}

export interface ReleaseHistoryEntry {
  id: string;
  publishedAt: string;
  channel: "beta" | "stable";
  highlights: string[];
  artifacts: Partial<Record<ReleasePlatform, ReleaseArtifact>>;
}

export interface ReleaseManifest {
  schemaVersion: 1;
  updatedAt: string;
  channel: "beta" | "stable";
  highlights: string[];
  artifacts: Partial<Record<ReleasePlatform, ReleaseArtifact>>;
  history?: ReleaseHistoryEntry[];
}

export const FALLBACK_MANIFEST: ReleaseManifest = {
  schemaVersion: 1,
  updatedAt: "2026-12-21T15:01:27Z",
  channel: "beta",
  highlights: [
    "全平台唯一 Rust 无头真核（Android 主进程直嵌 libmio_ffi.so · Windows 便携版内置 mio-server-rs）",
    "97 件内置工具 + OS 原生沙箱隔离（AppContainer / Landlock / PRoot）与高危命令两步审批",
    "本地 FTS5 + 向量混合知识库、因果长期记忆与 162K 三层上下文漏斗，全部数据本地加密留存",
  ],
  artifacts: {
    android: {
      platform: "android",
      label: "Android 客户端",
      arch: "ARM64 (arm64-v8a)",
      version: "0.0.1-beta.1",
      fileName: "Mio-0.0.1-beta.1-arm64.apk",
      objectKey: "android/0.0.1-beta.1/a761ba62/Mio-0.0.1-beta.1-arm64.apk",
      sizeBytes: 20067334,
      sha256: "a761ba62d38600234ca5405d453d26d3897d6c8c293d641587582e259f1f296f",
      publishedAt: "2026-12-21T15:01:27Z",
      minSystem: "Android 8.0+",
      commit: "c3ff5bf9e",
      downloadPath: "/download/latest/android",
    },
    windows: {
      platform: "windows",
      label: "Windows 绿色便携版",
      arch: "Windows x64",
      version: "0.1.0",
      fileName: "Mio-Portable-0.1.0-win-x64.zip",
      objectKey: "windows/0.1.0/7e752faf/Mio-Portable-0.1.0-win-x64.zip",
      sizeBytes: 11189129,
      sha256: "7e752fafabbb22ba8fc382a61568fb77411cc42e71607c4e53460cff6c5597dd",
      publishedAt: "2026-12-21T13:22:43Z",
      minSystem: "Windows 10 / 11 (64 位)",
      commit: "46f7f3528",
      downloadPath: "/download/latest/windows",
    },
  },
};

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "暂无";
  const mb = bytes / (1024 * 1024);
  return `${mb.toFixed(1)} MB`;
}

export function formatDate(iso: string): string {
  if (!iso) return "暂无";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "暂无";
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, "0");
  const d = String(date.getDate()).padStart(2, "0");
  return `${y}-${m}-${d}`;
}

export function detectVisitorPlatform(): ReleasePlatform | "other" {
  const ua = navigator.userAgent || "";
  if (/android/i.test(ua)) return "android";
  if (/windows/i.test(ua)) return "windows";
  return "other";
}
