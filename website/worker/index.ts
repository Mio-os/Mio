import { handlePublishRequest } from "./publishApi";
import { handleDownloadRequest, readManifest } from "./r2Download";
import { type WorkerEnv, jsonResponse } from "./types";

function withSecurityHeaders(response: Response): Response {
  const headers = new Headers(response.headers);
  headers.set("X-Content-Type-Options", "nosniff");
  headers.set("Referrer-Policy", "strict-origin-when-cross-origin");
  headers.set("X-Frame-Options", "SAMEORIGIN");
  headers.set("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers,
  });
}

export default {
  async fetch(request: Request, env: WorkerEnv): Promise<Response> {
    const url = new URL(request.url);
    try {
      if (url.pathname === "/api/health") {
        return jsonResponse({
          ok: true,
          service: "mio-website",
          timestamp: new Date().toISOString(),
        });
      }

      if (url.pathname === "/api/releases.json") {
        if (request.method !== "GET" && request.method !== "HEAD") {
          return jsonResponse({ error: "METHOD_NOT_ALLOWED", message: "仅支持 GET/HEAD" }, 405);
        }
        const manifest = await readManifest(env);
        if (!manifest) {
          return jsonResponse(
            {
              schemaVersion: 1,
              updatedAt: "",
              channel: "beta",
              highlights: [],
              artifacts: {},
            },
            200,
            { "Cache-Control": "public, max-age=30" },
          );
        }
        return jsonResponse(manifest, 200, {
          "Cache-Control": "public, max-age=60, stale-while-revalidate=300",
        });
      }

      if (url.pathname.startsWith("/download/")) {
        return handleDownloadRequest(request, env, url);
      }

      if (url.pathname.startsWith("/api/publish/")) {
        return handlePublishRequest(request, env, url);
      }

      const assetResponse = await env.ASSETS.fetch(request);
      return withSecurityHeaders(assetResponse);
    } catch (error) {
      const message = error instanceof Error ? error.message : String(error);
      console.error(
        JSON.stringify({
          message: "unhandled worker error",
          method: request.method,
          path: url.pathname,
          error: message,
        }),
      );
      return jsonResponse({ error: "INTERNAL_ERROR", message: "服务暂不可用，请稍后重试" }, 500);
    }
  },
} satisfies ExportedHandler<WorkerEnv>;
