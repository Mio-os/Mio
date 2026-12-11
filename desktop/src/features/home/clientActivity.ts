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

function todayKey(): string {
  const now = new Date();
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, "0");
  const d = String(now.getDate()).padStart(2, "0");
  return `${y}-${m}-${d}`;
}

function prevDayKey(day: string): string {
  const [y, m, d] = day.split("-").map(Number);
  const dt = new Date(y, (m || 1) - 1, (d || 1) - 1);
  return `${dt.getFullYear()}-${String(dt.getMonth() + 1).padStart(2, "0")}-${String(dt.getDate()).padStart(2, "0")}`;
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

/** 记录本机桌面端活跃日期与启动次数（每次会话仅记一次启动，对齐安卓 `ClientActivityStats`）。 */
export function recordAndReadClientActivity(): ClientActivitySummary {
  const today = todayKey();
  let stored: StoredActivity = { days: [], launches: 0 };
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw) as Partial<StoredActivity>;
      if (Array.isArray(parsed.days)) stored.days = parsed.days.filter((x) => typeof x === "string");
      if (typeof parsed.launches === "number") stored.launches = parsed.launches;
    }
  } catch {
    // 忽略损坏的本地缓存，重新记录
  }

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
  if (dirty) {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(stored));
    } catch {
      // 忽略受限环境写入失败
    }
  }

  return {
    totalActiveDays: stored.days.length,
    streakDays: calcStreak(stored.days, today),
    launchCount: stored.launches,
    firstDay: stored.days[0] ?? today,
  };
}
