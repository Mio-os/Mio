import { handlePublishRequest } from "./publishApi";
import { handleDownloadRequest, readManifest } from "./r2Download";
import { handleStatsRequest } from "./statsApi";
import { type WorkerEnv, jsonResponse } from "./types";

const PUBLIC_API_CORS: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, HEAD, OPTIONS",
  "Access-Control-Allow-Headers": "Accept, Content-Type",
};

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
  async fetch(request: Request, env: WorkerEnv, ctx?: ExecutionContext): Promise<Response> {
    const url = new URL(request.url);
    try {
      if (url.pathname === "/api/health") {
        if (request.method === "OPTIONS") {
          return new Response(null, { status: 204, headers: PUBLIC_API_CORS });
        }
        return jsonResponse(
          {
            ok: true,
            service: "mio-website",
            timestamp: new Date().toISOString(),
          },
          200,
          PUBLIC_API_CORS,
        );
      }

      if (url.pathname === "/api/releases.json") {
        if (request.method === "OPTIONS") {
          return new Response(null, { status: 204, headers: PUBLIC_API_CORS });
        }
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
              history: [],
            },
            200,
            { ...PUBLIC_API_CORS, "Cache-Control": "public, max-age=30" },
          );
        }
        return jsonResponse(manifest, 200, {
          ...PUBLIC_API_CORS,
          "Cache-Control": "public, max-age=60, stale-while-revalidate=300",
        });
      }

      if (url.pathname === "/api/stats") {
        return handleStatsRequest(request, env, url);
      }

      if (url.pathname.startsWith("/download/")) {
        return handleDownloadRequest(request, env, url, ctx);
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
