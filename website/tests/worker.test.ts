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

function createEnv(token?: string): WorkerEnv {
  const bucket = new InMemoryR2Bucket();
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
});
