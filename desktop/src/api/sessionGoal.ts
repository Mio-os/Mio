import type { SessionGoalInfo, SessionGoalStatus } from "./types";

const GOAL_STATUS_LABELS: Record<SessionGoalStatus, string> = {
  ACTIVE: "进行中",
  COMPLETED: "已完成",
  STOPPED: "已停止",
  EXHAUSTED: "轮次已用尽",
};

function normalizeNonNegativeInt(value: unknown): number {
  if (typeof value !== "number" || !Number.isFinite(value) || value <= 0) {
    return 0;
  }
  return Math.floor(value);
}

/**
 * 失败关闭归一化当前会话活跃目标（1:1 对齐后端 `Goal.kt` / `job_goal_tools.rs::SessionGoal`）：
 * - 仅接受 `status === "ACTIVE"` 且含非空 `text` 的对象，其余（含终态 `COMPLETED`/`STOPPED`/`EXHAUSTED`
 *   及仅含旧幻觉字段 `title` 的对象）一律返回 `null`；
 * - 严格保留 `maxTurns = 0`（表示无轮次上限，严禁把 `0` 误夹为 `1`），缺失/`null`/负数/`NaN` 统一归零。
 */
export function normalizeActiveGoal(raw: unknown): SessionGoalInfo | null {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
    return null;
  }
  const rec = raw as Record<string, unknown>;
  if (rec.status !== "ACTIVE") {
    return null;
  }
  const text = typeof rec.text === "string" ? rec.text.trim() : "";
  if (!text) {
    return null;
  }
  const completedAt =
    typeof rec.completedAt === "number" && Number.isFinite(rec.completedAt)
      ? rec.completedAt
      : null;
  return {
    text,
    status: "ACTIVE",
    turnCount: normalizeNonNegativeInt(rec.turnCount),
    maxTurns: normalizeNonNegativeInt(rec.maxTurns),
    completedAt,
  };
}

/**
 * 格式化长程目标进度中文文案，严禁透出原始英文状态枚举（`ACTIVE`/`COMPLETED`/`STOPPED`/`EXHAUSTED`）。
 * - `maxTurns === 0` → `进行中 · 不限轮次`
 * - `maxTurns > 0` → `进行中 · 续跑 X/Y`（`X` 不超过 `Y`）
 */
export function formatGoalProgress(goal: SessionGoalInfo): string {
  const statusLabel = GOAL_STATUS_LABELS[goal.status] ?? "进行中";
  const turnCount = normalizeNonNegativeInt(goal.turnCount);
  const maxTurns = normalizeNonNegativeInt(goal.maxTurns);
  if (maxTurns === 0) {
    return `${statusLabel} · 不限轮次`;
  }
  return `${statusLabel} · 续跑 ${Math.min(turnCount, maxTurns)}/${maxTurns}`;
}
