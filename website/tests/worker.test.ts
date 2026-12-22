import { describe, expect, it } from "vitest";
import worker from "../worker/index";
import type { ReleaseManifest, WorkerEnv } from "../worker/types";

class InMemoryR2Bucket {
  private readonly store = new Map<
    string,
    {
      bytes: Uint8Array;
      httpMetadata?: R2HTTPMetadata;
      customMetadata?: Record<string, string>;
      etag: string;
    }
  >();

  async get(key: string, options?: R2GetOptions): Promise<R2ObjectBody | null> {
    const entry = this.store.get(key);
    if (!entry) return null;
    let slice = entry.bytes;
    if (options && "range" in options && options.range && typeof options.range === "object" && "offset" in options.range) {
      const start = options.range.offset ?? 0;
      const len = options.range.length ?? entry.bytes.byteLength - start;
      slice = entry.bytes.slice(start, start + len);
    }
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(slice);
        controller.close();
      },
    });
    return {
      key,
      size: entry.bytes.byteLength,
      etag: entry.etag,
      httpEtag: `"${entry.etag}"`,
      httpMetadata: entry.httpMetadata,
      customMetadata: entry.customMetadata,
      body: stream,
      writeHttpMetadata(headers: Headers) {
        if (entry.httpMetadata?.contentType) {
          headers.set("Content-Type", entry.httpMetadata.contentType);
        }
      },
      async json<T>() {
        return JSON.parse(new TextDecoder().decode(slice)) as T;
      },
      async text() {
        return new TextDecoder().decode(slice);
      },
    } as unknown as R2ObjectBody;
  }

  async head(key: string): Promise<R2Object | null> {
    const entry = this.store.get(key);
    if (!entry) return null;
    return {
      key,
      size: entry.bytes.byteLength,
      etag: entry.etag,
      httpEtag: `"${entry.etag}"`,
      httpMetadata: entry.httpMetadata,
      customMetadata: entry.customMetadata,
      writeHttpMetadata(headers: Headers) {
        if (entry.httpMetadata?.contentType) {
          headers.set("Content-Type", entry.httpMetadata.contentType);
        }
      },
    } as unknown as R2Object;
  }

  async put(
    key: string,
    value: ReadableStream | ArrayBuffer | ArrayBufferView | string | null,
    options?: R2PutOptions,
  ): Promise<R2Object> {
    let bytes: Uint8Array;
    if (typeof value === "string") {
      bytes = new TextEncoder().encode(value);
    } else if (value instanceof ReadableStream) {
      const buf = await new Response(value).arrayBuffer();
      bytes = new Uint8Array(buf);
    } else if (value instanceof ArrayBuffer) {
      bytes = new Uint8Array(value);
    } else if (ArrayBuffer.isView(value)) {
      bytes = new Uint8Array(value.buffer, value.byteOffset, value.byteLength);
    } else {
      bytes = new Uint8Array();
    }
    const etag = `etag-${bytes.byteLength}`;
    this.store.set(key, {
      bytes,
      httpMetadata: options?.httpMetadata as R2HTTPMetadata | undefined,
      customMetadata: options?.customMetadata,
      etag,
    });
    return { key, size: bytes.byteLength, etag } as unknown as R2Object;
  }
}

class InMemoryD1Database {
  private readonly rows = new Map<string, { day: string; platform: string; version: string; count: number }>();

  prepare(query: string) {
    const db = this;
    return {
      bind(...params: unknown[]) {
        return {
          async run() {
            if (query.includes("INSERT INTO download_stats")) {
              const [day, platform, version] = params as [string, string, string];
              const key = `${day}|${platform}|${version}`;
              const existing = db.rows.get(key);
              if (existing) {
                existing.count += 1;
              } else {
                db.rows.set(key, { day, platform, version, count: 1 });
              }
            }
            return { success: true };
          },
          async all<T>() {
            const sinceDay = String(params[0] ?? "");
            const results = Array.from(db.rows.values()).filter((r) => r.day >= sinceDay);
            return { success: true, results: results as unknown as T[] };
          },
        };
      },
    };
  }
}

function createEnv(token?: string, withStatsDb = true): WorkerEnv {
  const bucket = new InMemoryR2Bucket();
  const statsDb = withStatsDb ? new InMemoryD1Database() : undefined;
  const assets = {
    async fetch(req: Request | string) {
      const urlStr = typeof req === "string" ? req : req.url;
      return new Response(`asset:${new URL(urlStr).pathname}`, {
        status: 200,
        headers: { "Content-Type": "text/html; charset=utf-8" },
      });
    },
  } as unknown as Fetcher;

  return {
    ASSETS: assets,
    RELEASES_BUCKET: bucket as unknown as R2Bucket,
    STATS_DB: statsDb as unknown as D1Database | undefined,
    RELEASE_PUBLISH_TOKEN: token,
  };
}

