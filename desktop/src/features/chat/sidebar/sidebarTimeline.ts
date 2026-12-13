import type { ChatSession } from "@/api/types";

export interface SessionGroup {
  key: string;
  label: string;
  items: ChatSession[];
}

function toLocalDayKey(ts: number): { key: string; year: number; month: number; day: number } {
  const d = new Date(ts || Date.now());
  const year = d.getFullYear();
  const month = d.getMonth() + 1;
  const day = d.getDate();
  return {
    key: `${year}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`,
    year,
    month,
    day,
  };
}

function formatDateHeaderLabel(
  dayInfo: { year: number; month: number; day: number },
  today: Date,
): string {
  const tYear = today.getFullYear();
  const tMonth = today.getMonth() + 1;
  const tDay = today.getDate();
  if (dayInfo.year === tYear && dayInfo.month === tMonth && dayInfo.day === tDay) {
    return "今天";
  }
  const yesterday = new Date(tYear, today.getMonth(), tDay - 1);
  if (
    dayInfo.year === yesterday.getFullYear() &&
    dayInfo.month === yesterday.getMonth() + 1 &&
    dayInfo.day === yesterday.getDate()
  ) {
    return "昨天";
  }
  if (dayInfo.year === tYear) {
    return `${dayInfo.month}月${dayInfo.day}日`;
  }
  return `${dayInfo.year}年${dayInfo.month}月${dayInfo.day}日`;
}

/**
 * 1:1 对齐安卓 `ChatDrawerViewModel` 会话时间线分组：
 * - 置顶分区固定置首；
 * - 其余按真实自然日（今天 / 昨天 / M月d日 / yyyy年M月d日）倒序排列，最新在最上。
 */
export function groupSessionsByTimeline(sessions: ChatSession[]): SessionGroup[] {
  const sorted = [...sessions].sort(
    (a, b) => (b.updatedAt || b.createdAt) - (a.updatedAt || a.createdAt),
  );
  const pinned: ChatSession[] = [];
  const dayBuckets = new Map<string, { label: string; items: ChatSession[] }>();
  const today = new Date();

  for (const s of sorted) {
    if (s.pinned) {
      pinned.push(s);
    } else {
      const info = toLocalDayKey(s.updatedAt || s.createdAt);
      let bucket = dayBuckets.get(info.key);
      if (!bucket) {
        bucket = { label: formatDateHeaderLabel(info, today), items: [] };
        dayBuckets.set(info.key, bucket);
      }
      bucket.items.push(s);
    }
  }

  const groups: SessionGroup[] = [];
  if (pinned.length > 0) {
    groups.push({ key: "pinned", label: "置顶", items: pinned });
  }
  const orderedDays = [...dayBuckets.entries()].sort((a, b) => b[0].localeCompare(a[0]));
  for (const [key, bucket] of orderedDays) {
    groups.push({ key, label: bucket.label, items: bucket.items });
  }
  return groups;
}
