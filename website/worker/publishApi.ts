import { verifyBearerToken } from "./auth";
import {
  ALLOWED_PLATFORMS,
  MANIFEST_OBJECT_KEY,
  type ReleaseArtifact,
  type ReleaseHistoryEntry,
  type ReleaseManifest,
  type WorkerEnv,
  isValidObjectKey,
  isValidSha256,
  jsonResponse,
} from "./types";

async function handleDirectFileUpload(
  request: Request,
  env: WorkerEnv,
  objectKey: string,
): Promise<Response> {
  if (!isValidObjectKey(objectKey) || objectKey === MANIFEST_OBJECT_KEY) {
    return jsonResponse({ error: "BAD_REQUEST", message: "非法对象键" }, 400);
  }
  if (!request.body) {
    return jsonResponse({ error: "BAD_REQUEST", message: "上传内容不能为空" }, 400);
  }

  const sha256 = (request.headers.get("X-Expected-Sha256") || "").trim().toLowerCase();
  if (sha256 && !isValidSha256(sha256)) {
    return jsonResponse({ error: "BAD_REQUEST", message: "X-Expected-Sha256 格式无效" }, 400);
  }

  const contentType = request.headers.get("Content-Type") || "application/octet-stream";
  const result = await env.RELEASES_BUCKET.put(objectKey, request.body, {
    sha256: sha256 || undefined,
    httpMetadata: {
      contentType,
      cacheControl: "public, max-age=31536000, immutable",
    },
    customMetadata: sha256 ? { sha256 } : undefined,
  });

  if (!result) {
    return jsonResponse({ error: "UPLOAD_FAILED", message: "R2 写入未返回对象元数据" }, 500);
  }

  console.log(
    JSON.stringify({
      message: "release artifact uploaded",
      objectKey,
      size: result.size,
      etag: result.etag,
    }),
  );

  return jsonResponse({
    ok: true,
    objectKey: result.key,
    size: result.size,
    etag: result.etag,
  });
}

async function handleMultipart(
  request: Request,
  env: WorkerEnv,
  url: URL,
): Promise<Response> {
  const action = url.pathname.slice("/api/publish/multipart/".length);

  if (request.method === "POST" && action === "create") {
    const body = (await request.json()) as {
      key?: string;
      contentType?: string;
      sha256?: string;
    };
    const key = body.key?.trim() || "";
    if (!isValidObjectKey(key) || key === MANIFEST_OBJECT_KEY) {
      return jsonResponse({ error: "BAD_REQUEST", message: "非法对象键" }, 400);
    }
    const sha256 = body.sha256?.trim().toLowerCase() || "";
    if (sha256 && !isValidSha256(sha256)) {
      return jsonResponse({ error: "BAD_REQUEST", message: "sha256 格式无效" }, 400);
    }
    const upload = await env.RELEASES_BUCKET.createMultipartUpload(key, {
      httpMetadata: {
        contentType: body.contentType || "application/octet-stream",
        cacheControl: "public, max-age=31536000, immutable",
      },
      customMetadata: sha256 ? { sha256 } : undefined,
    });
    return jsonResponse({ ok: true, key: upload.key, uploadId: upload.uploadId });
  }

  if (request.method === "PUT" && action === "part") {
    const key = url.searchParams.get("key") || "";
    const uploadId = url.searchParams.get("uploadId") || "";
    const partNumber = Number.parseInt(url.searchParams.get("partNumber") || "", 10);
    if (!isValidObjectKey(key) || !uploadId || !Number.isInteger(partNumber) || partNumber < 1) {
      return jsonResponse({ error: "BAD_REQUEST", message: "分片参数不完整或无效" }, 400);
    }
    if (!request.body) {
      return jsonResponse({ error: "BAD_REQUEST", message: "分片内容为空" }, 400);
    }
    const upload = env.RELEASES_BUCKET.resumeMultipartUpload(key, uploadId);
    const uploaded = await upload.uploadPart(partNumber, request.body);
    return jsonResponse({ ok: true, partNumber: uploaded.partNumber, etag: uploaded.etag });
  }

  if (request.method === "POST" && action === "complete") {
    const body = (await request.json()) as {
      key?: string;
      uploadId?: string;
      parts?: R2UploadedPart[];
    };
    const key = body.key?.trim() || "";
    if (!isValidObjectKey(key) || !body.uploadId || !Array.isArray(body.parts) || body.parts.length === 0) {
      return jsonResponse({ error: "BAD_REQUEST", message: "合并分片参数不完整" }, 400);
    }
    const upload = env.RELEASES_BUCKET.resumeMultipartUpload(key, body.uploadId);
    const completed = await upload.complete(body.parts);
    return jsonResponse({ ok: true, objectKey: completed.key, size: completed.size, etag: completed.etag });
  }

  if (request.method === "DELETE" && action === "abort") {
    const key = url.searchParams.get("key") || "";
    const uploadId = url.searchParams.get("uploadId") || "";
    if (!isValidObjectKey(key) || !uploadId) {
      return jsonResponse({ error: "BAD_REQUEST", message: "取消分片参数不完整" }, 400);
    }
    const upload = env.RELEASES_BUCKET.resumeMultipartUpload(key, uploadId);
    await upload.abort();
    return jsonResponse({ ok: true, aborted: true });
  }

  return jsonResponse({ error: "NOT_FOUND", message: "未知分片操作" }, 404);
}