const VALID_SHA = "a".repeat(64);
const VALID_TOKEN = "mio-release-secret-token-for-unit-test-only-12345";

describe("Mio Website Worker", () => {
  it("returns health check and empty manifest when R2 has no manifest yet", async () => {
    const env = createEnv(VALID_TOKEN);
    const health = await worker.fetch(new Request("https://mio.minestars.cn/api/health"), env);
    expect(health.status).toBe(200);
    expect(await health.json()).toMatchObject({ ok: true, service: "mio-website" });

    const manifestRes = await worker.fetch(new Request("https://mio.minestars.cn/api/releases.json"), env);
    expect(manifestRes.status).toBe(200);
    expect(await manifestRes.json()).toMatchObject({ schemaVersion: 1, artifacts: {} });
  });

  it("blocks unauthorized publish requests and fails closed when secret is unset", async () => {
    const noSecretEnv = createEnv(undefined);
    const res503 = await worker.fetch(
      new Request("https://mio.minestars.cn/api/publish/files/android/test.apk", {
        method: "PUT",
        headers: { Authorization: `Bearer ${VALID_TOKEN}` },
        body: "abc",
      }),
      noSecretEnv,
    );
    expect(res503.status).toBe(503);

    const env = createEnv(VALID_TOKEN);
    const res401 = await worker.fetch(
      new Request("https://mio.minestars.cn/api/publish/files/android/test.apk", {
        method: "PUT",
        headers: { Authorization: "Bearer wrong-token" },
        body: "abc",
      }),
      env,
    );
    expect(res401.status).toBe(401);
  });

  it("uploads artifacts, validates manifest against R2, and streams downloads with Range support", async () => {
    const env = createEnv(VALID_TOKEN);
    const payload = "0123456789ABCDEF";
    const objectKey = "android/0.0.1-beta.1/aaaaaaaa/Mio-0.0.1-beta.1-arm64.apk";

    const up = await worker.fetch(
      new Request(`https://mio.minestars.cn/api/publish/files/${objectKey}`, {
        method: "PUT",
        headers: {
          Authorization: `Bearer ${VALID_TOKEN}`,
          "Content-Type": "application/vnd.android.package-archive",
          "X-Expected-Sha256": VALID_SHA,
        },
        body: payload,
      }),
      env,
    );
    expect(up.status).toBe(200);

    const manifest: ReleaseManifest = {
      schemaVersion: 1,
      updatedAt: "2026-12-22T00:00:00Z",
      channel: "beta",
      highlights: ["Rust 单核直嵌"],
      artifacts: {
        android: {
          platform: "android",
          label: "Android 客户端",
          arch: "ARM64",
          version: "0.0.1-beta.1",
          fileName: "Mio-0.0.1-beta.1-arm64.apk",
          objectKey,
          sizeBytes: payload.length,
          sha256: VALID_SHA,
          publishedAt: "2026-12-21T15:00:00Z",
          minSystem: "Android 8.0+",
          downloadPath: `/download/files/${objectKey}`,
        },
      },
    };

    const mUp = await worker.fetch(
      new Request("https://mio.minestars.cn/api/publish/manifest", {
        method: "PUT",
        headers: {
          Authorization: `Bearer ${VALID_TOKEN}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify(manifest),
      }),
      env,
    );
    expect(mUp.status).toBe(200);

    // Latest redirect
    const latest = await worker.fetch(
      new Request("https://mio.minestars.cn/download/latest/android"),
      env,
    );
    expect(latest.status).toBe(302);
    expect(latest.headers.get("Location")).toBe(`/download/files/${objectKey}`);

    // Byte range download
    const partial = await worker.fetch(
      new Request(`https://mio.minestars.cn/download/files/${objectKey}`, {
        headers: { Range: "bytes=4-9" },
      }),
      env,
    );
    expect(partial.status).toBe(206);
    expect(partial.headers.get("Content-Range")).toBe("bytes 4-9/16");
    expect(await partial.text()).toBe("456789");

    // Path traversal blocked
    const bad = await worker.fetch(
      new Request("https://mio.minestars.cn/download/files/..%2Fsecrets.txt"),
      env,
    );
    expect(bad.status).toBe(400);
  });

  it("rejects manifest referencing missing R2 objects", async () => {
    const env = createEnv(VALID_TOKEN);
    const badManifest: ReleaseManifest = {
      schemaVersion: 1,
      updatedAt: "2026-12-22T00:00:00Z",
      channel: "beta",
      highlights: [],
      artifacts: {
        windows: {
          platform: "windows",
          label: "Windows",
          arch: "x64",
          version: "0.1.0",
          fileName: "Mio.zip",
          objectKey: "windows/0.1.0/missing.zip",
          sizeBytes: 123,
          sha256: VALID_SHA,
          publishedAt: "2026-12-21T00:00:00Z",
          minSystem: "Windows 10+",
          downloadPath: "/download/files/windows/0.1.0/missing.zip",
        },
      },
    };
    const res = await worker.fetch(
      new Request("https://mio.minestars.cn/api/publish/manifest", {
        method: "PUT",
        headers: {
          Authorization: `Bearer ${VALID_TOKEN}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify(badManifest),
      }),
      env,
    );
    expect(res.status).toBe(409);
  });

  it("exposes public CORS headers on /api/releases.json and /api/health", async () => {
    const env = createEnv(VALID_TOKEN);
    const optRes = await worker.fetch(
      new Request("https://mio.minestars.cn/api/releases.json", { method: "OPTIONS" }),
      env,
    );
    expect(optRes.status).toBe(204);
    expect(optRes.headers.get("Access-Control-Allow-Origin")).toBe("*");

    const relRes = await worker.fetch(
      new Request("https://mio.minestars.cn/api/releases.json"),
      env,
    );
    expect(relRes.status).toBe(200);
    expect(relRes.headers.get("Access-Control-Allow-Origin")).toBe("*");
  });

  it("records anonymous D1 download stats only for actual download starts and serves authenticated /api/stats", async () => {
    const env = createEnv(VALID_TOKEN);
    const androidKey = "android/0.0.1-beta.1/aaaaaaaa/Mio-0.0.1-beta.1-arm64.apk";
    const winKey = "windows/0.1.0/bbbbbbbb/Mio-Portable-0.1.0-win-x64.zip";

    await worker.fetch(
      new Request(`https://mio.minestars.cn/api/publish/files/${androidKey}`, {
        method: "PUT",
        headers: { Authorization: `Bearer ${VALID_TOKEN}` },
        body: "0123456789ABCDEF",
      }),
      env,
    );
    await worker.fetch(
      new Request(`https://mio.minestars.cn/api/publish/files/${winKey}`, {
        method: "PUT",
        headers: { Authorization: `Bearer ${VALID_TOKEN}` },
        body: "WINZIPDATA123456",
      }),
      env,
    );

    // 1) Full GET counts (+1 android)
    const full = await worker.fetch(new Request(`https://mio.minestars.cn/download/files/${androidKey}`), env);
    expect(full.status).toBe(200);

    // 2) Range starting at 0 counts (+1 android)
    const rangeStart = await worker.fetch(
      new Request(`https://mio.minestars.cn/download/files/${androidKey}`, {
        headers: { Range: "bytes=0-3" },
      }),
      env,
    );
    expect(rangeStart.status).toBe(206);

    // 3) Mid-range resume does NOT count
    const rangeMid = await worker.fetch(
      new Request(`https://mio.minestars.cn/download/files/${androidKey}`, {
        headers: { Range: "bytes=4-9" },
      }),
      env,
    );
    expect(rangeMid.status).toBe(206);

    // 4) HEAD request does NOT count
    const headRes = await worker.fetch(
      new Request(`https://mio.minestars.cn/download/files/${androidKey}`, { method: "HEAD" }),
      env,
    );
    expect(headRes.status).toBe(200);

    // 5) Windows full GET counts (+1 windows)
    const winGet = await worker.fetch(new Request(`https://mio.minestars.cn/download/files/${winKey}`), env);
    expect(winGet.status).toBe(200);

    // Unauthenticated /api/stats -> 401
    const unauthStats = await worker.fetch(new Request("https://mio.minestars.cn/api/stats"), env);
    expect(unauthStats.status).toBe(401);

    // Authenticated /api/stats -> accurate totals
    const statsRes = await worker.fetch(
      new Request("https://mio.minestars.cn/api/stats?days=7", {
        headers: { Authorization: `Bearer ${VALID_TOKEN}` },
      }),
      env,
    );
    expect(statsRes.status).toBe(200);
    expect(statsRes.headers.get("Cache-Control")).toBe("no-store");
    const stats = (await statsRes.json()) as {
      ok: boolean;
      windowDays: number;
      totalDownloads: number;
      byPlatform: Record<string, number>;
      byVersion: Array<{ platform: string; version: string; count: number }>;
      daily: Array<{ day: string; total: number; windows: number; android: number }>;
    };
    expect(stats.ok).toBe(true);
    expect(stats.windowDays).toBe(7);
    expect(stats.totalDownloads).toBe(3);
    expect(stats.byPlatform).toMatchObject({ android: 2, windows: 1 });
    expect(stats.byVersion).toEqual([
      { platform: "android", version: "0.0.1-beta.1", count: 2 },
      { platform: "windows", version: "0.1.0", count: 1 },
    ]);
    expect(stats.daily[0]).toMatchObject({ total: 3, android: 2, windows: 1 });

    // Missing STATS_DB binding -> 503
    const noDbEnv = createEnv(VALID_TOKEN, false);
    const noDbRes = await worker.fetch(
      new Request("https://mio.minestars.cn/api/stats", {
        headers: { Authorization: `Bearer ${VALID_TOKEN}` },
      }),
      noDbEnv,
    );
    expect(noDbRes.status).toBe(503);
  });

  it("validates release history entries on manifest publish", async () => {
    const env = createEnv(VALID_TOKEN);
    const payload = "0123456789ABCDEF";
    const key = "android/0.0.2/cccccccc/Mio-0.0.2-arm64.apk";
    await worker.fetch(
      new Request(`https://mio.minestars.cn/api/publish/files/${key}`, {
        method: "PUT",
        headers: { Authorization: `Bearer ${VALID_TOKEN}` },
        body: payload,
      }),
      env,
    );

    const validManifest: ReleaseManifest = {
      schemaVersion: 1,
      updatedAt: "2026-12-22T09:00:00Z",
      channel: "beta",
      highlights: ["新版亮点"],
      artifacts: {
        android: {
          platform: "android",
          label: "Android 客户端",
          arch: "ARM64",
          version: "0.0.2",
          fileName: "Mio-0.0.2-arm64.apk",
          objectKey: key,
          sizeBytes: payload.length,
          sha256: VALID_SHA,
          publishedAt: "2026-12-22T09:00:00Z",
          minSystem: "Android 8.0+",
          downloadPath: `/download/files/${key}`,
        },
      },
      history: [
        {
          id: "2026-12-21T15:00:00Z",
          publishedAt: "2026-12-21T15:00:00Z",
          channel: "beta",
          highlights: ["首版发布"],
          artifacts: {
            android: {
              platform: "android",
              label: "Android 客户端",
              arch: "ARM64",
              version: "0.0.1-beta.1",
              fileName: "Mio-0.0.1-beta.1-arm64.apk",
              objectKey: "android/0.0.1-beta.1/aaaaaaaa/Mio-0.0.1-beta.1-arm64.apk",
              sizeBytes: 1024,
              sha256: VALID_SHA,
              publishedAt: "2026-12-21T15:00:00Z",
              minSystem: "Android 8.0+",
              downloadPath: "/download/files/android/0.0.1-beta.1/aaaaaaaa/Mio-0.0.1-beta.1-arm64.apk",
            },
          },
        },
      ],
    };

    const okRes = await worker.fetch(
      new Request("https://mio.minestars.cn/api/publish/manifest", {
        method: "PUT",
        headers: { Authorization: `Bearer ${VALID_TOKEN}`, "Content-Type": "application/json" },
        body: JSON.stringify(validManifest),
      }),
      env,
    );
    expect(okRes.status).toBe(200);

    const fetched = await (await worker.fetch(new Request("https://mio.minestars.cn/api/releases.json"), env)).json() as ReleaseManifest;
    expect(fetched.history?.length).toBe(1);
    expect(fetched.history?.[0]?.artifacts.android?.version).toBe("0.0.1-beta.1");

    // Invalid history SHA -> 400
    const badManifest = structuredClone(validManifest);
    badManifest.history![0]!.artifacts.android!.sha256 = "not-a-sha";
    const badRes = await worker.fetch(
      new Request("https://mio.minestars.cn/api/publish/manifest", {
        method: "PUT",
        headers: { Authorization: `Bearer ${VALID_TOKEN}`, "Content-Type": "application/json" },
        body: JSON.stringify(badManifest),
      }),
      env,
    );
    expect(badRes.status).toBe(400);
  });
});
