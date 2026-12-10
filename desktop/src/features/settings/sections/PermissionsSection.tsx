import { useState } from "react";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";

type HarnessFenceTier = "readonly" | "auto" | "full";

const TIER_OPTS: readonly SegmentedOption<HarnessFenceTier>[] = [
  { value: "readonly", label: "只读", icon: <AppIcons.ShieldReadOnly className="h-3.5 w-3.5" /> },
  { value: "auto", label: "自动审批", icon: <AppIcons.ShieldAuto className="h-3.5 w-3.5" /> },
  { value: "full", label: "完全放行", icon: <AppIcons.ShieldFull className="h-3.5 w-3.5" /> },
];

const KEY_FENCE_TIER = "mio.desktop.permissions.defaultTier";

function loadDefaultTier(): HarnessFenceTier {
  const v = localStorage.getItem(KEY_FENCE_TIER);
  return v === "readonly" || v === "auto" || v === "full" ? v : "auto";
}

/**
 * 设置分区：权限围栏（对齐 Mio 三档围栏原则：一级常规 / 二级隐私提醒 / 三级高敏强制确认）。
 */
export function PermissionsSection() {
  const [tier, setTier] = useState<HarnessFenceTier>(loadDefaultTier);

  function handleChange(next: HarnessFenceTier) {
    setTier(next);
    localStorage.setItem(KEY_FENCE_TIER, next);
  }

  return (
    <div className="flex flex-col gap-4">
      <EntityCard className="flex flex-col gap-3.5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">默认会话执行档位</div>
          <SegmentedPill value={tier} options={TIER_OPTS} onChange={handleChange} size="md" />
        </div>
        <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
          <div className="rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/45 p-3">
            <div className="text-[12.5px] font-semibold text-[var(--mio-text)]">一级 · 常规</div>
            <div className="mt-1 text-[12px] text-[var(--mio-text-muted)]">
              只读查询、工作区文件检索与纯文本处理，安装即放行。
            </div>
          </div>
          <div className="rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/45 p-3">
            <div className="text-[12.5px] font-semibold text-[var(--mio-text)]">二级 · 隐私提醒</div>
            <div className="mt-1 text-[12px] text-[var(--mio-text-muted)]">
              文件写入、外网请求与跨目录读取，需显式授权提示。
            </div>
          </div>
          <div className="rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/45 p-3">
            <div className="text-[12.5px] font-semibold text-[var(--mio-text)]">三级 · 高敏确认</div>
            <div className="mt-1 text-[12px] text-[var(--mio-text-muted)]">
              宿主机命令执行与破坏性操作，强制二次确认并受跨进程沙箱隔离。
            </div>
          </div>
        </div>
      </EntityCard>
    </div>
  );
}
