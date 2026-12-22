import { inferArtifactMetaFromKey, recordDownload } from "./statsApi";
import {
  MANIFEST_OBJECT_KEY,
  type ReleaseManifest,
  type ReleasePlatform,
  type WorkerEnv,
  isValidObjectKey,
  jsonResponse,
} from "./types";

const CONTENT_TYPES: Record<string, string> = {
  ".apk": "application/vnd.android.package-archive",
  ".zip": "application/zip",
  ".exe": "application/vnd.microsoft.portable-executable",
  ".dmg": "application/x-apple-diskimage",
  ".appimage": "application/octet-stream",
  ".tar.gz": "application/gzip",
  ".json": "application/json; charset=utf-8",
  ".txt": "text/plain; charset=utf-8",
};

function inferContentType(fileName: string): string {
  const lower = fileName.toLowerCase();
  for (const [ext, mime] of Object.entries(CONTENT_TYPES)) {
    if (lower.endsWith(ext)) return mime;
  }
  return "application/octet-stream";
}

function safeFileName(key: string): string {
  const base = key.split("/").pop() || "download.bin";
  return base.replace(/[^a-zA-Z0-9._-]/g, "_");
}

function parseByteRange(
  header: string | null,
  totalSize: number,
): { offset: number; length: number; end: number } | "invalid" | null {
  if (!header || !header.startsWith("bytes=")) return null;
  const spec = header.slice("bytes=".length).split(",")[0]?.trim() || "";
  const match = /^(\d*)-(\d*)$/.exec(spec);
  if (!match) return "invalid";

  const [, startStr, endStr] = match;
  if (!startStr && !endStr) return "invalid";

  let start: number;
  let end: number;
  if (!startStr) {
    const suffix = Number.parseInt(endStr, 10);
    if (!Number.isFinite(suffix) || suffix <= 0) return "invalid";
    start = Math.max(0, totalSize - suffix);
    end = totalSize - 1;
  } else {
    start = Number.parseInt(startStr, 10);
    end = endStr ? Number.parseInt(endStr, 10) : totalSize - 1;
    if (!Number.isFinite(start) || !Number.isFinite(end)) return "invalid";
  }

  if (start < 0 || start >= totalSize || end < start) return "invalid";
  const clampedEnd = Math.min(end, totalSize - 1);
  return { offset: start, length: clampedEnd - start + 1, end: clampedEnd };
}

export async function readManifest(env: WorkerEnv): Promise<ReleaseManifest | null> {
  const obj = await env.RELEASES_BUCKET.get(MANIFEST_OBJECT_KEY);
  if (!obj) return null;
  const parsed = (await obj.json()) as ReleaseManifest;
  if (!parsed || parsed.schemaVersion !== 1 || typeof parsed.artifacts !== "object") {
    return null;
  }
  return parsed;
}

async function handleLatestRedirect(
  request: Request,
  env: WorkerEnv,
  platform: ReleasePlatform,
): Promise<Response> {
  const manifest = await readManifest(env);
  const artifact = manifest?.artifacts?.[platform];
  if (!artifact || !isValidObjectKey(artifact.objectKey)) {
    return jsonResponse(
      { error: "NOT_FOUND", message: `暂无 ${platform} 平台可下载的安装包` },
      404,
      { "Cache-Control": "no-store" },
    );
  }
  const target = new URL(`/download/files/${artifact.objectKey}`, request.url);
  return new Response(null, {
    status: 302,
    headers: {
      Location: target.pathname,
      "Cache-Control": "public, max-age=60, stale-while-revalidate=300",
      "X-Mio-Release-Version": artifact.version,
      "X-Mio-Release-Sha256": artifact.sha256,
    },
  });
}

