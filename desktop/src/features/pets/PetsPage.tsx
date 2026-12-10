import { useState } from "react";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { PageHeader } from "@/designsystem/components/PageHeader";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";

interface PetsPageProps {
  sidebarOpen: boolean;
  onToggleSidebar: () => void;
}

/**
 * 一级页：桌宠（形象包管理与桌面悬浮控制，对齐安卓 `HomeTab.Pets`）。
 */
export function PetsPage({ sidebarOpen, onToggleSidebar }: PetsPageProps) {
  const [overlayEnabled, setOverlayEnabled] = useState(false);
  const [speechBubble, setSpeechBubble] = useState(true);

  return (
    <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
      <PageHeader
        title="桌宠"
        sidebarOpen={sidebarOpen}
        onToggleSidebar={onToggleSidebar}
      />

      <div className="min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto grid w-full max-w-[var(--mio-page-column)] grid-cols-1 gap-4 lg:grid-cols-[1.2fr_1fr]">
          {/* 形象预览舞台 */}
          <EntityCard className="flex min-h-[300px] flex-col">
            <div className="flex items-center justify-between">
              <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">预览舞台</span>
              <AppIcons.Pets className="h-4 w-4 text-[var(--mio-accent)]" />
            </div>
            <div className="mt-3 flex flex-1 items-center justify-center rounded-[12px] bg-[var(--mio-surface-container)]/60">
              <EmptyState />
            </div>
          </EntityCard>

          {/* 右侧控制与形象包列表 */}
          <div className="flex flex-col gap-4">
            <EntityCard className="flex flex-col gap-3">
              <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">悬浮控制</div>
              <div className="flex items-center justify-between">
                <span className="text-[13px] text-[var(--mio-text)]">启用桌面悬浮宠</span>
                <TactileSwitch
                  checked={overlayEnabled}
                  onChange={setOverlayEnabled}
                  label="启用桌面悬浮宠"
                />
              </div>
              <div className="flex items-center justify-between">
                <span className="text-[13px] text-[var(--mio-text)]">状态气泡</span>
                <TactileSwitch
                  checked={speechBubble}
                  onChange={setSpeechBubble}
                  label="状态气泡"
                />
              </div>
            </EntityCard>

            <EntityCard className="flex min-h-[168px] flex-1 flex-col">
              <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">形象包</div>
              <div className="flex flex-1 items-center justify-center">
                <EmptyState />
              </div>
            </EntityCard>
          </div>
        </div>
      </div>
    </div>
  );
}
