#!/usr/bin/env node
/**
 * 构建静态官网与 Worker bundle，通过 Cloudflare REST API 上传并部署至 `mio-website`。
 * 需设置环境变量：CLOUDFLARE_API_TOKEN、CLOUDFLARE_ACCOUNT_ID。
 */

import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { build as esbuild } from "esbuild";
import { assetHash, buildStaticHeaders, mimeFor } from "./deploy-utils.mjs";

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const WEBSITE_DIR = path.resolve(SCRIPT_DIR, "..");
const DIST_DIR = path.join(WEBSITE_DIR, "dist");
const WORKER_NAME = "mio-website";
const R2_BUCKET_NAME = "mio-releases";
const D1_STATS_DATABASE_ID = "4b7a0465-579f-4101-bcc8-21c901715145";

function walkFiles(dir, baseDir = dir) {
  const out = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...walkFiles(full, baseDir));
    } else if (entry.isFile()) {
      const rel = "/" + path.relative(baseDir, full).split(path.sep).join("/");
      out.push({ rel, full });
    }
  }
  return out;
}

async function cfJson(token, method, apiPath, body) {
  const res = await fetch(`https://api.cloudflare.com/client/v4${apiPath}`, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      ...(body !== undefined ? { "Content-Type": "application/json" } : {}),
    },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const data = await res.json();
  if (!res.ok || !data.success) {
    throw new Error(`Cloudflare API ${method} ${apiPath} 失败 (${res.status}): ${JSON.stringify(data.errors || data)}`);
  }
  return data.result;
}

async function main() {
  const apiToken = process.env.CLOUDFLARE_API_TOKEN?.trim();
  const accountId = process.env.CLOUDFLARE_ACCOUNT_ID?.trim();
  if (!apiToken || !accountId) {
    throw new Error("请设置环境变量 CLOUDFLARE_API_TOKEN 与 CLOUDFLARE_ACCOUNT_ID");
  }

  console.log("[1/4] 构建静态官网资源...");
  execFileSync(process.platform === "win32" ? "pnpm.cmd" : "pnpm", ["build"], {
    cwd: WEBSITE_DIR,
    stdio: "inherit",
  });

  console.log("[2/4] 打包 Worker ES Module...");
  const bundled = await esbuild({
    entryPoints: [path.join(WEBSITE_DIR, "worker", "index.ts")],
    bundle: true,
    format: "esm",
    target: "es2022",
    platform: "browser",
    write: false,
  });
  const workerCode = bundled.outputFiles[0].text;

  console.log("[3/4] 上传 Workers Static Assets...");
  const files = walkFiles(DIST_DIR);
  const manifest = {};
  const byHash = new Map();
  for (const f of files) {
    const buf = fs.readFileSync(f.full);
    const mime = mimeFor(f.full);
    const hash = assetHash(buf, mime);
    manifest[f.rel] = { hash, size: buf.byteLength };
    byHash.set(hash, { b64: buf.toString("base64"), mime });
  }

  const session = await cfJson(
    apiToken,
    "POST",
    `/accounts/${accountId}/workers/scripts/${WORKER_NAME}/assets-upload-session`,
    { manifest },
  );

  let completionJwt = session.jwt;
  for (const bucket of session.buckets || []) {
    const form = new FormData();
    for (const hash of bucket) {
      const entry = byHash.get(hash);
      form.append(hash, new Blob([entry.b64], { type: entry.mime }), hash);
    }
    const upRes = await fetch(
      `https://api.cloudflare.com/client/v4/accounts/${accountId}/workers/assets/upload?base64=true`,
      {
        method: "POST",
        headers: { Authorization: `Bearer ${completionJwt}` },
        body: form,
      },
    );
    const upJson = await upRes.json();
    if (!upRes.ok || !upJson.success) {
      throw new Error(`静态资源分批上传失败 (${upRes.status}): ${JSON.stringify(upJson.errors || upJson)}`);
    }
    if (upJson.result?.jwt) completionJwt = upJson.result.jwt;
  }

  console.log("[4/4] 发布 Worker 新版本（保留既有 Secrets）...");
  const staticHeaders = buildStaticHeaders();

  const metadata = {
    main_module: "index.mjs",
    compatibility_date: "2026-12-22",
    compatibility_flags: ["nodejs_compat"],
    keep_bindings: ["secret_text"],
    bindings: [
      { type: "assets", name: "ASSETS" },
      { type: "r2_bucket", name: "RELEASES_BUCKET", bucket_name: R2_BUCKET_NAME },
      { type: "d1", name: "STATS_DB", id: D1_STATS_DATABASE_ID },
    ],
    assets: {
      jwt: completionJwt,
      config: {
        html_handling: "auto-trailing-slash",
        not_found_handling: "404-page",
        run_worker_first: ["/api/*", "/download/*"],
        _headers: staticHeaders,
      },
    },
    observability: {
      enabled: true,
      logs: { enabled: true, head_sampling_rate: 1, invocation_logs: true },
      traces: { enabled: true, head_sampling_rate: 0.1 },
    },
  };

  const deployForm = new FormData();
  deployForm.append("metadata", new Blob([JSON.stringify(metadata)], { type: "application/json" }));
  deployForm.append("index.mjs", new Blob([workerCode], { type: "application/javascript+module" }), "index.mjs");

  const deployRes = await fetch(
    `https://api.cloudflare.com/client/v4/accounts/${accountId}/workers/scripts/${WORKER_NAME}`,
    {
      method: "PUT",
      headers: { Authorization: `Bearer ${apiToken}` },
      body: deployForm,
    },
  );
  const deployJson = await deployRes.json();
  if (!deployRes.ok || !deployJson.success) {
    throw new Error(`Worker 部署失败 (${deployRes.status}): ${JSON.stringify(deployJson.errors || deployJson)}`);
  }
  console.log(`✓ 部署成功！Worker=${WORKER_NAME}，静态资源 ${files.length} 个。`);
}

main().catch((error) => {
  console.error(`部署失败: ${error instanceof Error ? error.message : String(error)}`);
  process.exit(1);
});
