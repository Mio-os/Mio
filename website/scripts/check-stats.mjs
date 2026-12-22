#!/usr/bin/env node
/**
 * 查询 mio.minestars.cn 匿名下载统计（Cloudflare D1 `mio-site-stats`）。
 *
 * 凭证加载顺序：
 *   1. 环境变量 MIO_RELEASE_TOKEN
 *   2. website/.env.local 中的 MIO_RELEASE_TOKEN
 *
 * 用法：
 *   node scripts/check-stats.mjs
 *   node scripts/check-stats.mjs --days 7
 *   node scripts/check-stats.mjs --json
 */

import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const WEBSITE_DIR = path.resolve(SCRIPT_DIR, "..");

function parseArgs(argv) {
  const opts = {
    siteUrl: process.env.MIO_SITE_URL || "https://mio.minestars.cn",
    days: 30,
    json: false,
  };
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === "--site" && argv[i + 1]) opts.siteUrl = argv[++i];
    else if (arg === "--days" && argv[i + 1]) {
      const parsed = Number.parseInt(argv[++i], 10);
      if (Number.isFinite(parsed) && parsed >= 1 && parsed <= 365) opts.days = parsed;
    } else if (arg === "--json") opts.json = true;
    else if (arg === "--help" || arg === "-h") {
      console.log("用法: node scripts/check-stats.mjs [--days 30] [--site URL] [--json]");
      process.exit(0);
    } else {
      throw new Error(`未知参数: ${arg}`);
    }
  }
  opts.siteUrl = opts.siteUrl.replace(/\/+$/, "");
  return opts;
}

function loadToken() {
  if (process.env.MIO_RELEASE_TOKEN) return process.env.MIO_RELEASE_TOKEN.trim();
  const envFile = path.join(WEBSITE_DIR, ".env.local");
  if (!fs.existsSync(envFile)) return "";
  for (const line of fs.readFileSync(envFile, "utf8").split(/\r?\n/)) {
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

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  const token = loadToken();
  if (!token) {
    throw new Error("缺少访问密钥 MIO_RELEASE_TOKEN，请在环境变量或 website/.env.local 中配置。");
  }

  const res = await fetch(`${opts.siteUrl}/api/stats?days=${opts.days}`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  if (!res.ok) {
    throw new Error(`查询统计失败 (${res.status}): ${await res.text()}`);
  }
  const data = await res.json();

  if (opts.json) {
    console.log(JSON.stringify(data, null, 2));
    return;
  }

  console.log("");
  console.log(`=== Mio 下载统计（近 ${data.windowDays} 天，自 ${data.sinceDay} UTC 起） ===`);
  console.log(`总下载次数: ${data.totalDownloads}`);
  console.log(`  Windows : ${data.byPlatform?.windows ?? 0}`);
  console.log(`  Android : ${data.byPlatform?.android ?? 0}`);

  console.log("\n按版本明细：");
  if (!data.byVersion?.length) {
    console.log("  暂无");
  } else {
    for (const row of data.byVersion) {
      const plat = row.platform.padEnd(8);
      console.log(`  ${plat}  v${row.version.padEnd(16)}  ${row.count} 次`);
    }
  }

  console.log("\n按日明细（UTC）：");
  if (!data.daily?.length) {
    console.log("  暂无");
  } else {
    for (const day of data.daily) {
      console.log(`  ${day.day}   总计 ${String(day.total).padStart(4)}   Windows ${String(day.windows).padStart(4)}   Android ${String(day.android).padStart(4)}`);
    }
  }
  console.log("");
}

main().catch((error) => {
  console.error(`统计查询失败: ${error instanceof Error ? error.message : String(error)}`);
  process.exit(1);
});
