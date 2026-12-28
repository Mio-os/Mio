#!/usr/bin/env node
/**
 * 一键发布 Mio Android APK 与 Windows 便携版 ZIP 到 mio.minestars.cn（R2 mio-releases）。
 *
 * 凭证加载顺序：
 *   1. 环境变量 MIO_RELEASE_TOKEN
 *   2. website/.env.local 中的 MIO_RELEASE_TOKEN（已被 .gitignore 忽略）
 *
 * 用法示例：
 *   node scripts/publish-release.mjs
 *   node scripts/publish-release.mjs --apk ../android/app/build/outputs/apk/release/mio-release.apk
 *   node scripts/publish-release.mjs --android-only --notes "修复流式渲染;新增插件桥接"
 */

import crypto from "node:crypto";
import { execFileSync } from "node:child_process";
import fs from "node:fs";
import fsp from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { buildNextHistory } from "./release-history.mjs";

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const WEBSITE_DIR = path.resolve(SCRIPT_DIR, "..");
const REPO_ROOT = path.resolve(WEBSITE_DIR, "..");

const DIRECT_UPLOAD_LIMIT = 85 * 1024 * 1024; // 85 MiB（安全低于 CF Workers Free 100MB 限制）
const MULTIPART_CHUNK_SIZE = 20 * 1024 * 1024; // 20 MiB/片

function parseArgs(argv) {
  const opts = {
    siteUrl: process.env.MIO_SITE_URL || "https://mio.minestars.cn",
    apkPath: "",
    winZipPath: "",
    androidOnly: false,
    windowsOnly: false,
    androidVersion: "",
    windowsVersion: "",
    channel: "beta",
    notes: [],
    dryRun: false,
  };
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === "--site" && argv[i + 1]) opts.siteUrl = argv[++i];
    else if (arg === "--apk" && argv[i + 1]) opts.apkPath = argv[++i];
    else if (arg === "--win-zip" && argv[i + 1]) opts.winZipPath = argv[++i];
    else if (arg === "--android-version" && argv[i + 1]) opts.androidVersion = argv[++i];
    else if (arg === "--windows-version" && argv[i + 1]) opts.windowsVersion = argv[++i];
    else if (arg === "--channel" && argv[i + 1]) opts.channel = argv[++i];
    else if (arg === "--notes" && argv[i + 1]) {
      opts.notes = argv[++i].split(";").map((s) => s.trim()).filter(Boolean);
    } else if (arg === "--android-only") opts.androidOnly = true;
    else if (arg === "--windows-only") opts.windowsOnly = true;
    else if (arg === "--dry-run") opts.dryRun = true;
    else if (arg === "--help" || arg === "-h") {
      console.log(
        "用法: node scripts/publish-release.mjs [--site URL] [--apk FILE] [--win-zip FILE] [--android-only|--windows-only] [--notes 'A;B'] [--dry-run]",
      );
      process.exit(0);
    } else {
      throw new Error(`未知参数: ${arg}`);
    }
  }
  opts.siteUrl = opts.siteUrl.replace(/\/+$/, "");
  return opts;
}

function loadEnvLocalToken() {
  if (process.env.MIO_RELEASE_TOKEN) return process.env.MIO_RELEASE_TOKEN.trim();
  const envFile = path.join(WEBSITE_DIR, ".env.local");
  if (!fs.existsSync(envFile)) return "";
  const lines = fs.readFileSync(envFile, "utf8").split(/\r?\n/);
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith("#")) continue;
    const eq = trimmed.indexOf("=");
    if (eq <= 0) continue;
    const key = trimmed.slice(0, eq).trim();
    const val = trimmed.slice(eq + 1).trim().replace(/^["']|["']$/g, "");
    if (key === "MIO_RELEASE_TOKEN" && val) return val;
  }
  return "";
}

function findLatestApk() {
  const dir = path.join(REPO_ROOT, "android", "app", "build", "outputs", "apk", "release");
  if (!fs.existsSync(dir)) return "";
  const files = fs
    .readdirSync(dir)
    .filter((f) => f.toLowerCase().endsWith(".apk"))
    .map((f) => {
      const full = path.join(dir, f);
      return { full, mtimeMs: fs.statSync(full).mtimeMs };
    })
    .sort((a, b) => b.mtimeMs - a.mtimeMs);
  return files[0]?.full || "";
}

function findLatestWindowsZip() {
  const candidate = path.join(REPO_ROOT, "desktop", "out", "Mio-Portable-win-x64.zip");
  return fs.existsSync(candidate) ? candidate : "";
}

function readAndroidVersion() {
  const gradlePath = path.join(REPO_ROOT, "android", "app", "build.gradle.kts");
  const content = fs.readFileSync(gradlePath, "utf8");
  const match = /versionName\s*=\s*"([^"]+)"/.exec(content);
  return match?.[1] || "0.0.1-beta.1";
}

