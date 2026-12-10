import type { ReactNode } from "react";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNavStore } from "@/store/navStore";

export const FIELD_CLS =
  "w-full rounded-[10px] border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/60 px-3 py-2 text-[13px] text-[var(--mio-text)] outline-none transition-colors focus:border-[var(--mio-accent)]";

export const PRIMARY_BTN_CLS =
  "mio-tactile inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-[10px] bg-[var(--mio-accent)] px-3.5 text-[12.5px] font-medium text-[var(--mio-accent-fg)] disabled:opacity-45";

export const GHOST_BTN_CLS =
  "mio-tactile inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-[10px] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-3 text-[12.5px] font-medium text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)] disabled:opacity-45";

export function DisconnectedCard() {
  const setSection = useNavStore((s) => s.setSettingsSection);
  return (
    <EntityCard className="flex items-center justify-between gap-3">
      <div className="flex items-center gap-2.5 text-[13px] text-[var(--mio-text-muted)]">
        <AppIcons.Offline className="h-4 w-4 shrink-0" />
        <span>未连接节点，请先在「服务器节点」连接后端或开启离线预览。</span>
      </div>
      <button type="button" onClick={() => setSection("nodes")} className={GHOST_BTN_CLS}>
        去连接
      </button>
    </EntityCard>
  );
}

export function StatusBanner({
  error,
  notice,
}: {
  error?: string | null;
  notice?: string | null;
}) {
  if (!error && !notice) return null;
  return (
    <div
      className={`rounded-[11px] px-3.5 py-2 text-[12.5px] ${
        error
          ? "border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
          : "border border-[var(--mio-accent)]/25 bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent-soft-fg)]"
      }`}
    >
      {error || notice}
    </div>
  );
}

export function FieldLabel({
  label,
  children,
}: {
  label: string;
  children: ReactNode;
}) {
  return (
    <label className="flex flex-col gap-1 text-[12px] text-[var(--mio-text-muted)]">
      <span>{label}</span>
      {children}
    </label>
  );
}

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "0 B";
  const units = ["B", "KB", "MB", "GB"];
  let idx = 0;
  let val = bytes;
  while (val >= 1024 && idx < units.length - 1) {
    val /= 1024;
    idx += 1;
  }
  return `${val >= 100 ? val.toFixed(0) : val.toFixed(1)} ${units[idx]}`;
}
