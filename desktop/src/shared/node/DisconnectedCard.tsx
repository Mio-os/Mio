import { EntityCard } from "@/designsystem/components/EntityCard";
import { Button } from "@/designsystem/components/Button";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNavStore } from "@/store/navStore";

/**
 * 跨页面共享占位卡：当前未连接任何 Mio 后端节点时提示用户前往「服务器节点」连接。
 * 归属 `shared/node/`（替代旧版跨层引用的 `features/settings/sections/SocketGuard.tsx`）。
 */
export function DisconnectedCard() {
  const setSection = useNavStore((s) => s.setSettingsSection);
  return (
    <EntityCard className="flex items-center justify-between gap-3">
      <div className="flex items-center gap-2.5 text-[13px] text-[var(--mio-text-muted)]">
        <AppIcons.Offline className="h-4 w-4 shrink-0" />
        <span>未连接节点，请先在「服务器节点」连接后端。</span>
      </div>
      <Button variant="secondary" size="sm" onClick={() => setSection("nodes")}>
        去连接
      </Button>
    </EntityCard>
  );
}

/** 字节数格式化为易读单位（B / KB / MB / GB）。 */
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