function readDesktopVersion() {
  const pkgPath = path.join(REPO_ROOT, "desktop", "package.json");
  const pkg = JSON.parse(fs.readFileSync(pkgPath, "utf8"));
  return pkg.version || "0.1.0";
}

function readGitShortCommit() {
  try {
    return execFileSync("git", ["-C", REPO_ROOT, "rev-parse", "--short", "HEAD"], {
      encoding: "utf8",
    }).trim();
  } catch (error) {
    console.warn(`读取 git commit 失败，回退 unknown: ${error instanceof Error ? error.message : String(error)}`);
    return "unknown";
  }
}

async function computeSha256(filePath) {
  return new Promise((resolve, reject) => {
    const hash = crypto.createHash("sha256");
    const stream = fs.createReadStream(filePath);
    stream.on("data", (chunk) => hash.update(chunk));
    stream.on("error", reject);
    stream.on("end", () => resolve(hash.digest("hex")));
  });
}

async function uploadArtifact(siteUrl, token, filePath, objectKey, sha256, contentType) {
  const stat = await fsp.stat(filePath);
  const authHeader = { Authorization: `Bearer ${token}` };

  if (stat.size <= DIRECT_UPLOAD_LIMIT) {
    const body = await fsp.readFile(filePath);
    const res = await fetch(`${siteUrl}/api/publish/files/${objectKey}`, {
      method: "PUT",
      headers: {
        ...authHeader,
        "Content-Type": contentType,
        "X-Expected-Sha256": sha256,
      },
      body,
    });
    if (!res.ok) {
      throw new Error(`直传 ${objectKey} 失败 (${res.status}): ${await res.text()}`);
    }
    return res.json();
  }

  // 超大文件走 R2 Multipart 分片上传
  const createRes = await fetch(`${siteUrl}/api/publish/multipart/create`, {
    method: "POST",
    headers: { ...authHeader, "Content-Type": "application/json" },
    body: JSON.stringify({ key: objectKey, contentType, sha256 }),
  });
  if (!createRes.ok) {
    throw new Error(`创建分片上传失败 (${createRes.status}): ${await createRes.text()}`);
  }
  const { uploadId } = await createRes.json();

  const parts = [];
  const handle = await fsp.open(filePath, "r");
  try {
    let offset = 0;
    let partNumber = 1;
    while (offset < stat.size) {
      const length = Math.min(MULTIPART_CHUNK_SIZE, stat.size - offset);
      const buffer = Buffer.allocUnsafe(length);
      await handle.read(buffer, 0, length, offset);

      const q = new URLSearchParams({
        key: objectKey,
        uploadId,
        partNumber: String(partNumber),
      });
      const partRes = await fetch(`${siteUrl}/api/publish/multipart/part?${q}`, {
        method: "PUT",
        headers: { ...authHeader, "Content-Type": "application/octet-stream" },
        body: buffer,
      });
      if (!partRes.ok) {
        throw new Error(`分片 #${partNumber} 上传失败 (${partRes.status}): ${await partRes.text()}`);
      }
      const partData = await partRes.json();
      parts.push({ partNumber: partData.partNumber, etag: partData.etag });
      offset += length;
      partNumber += 1;
    }

    const completeRes = await fetch(`${siteUrl}/api/publish/multipart/complete`, {
      method: "POST",
      headers: { ...authHeader, "Content-Type": "application/json" },
      body: JSON.stringify({ key: objectKey, uploadId, parts }),
    });
    if (!completeRes.ok) {
      throw new Error(`合并分片失败 (${completeRes.status}): ${await completeRes.text()}`);
    }
    return completeRes.json();
  } catch (err) {
    const q = new URLSearchParams({ key: objectKey, uploadId });
    await fetch(`${siteUrl}/api/publish/multipart/abort?${q}`, {
      method: "DELETE",
      headers: authHeader,
    }).catch((abortErr) => {
      console.error(`清理分片失败: ${abortErr instanceof Error ? abortErr.message : String(abortErr)}`);
    });
    throw err;
  } finally {
    await handle.close();
  }
}

