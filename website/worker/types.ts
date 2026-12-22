export type ReleasePlatform = "android" | "windows";

export const ALLOWED_PLATFORMS: ReadonlySet<string> = new Set<ReleasePlatform>([
  "android",
  "windows",
]);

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

export interface WorkerEnv {
  ASSETS: Fetcher;
  RELEASES_BUCKET: R2Bucket;
  STATS_DB?: D1Database;
  RELEASE_PUBLISH_TOKEN?: string;
}

export const MANIFEST_OBJECT_KEY = "releases.json";

export function isValidObjectKey(key: string): boolean {
  if (!key || key.length > 240) return false;
  if (key.startsWith("/") || key.endsWith("/")) return false;
  if (key.includes("..") || key.includes("\\") || key.includes("//")) return false;
  return /^[a-zA-Z0-9._/-]+$/.test(key);
}

export function isValidSha256(value: string): boolean {
  return /^[a-f0-9]{64}$/i.test(value);
}

export function jsonResponse(
  payload: unknown,
  status = 200,
  extraHeaders?: Record<string, string>,
): Response {
  const headers = new Headers({
    "Content-Type": "application/json; charset=utf-8",
    "X-Content-Type-Options": "nosniff",
  });
  if (extraHeaders) {
    for (const [key, val] of Object.entries(extraHeaders)) {
      headers.set(key, val);
    }
  }
  return new Response(JSON.stringify(payload), { status, headers });
}
