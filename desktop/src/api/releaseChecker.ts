export type ReleasePlatform = "windows" | "android";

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

export interface ReleaseManifest {
  schemaVersion: 1;
  updatedAt: string;
  channel: "beta" | "stable";
  highlights: string[];
  artifacts: Partial<Record<ReleasePlatform, ReleaseArtifact>>;
}

export interface ReleaseCheckResult {
  status: "update_available" | "up_to_date";
  currentVersion: string;
  latestVersion: string;
  channel: "beta" | "stable";
  updatedAt: string;
  highlights: string[];
  artifact: ReleaseArtifact;
  downloadUrl: string;
  changelogUrl: string;
}

export const MIO_WEBSITE_ORIGIN = "https://mio.minestars.cn";
export const MIO_RELEASES_URL = `${MIO_WEBSITE_ORIGIN}/api/releases.json`;
export const MIO_CHANGELOG_URL = `${MIO_WEBSITE_ORIGIN}/changelog/`;
export const MIO_GUIDE_URL = `${MIO_WEBSITE_ORIGIN}/guide/`;

export function getCurrentDesktopVersion(): string {
  return typeof __MIO_APP_VERSION__ === "string" && __MIO_APP_VERSION__.trim()
    ? __MIO_APP_VERSION__.trim()
    : "0.1.0";
}

interface ParsedSemver {
  core: [number, number, number];
  prerelease: string[];
}

function parseSemver(raw: string): ParsedSemver {
  const cleaned = raw.trim().replace(/^v/i, "").split("+")[0] ?? "";
  const hyphenIdx = cleaned.indexOf("-");
  const coreStr = hyphenIdx >= 0 ? cleaned.slice(0, hyphenIdx) : cleaned;
  const preStr = hyphenIdx >= 0 ? cleaned.slice(hyphenIdx + 1) : "";

  const nums = coreStr.split(".").map((part) => {
    const n = Number.parseInt(part, 10);
    return Number.isFinite(n) && n >= 0 ? n : 0;
  });

  return {
    core: [nums[0] ?? 0, nums[1] ?? 0, nums[2] ?? 0],
    prerelease: preStr ? preStr.split(".").filter(Boolean) : [],
  };
}

/**
 * 严格按 SemVer 2.0 规则比较两个版本号：
 * 返回 >0 表示 a > b，<0 表示 a < b，0 表示相等。
 * 示例：0.0.1-beta.1 < 0.0.1-beta.10 < 0.0.1 < 0.1.0。
 */
export function compareSemver(a: string, b: string): number {
  const pa = parseSemver(a);
  const pb = parseSemver(b);

  for (let i = 0; i < 3; i += 1) {
    if (pa.core[i] !== pb.core[i]) {
      return pa.core[i] - pb.core[i];
    }
  }

  const aHasPre = pa.prerelease.length > 0;
  const bHasPre = pb.prerelease.length > 0;
  if (!aHasPre && !bHasPre) return 0;
  if (!aHasPre && bHasPre) return 1;
  if (aHasPre && !bHasPre) return -1;

  const maxLen = Math.max(pa.prerelease.length, pb.prerelease.length);
  for (let i = 0; i < maxLen; i += 1) {
    const segA = pa.prerelease[i];
    const segB = pb.prerelease[i];
    if (segA === undefined) return -1;
    if (segB === undefined) return 1;
    if (segA === segB) continue;

    const numA = /^\d+$/.test(segA) ? Number.parseInt(segA, 10) : null;
    const numB = /^\d+$/.test(segB) ? Number.parseInt(segB, 10) : null;
    if (numA !== null && numB !== null) return numA - numB;
    if (numA !== null) return -1;
    if (numB !== null) return 1;
    return segA.localeCompare(segB);
  }
  return 0;
}

export function formatReleaseBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "暂无";
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function formatReleaseDate(iso: string): string {
  if (!iso) return "暂无";
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "暂无";
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  const day = String(d.getDate()).padStart(2, "0");
  return `${y}-${m}-${day}`;
}

export async function checkMioReleaseUpdate(
  currentVersion: string,
  platform: ReleasePlatform = "windows",
  fetchImpl: typeof fetch = fetch,
): Promise<ReleaseCheckResult> {
  const controller = new AbortController();
  const timer = globalThis.setTimeout(() => controller.abort(), 10_000);
  let res: Response;
  try {
    res = await fetchImpl(MIO_RELEASES_URL, {
      method: "GET",
      headers: { Accept: "application/json" },
      cache: "no-store",
      signal: controller.signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === "AbortError") {
      throw new Error("检查更新超时，请稍后重试或手动访问官网");
    }
    throw new Error(
      `无法连接更新服务：${error instanceof Error ? error.message : String(error)}`,
    );
  } finally {
    globalThis.clearTimeout(timer);
  }

  if (!res.ok) {
    throw new Error(`更新服务返回异常状态（HTTP ${res.status}）`);
  }

  const manifest = (await res.json()) as Partial<ReleaseManifest> | null;
  if (!manifest || manifest.schemaVersion !== 1 || !manifest.artifacts) {
    throw new Error("版本清单格式无效，请稍后重试");
  }

  const artifact = manifest.artifacts[platform];
  if (!artifact || !artifact.version || !artifact.downloadPath) {
    throw new Error(`官网暂未发布 ${platform} 平台的安装包`);
  }

  const hasUpdate = compareSemver(artifact.version, currentVersion) > 0;
  const downloadUrl = artifact.downloadPath.startsWith("http")
    ? artifact.downloadPath
    : `${MIO_WEBSITE_ORIGIN}/download/latest/${platform}`;

  return {
    status: hasUpdate ? "update_available" : "up_to_date",
    currentVersion,
    latestVersion: artifact.version,
    channel: manifest.channel === "stable" ? "stable" : "beta",
    updatedAt: manifest.updatedAt || artifact.publishedAt || "",
    highlights: Array.isArray(manifest.highlights) ? manifest.highlights : [],
    artifact,
    downloadUrl,
    changelogUrl: MIO_CHANGELOG_URL,
  };
}
