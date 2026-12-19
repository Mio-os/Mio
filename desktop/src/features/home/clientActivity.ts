import { useEffect, useState } from "react";
import { safeStorageGet, safeStorageSet } from "@/store/safeStorage";

const STORAGE_KEY = "mio.desktop.clientActivity.v1";

export interface ClientActivitySummary {
  totalActiveDays: number;
  streakDays: number;
  launchCount: number;
  firstDay: string;
}

interface StoredActivity {
  days: string[];
  launches: number;
}

export function formatDayKey(now: Date = new Date()): string {
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, "0");
  const d = String(now.getDate()).padStart(2, "0");
  return `${y}-${m}-${d}`;
}

function prevDayKey(day: string): string {
  const [y, m, d] = day.split("-").map(Number);
  const dt = new Date(y, (m || 1) - 1, (d || 1) - 1);
  return formatDayKey(dt);
}

function calcStreak(days: string[], today: string): number {
  const set = new Set(days);
  let cursor = set.has(today) ? today : prevDayKey(today);
  let streak = 0;
  while (set.has(cursor)) {
    streak += 1;
    cursor = prevDayKey(cursor);
  }
  return streak;
}

let sessionRecorded = false;

function readStored(): StoredActivity {
  let stored: StoredActivity = { days: [], launches: 0 };
  try {
    const raw = safeStorageGet(STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw) as Partial<StoredActivity>;
      if (Array.isArray(parsed.days)) stored.days = parsed.days.filter((x) => typeof x === "string");
      if (typeof parsed.launches === "number") stored.launches = parsed.launches;
    }
  } catch {
    // 忽略损坏的本地缓存
  }
  return stored;
}

function persistStored(stored: StoredActivity) {
  safeStorageSet(STORAGE_KEY, JSON.stringify(stored));
}

function toSummary(stored: StoredActivity, today: string): ClientActivitySummary {
  return {
    totalActiveDays: stored.days.length,
    streakDays: calcStreak(stored.days, today),
    launchCount: stored.launches,
    firstDay: stored.days[0] ?? today,
  };
}

/** 记录本机桌面端活跃日期与启动次数（每次会话仅记一次启动；跨自然日再调用会补记当日且不重复加启动次数）。 */
export function recordAndReadClientActivity(now: Date = new Date()): ClientActivitySummary {
  const today = formatDayKey(now);
  const stored = readStored();
  let dirty = false;
  if (!stored.days.includes(today)) {
    stored.days = [...stored.days, today].sort().slice(-365);
    dirty = true;
  }
  if (!sessionRecorded) {
    stored.launches += 1;
    sessionRecorded = true;
    dirty = true;
  }
  if (dirty) persistStored(stored);
  return toSummary(stored, today);
}

/** 仅刷新当日活跃记录（不增加启动次数），用于窗口常驻跨天或前台恢复。 */
export function touchActiveDay(now: Date = new Date()): ClientActivitySummary {
  const today = formatDayKey(now);
  const stored = readStored();
  if (!stored.days.includes(today)) {
    stored.days = [...stored.days, today].sort().slice(-365);
    persistStored(stored);
  }
  return toSummary(stored, today);
}

/** 仅用于测试重置进程级启动标记。 */
export function resetClientActivitySessionFlag() {
  sessionRecorded = false;
}

/** 响应式本机活跃统计 Hook：监听窗口前台切换与跨自然日自动刷新。 */
export function useClientActivity(): ClientActivitySummary {
  const [summary, setSummary] = useState<ClientActivitySummary>(() => recordAndReadClientActivity());

  useEffect(() => {
    const sync = () => setSummary(touchActiveDay());
    const onVis = () => {
      if (document.visibilityState === "visible") sync();
    };
    window.addEventListener("focus", sync);
    document.addEventListener("visibilitychange", onVis);
    return () => {
      window.removeEventListener("focus", sync);
      document.removeEventListener("visibilitychange", onVis);
    };
  }, []);

  return summary;
}