async function fetchExistingManifest(siteUrl) {
  try {
    const res = await fetch(`${siteUrl}/api/releases.json`, { cache: "no-store" });
    if (!res.ok) return null;
    const data = await res.json();
    return data && data.schemaVersion === 1 ? data : null;
  } catch (error) {
    console.warn(`读取远端现有清单失败，将新建清单: ${error instanceof Error ? error.message : String(error)}`);
    return null;
  }
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  const token = loadEnvLocalToken();
  if (!opts.dryRun && !token) {
    throw new Error(
      "缺少发版密钥 MIO_RELEASE_TOKEN。请设置环境变量或在 website/.env.local 中写入 MIO_RELEASE_TOKEN=...",
    );
  }

  const wantAndroid = !opts.windowsOnly;
  const wantWindows = !opts.androidOnly;

  const apkPath = wantAndroid ? path.resolve(opts.apkPath || findLatestApk()) : "";
  const winZipPath = wantWindows ? path.resolve(opts.winZipPath || findLatestWindowsZip()) : "";

  if (wantAndroid && (!apkPath || !fs.existsSync(apkPath))) {
    throw new Error("未找到 Android Release APK，请先构建或通过 --apk 指定路径");
  }
  if (wantWindows && (!winZipPath || !fs.existsSync(winZipPath))) {
    throw new Error("未找到 Windows 便携版 ZIP，请先运行 desktop/scripts/build-portable.ps1 或通过 --win-zip 指定");
  }

  const commit = readGitShortCommit();
  const existing = await fetchExistingManifest(opts.siteUrl);
  const artifacts = (opts.androidOnly || opts.windowsOnly) ? { ...(existing?.artifacts || {}) } : {};

  const uploads = [];
  if (wantAndroid) {
    const stat = await fsp.stat(apkPath);
    const sha256 = await computeSha256(apkPath);
    const version = opts.androidVersion || readAndroidVersion();
    const shortHash = sha256.slice(0, 8);
    const fileName = `Mio-${version}-arm64.apk`;
    const objectKey = `android/${version}/${shortHash}/${fileName}`;
    artifacts.android = {
      platform: "android",
      label: "Android 客户端",
      arch: "ARM64 (arm64-v8a)",
      version,
      fileName,
      objectKey,
      sizeBytes: stat.size,
      sha256,
      publishedAt: stat.mtime.toISOString(),
      minSystem: "Android 8.0+",
      commit,
      downloadPath: `/download/files/${objectKey}`,
    };
    uploads.push({
      filePath: apkPath,
      objectKey,
      sha256,
      contentType: "application/vnd.android.package-archive",
    });
  }

  if (wantWindows) {
    const stat = await fsp.stat(winZipPath);
    const sha256 = await computeSha256(winZipPath);
    const version = opts.windowsVersion || readDesktopVersion();
    const shortHash = sha256.slice(0, 8);
    const fileName = `Mio-Portable-${version}-win-x64.zip`;
    const objectKey = `windows/${version}/${shortHash}/${fileName}`;
    artifacts.windows = {
      platform: "windows",
      label: "Windows 绿色便携版",
      arch: "Windows x64",
      version,
      fileName,
      objectKey,
      sizeBytes: stat.size,
      sha256,
      publishedAt: stat.mtime.toISOString(),
      minSystem: "Windows 10 / 11 (64 位)",
      commit,
      downloadPath: `/download/files/${objectKey}`,
    };
    uploads.push({
      filePath: winZipPath,
      objectKey,
      sha256,
      contentType: "application/zip",
    });
  }

  const defaultHighlights = [
    "全平台唯一 Rust 无头真核（Android 主进程直嵌 libmio_ffi.so · Windows 便携版内置 mio-server-rs）",
    "96+ 内置与动态联网工具 + OS 原生沙箱隔离（AppContainer / Landlock / PRoot）与高危命令两步审批",
    "本地 FTS5 + 向量混合知识库、因果长期记忆与 162K 三层上下文漏斗，全部数据本地加密留存",
  ];

  const history = buildNextHistory(existing, artifacts);
  const manifest = {
    schemaVersion: 1,
    updatedAt: new Date().toISOString(),
    channel: opts.channel === "stable" ? "stable" : "beta",
    highlights: opts.notes.length > 0 ? opts.notes : existing?.highlights?.length ? existing.highlights : defaultHighlights,
    artifacts,
    history,
  };

  if (opts.dryRun) {
    console.log("[DRY RUN] 计划发布清单：");
    console.log(JSON.stringify(manifest, null, 2));
    return;
  }

  for (const item of uploads) {
    console.log(`正在上传 ${item.objectKey} (${path.basename(item.filePath)}) ...`);
    const uploaded = await uploadArtifact(
      opts.siteUrl,
      token,
      item.filePath,
      item.objectKey,
      item.sha256,
      item.contentType,
    );
    console.log(`  ✓ 完成: ${uploaded.objectKey} (${uploaded.size} bytes)`);
  }

  console.log(`正在更新 ${opts.siteUrl}/api/publish/manifest ...`);
  const mRes = await fetch(`${opts.siteUrl}/api/publish/manifest`, {
    method: "PUT",
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(manifest),
  });
  if (!mRes.ok) {
    throw new Error(`更新 releases.json 失败 (${mRes.status}): ${await mRes.text()}`);
  }
  console.log("✓ 发布完成！最新清单已上线：");
  console.log(`  官网首页: ${opts.siteUrl}`);
  console.log(`  清单接口: ${opts.siteUrl}/api/releases.json`);
}

main().catch((error) => {
  console.error(`发布失败: ${error instanceof Error ? error.message : String(error)}`);
  process.exit(1);
});
