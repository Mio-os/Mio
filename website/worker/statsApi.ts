import { verifyBearerToken } from "./auth";
import { ALLOWED_PLATFORMS, type ReleasePlatform, type WorkerEnv, jsonResponse } from "./types";

export interface DownloadStatRow {
  day: string;
  platform: string;
  version: string;
  count: number;
}

export function inferArtifactMetaFromKey(
  objectKey: string,
): { platform: ReleasePlatform; version: string } | null {
  const parts = objectKey.split("/");
  if (parts.length < 3) return null;
  const [platform, version] = parts;
  if (!ALLOWED_PLATFORMS.has(platform) || !version || version.length > 64) return null;
  return { platform: platform as ReleasePlatform, version };
}

function utcDayString(now = new Date()): string {
  return now.toISOString().slice(0, 10);
}

export async function recordDownload(
  env: WorkerEnv,
  platform: ReleasePlatform,
  version: string,
): Promise<void> {
  if (!env.STATS_DB) return;
  const day = utcDayString();
  try {
    await env.STATS_DB.prepare(
      `INSERT INTO download_stats (day, platform, version, count)
       VALUES (?1, ?2, ?3, 1)
       ON CONFLICT(day, platform, version) DO UPDATE SET count = count + 1`,
    )
      .bind(day, platform, version)
      .run();
  } catch (error) {
    console.error(
      JSON.stringify({
        message: "failed to record download stat",
        day,
        platform,
        version,
        error: error instanceof Error ? error.message : String(error),
      }),
    );
  }
}

export async function handleStatsRequest(
  request: Request,
  env: WorkerEnv,
  url: URL,
): Promise<Response> {
  const authError = await verifyBearerToken(request, env);
  if (authError) return authError;

  if (request.method !== "GET") {
    return jsonResponse({ error: "METHOD_NOT_ALLOWED", message: "统计接口仅支持 GET" }, 405);
  }

  if (!env.STATS_DB) {
    return jsonResponse({ error: "SERVICE_UNAVAILABLE", message: "未绑定 STATS_DB 统计库" }, 503);
  }

  const rawDays = Number.parseInt(url.searchParams.get("days") || "30", 10);
  const windowDays = Number.isFinite(rawDays) ? Math.min(Math.max(rawDays, 1), 365) : 30;
  const sinceDate = new Date(Date.now() - (windowDays - 1) * 86_400_000);
  const sinceDay = utcDayString(sinceDate);

  const queryRes = await env.STATS_DB.prepare(
    `SELECT day, platform, version, count
     FROM download_stats
     WHERE day >= ?1
     ORDER BY day DESC, platform ASC, version DESC`,
  )
    .bind(sinceDay)
    .all<DownloadStatRow>();

  const rows = queryRes.results || [];
  let totalDownloads = 0;
  const byPlatform: Record<string, number> = { windows: 0, android: 0 };
  const versionMap = new Map<string, { platform: string; version: string; count: number }>();
  const dayMap = new Map<string, { day: string; total: number; windows: number; android: number }>();

  for (const row of rows) {
    const c = Number(row.count) || 0;
    totalDownloads += c;
    byPlatform[row.platform] = (byPlatform[row.platform] || 0) + c;

    const vKey = `${row.platform}@${row.version}`;
    const existingV = versionMap.get(vKey);
    if (existingV) {
      existingV.count += c;
    } else {
      versionMap.set(vKey, { platform: row.platform, version: row.version, count: c });
    }

    let dayAgg = dayMap.get(row.day);
    if (!dayAgg) {
      dayAgg = { day: row.day, total: 0, windows: 0, android: 0 };
      dayMap.set(row.day, dayAgg);
    }
    dayAgg.total += c;
    if (row.platform === "windows") dayAgg.windows += c;
    if (row.platform === "android") dayAgg.android += c;
  }

  return jsonResponse(
    {
      ok: true,
      windowDays,
      sinceDay,
      totalDownloads,
      byPlatform,
      byVersion: Array.from(versionMap.values()).sort((a, b) => b.count - a.count),
      daily: Array.from(dayMap.values()).sort((a, b) => b.day.localeCompare(a.day)),
    },
    200,
    { "Cache-Control": "no-store" },
  );
}