function validateArtifact(platform: string, raw: ReleaseArtifact | undefined): string | null {
  if (!ALLOWED_PLATFORMS.has(platform)) return `不支持的平台: ${platform}`;
  if (!raw || typeof raw !== "object") return `${platform} 产物为空`;
  if (raw.platform !== platform) return `${platform} 字段不匹配`;
  if (!isValidObjectKey(raw.objectKey)) return `${platform} objectKey 非法`;
  if (!isValidSha256(raw.sha256)) return `${platform} sha256 格式无效`;
  if (!Number.isInteger(raw.sizeBytes) || raw.sizeBytes <= 0) return `${platform} sizeBytes 非法`;
  if (!raw.version || !raw.fileName || !raw.publishedAt) return `${platform} 缺少基础版本字段`;
  return null;
}

function validateHistory(history: ReleaseHistoryEntry[] | undefined): string | null {
  if (history === undefined) return null;
  if (!Array.isArray(history) || history.length > 30) {
    return "history 必须为不超过 30 条的数组";
  }
  for (const item of history) {
    if (!item || typeof item !== "object" || !item.id || !item.publishedAt || !item.artifacts) {
      return "history 条目缺少必要字段";
    }
    for (const [platform, artifact] of Object.entries(item.artifacts)) {
      const err = validateArtifact(platform, artifact);
      if (err) return `history[${item.id}]: ${err}`;
    }
  }
  return null;
}

async function handleManifestUpdate(request: Request, env: WorkerEnv): Promise<Response> {
  const payload = (await request.json()) as ReleaseManifest;
  if (!payload || payload.schemaVersion !== 1 || !payload.artifacts || typeof payload.artifacts !== "object") {
    return jsonResponse({ error: "BAD_REQUEST", message: "manifest 结构不合法" }, 400);
  }

  const historyErr = validateHistory(payload.history);
  if (historyErr) return jsonResponse({ error: "BAD_REQUEST", message: historyErr }, 400);

  const entries = Object.entries(payload.artifacts);
  if (entries.length === 0) {
    return jsonResponse({ error: "BAD_REQUEST", message: "至少需要包含一个平台安装包" }, 400);
  }

  for (const [platform, artifact] of entries) {
    const err = validateArtifact(platform, artifact);
    if (err) return jsonResponse({ error: "BAD_REQUEST", message: err }, 400);
    const exists = await env.RELEASES_BUCKET.head(artifact!.objectKey);
    if (!exists) {
      return jsonResponse(
        { error: "CONFLICT", message: `R2 中不存在对象 ${artifact!.objectKey}，请先上传安装包` },
        409,
      );
    }
    if (exists.size !== artifact!.sizeBytes) {
      return jsonResponse(
        {
          error: "CONFLICT",
          message: `对象 ${artifact!.objectKey} 大小不一致（R2=${exists.size}, manifest=${artifact!.sizeBytes}）`,
        },
        409,
      );
    }
  }

  const serialized = JSON.stringify(payload, null, 2);
  await env.RELEASES_BUCKET.put(MANIFEST_OBJECT_KEY, serialized, {
    httpMetadata: {
      contentType: "application/json; charset=utf-8",
      cacheControl: "public, max-age=60, stale-while-revalidate=300",
    },
  });

  console.log(
    JSON.stringify({
      message: "release manifest updated",
      updatedAt: payload.updatedAt,
      platforms: entries.map(([p]) => p),
    }),
  );

  return jsonResponse({ ok: true, updatedAt: payload.updatedAt, platforms: entries.map(([p]) => p) });
}

export async function handlePublishRequest(
  request: Request,
  env: WorkerEnv,
  url: URL,
): Promise<Response> {
  const authError = await verifyBearerToken(request, env);
  if (authError) return authError;

  if (request.method === "PUT" && url.pathname.startsWith("/api/publish/files/")) {
    const key = decodeURIComponent(url.pathname.slice("/api/publish/files/".length));
    return handleDirectFileUpload(request, env, key);
  }

  if (url.pathname.startsWith("/api/publish/multipart/")) {
    return handleMultipart(request, env, url);
  }

  if (request.method === "PUT" && url.pathname === "/api/publish/manifest") {
    return handleManifestUpdate(request, env);
  }

  return jsonResponse({ error: "NOT_FOUND", message: "未知发版接口路径" }, 404);
}