async function streamObjectFromR2(
  request: Request,
  env: WorkerEnv,
  objectKey: string,
  ctx?: ExecutionContext,
): Promise<Response> {
  if (!isValidObjectKey(objectKey) || objectKey === MANIFEST_OBJECT_KEY) {
    return jsonResponse({ error: "BAD_REQUEST", message: "非法的下载路径" }, 400);
  }

  const head = await env.RELEASES_BUCKET.head(objectKey);
  if (!head) {
    return jsonResponse({ error: "NOT_FOUND", message: "安装包不存在或已下线" }, 404);
  }

  const rangeHeader = request.headers.get("Range");
  const parsedRange = parseByteRange(rangeHeader, head.size);
  if (parsedRange === "invalid") {
    return new Response("Requested Range Not Satisfiable", {
      status: 416,
      headers: { "Content-Range": `bytes */${head.size}` },
    });
  }

  const fileName = safeFileName(objectKey);
  const headers = new Headers();
  head.writeHttpMetadata(headers);
  headers.set("Content-Type", headers.get("Content-Type") || inferContentType(fileName));
  headers.set("Content-Disposition", `attachment; filename="${fileName}"`);
  headers.set("Accept-Ranges", "bytes");
  headers.set("ETag", head.httpEtag);
  headers.set("X-Content-Type-Options", "nosniff");
  headers.set("Cache-Control", "public, max-age=31536000, immutable");
  if (head.customMetadata?.sha256) {
    headers.set("X-Checksum-Sha256", head.customMetadata.sha256);
  }

  if (request.method === "HEAD") {
    headers.set("Content-Length", String(parsedRange ? parsedRange.length : head.size));
    if (parsedRange) {
      headers.set("Content-Range", `bytes ${parsedRange.offset}-${parsedRange.end}/${head.size}`);
      return new Response(null, { status: 206, headers });
    }
    return new Response(null, { status: 200, headers });
  }

  const obj = parsedRange
    ? await env.RELEASES_BUCKET.get(objectKey, {
        range: { offset: parsedRange.offset, length: parsedRange.length },
      })
    : await env.RELEASES_BUCKET.get(objectKey);

  if (!obj || !obj.body) {
    return jsonResponse({ error: "NOT_FOUND", message: "安装包读取失败" }, 404);
  }

  // 仅统计真实下载起始请求（忽略 HEAD 与中段断点续传分片），零延迟异步入库
  if (!parsedRange || parsedRange.offset === 0) {
    const meta = inferArtifactMetaFromKey(objectKey);
    if (meta) {
      const task = recordDownload(env, meta.platform, meta.version);
      if (ctx) {
        ctx.waitUntil(task);
      } else {
        await task;
      }
    }
  }

  if (parsedRange) {
    headers.set("Content-Length", String(parsedRange.length));
    headers.set("Content-Range", `bytes ${parsedRange.offset}-${parsedRange.end}/${head.size}`);
    return new Response(obj.body, { status: 206, headers });
  }

  headers.set("Content-Length", String(head.size));
  return new Response(obj.body, { status: 200, headers });
}

export async function handleDownloadRequest(
  request: Request,
  env: WorkerEnv,
  url: URL,
  ctx?: ExecutionContext,
): Promise<Response> {
  if (request.method !== "GET" && request.method !== "HEAD") {
    return jsonResponse({ error: "METHOD_NOT_ALLOWED", message: "仅支持 GET/HEAD 下载" }, 405);
  }

  if (url.pathname === "/download/latest/android") {
    return handleLatestRedirect(request, env, "android");
  }
  if (url.pathname === "/download/latest/windows") {
    return handleLatestRedirect(request, env, "windows");
  }

  const filesPrefix = "/download/files/";
  if (url.pathname.startsWith(filesPrefix)) {
    const rawKey = decodeURIComponent(url.pathname.slice(filesPrefix.length));
    return streamObjectFromR2(request, env, rawKey, ctx);
  }

  return jsonResponse({ error: "NOT_FOUND", message: "未找到对应下载入口" }, 404);
}
