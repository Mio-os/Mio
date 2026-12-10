import { useState } from "react";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { PageHeader } from "@/designsystem/components/PageHeader";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";

type UsageRange = "today" | "7d" | "30d" | "all";

const RANGE_OPTIONS: readonly SegmentedOption<UsageRange>[] = [
  { value: "today", label: "今日" },
  { value: "7d", label: "7 天" },
  { value: "30d", label: "30 天" },
  { value: "all", label: "全部" },
];

interface HomePageProps {
  sidebarOpen: boolean;
  onToggleSidebar: () => void;
}

/**
 * 一级页：主页（用量与工作区总览，对齐安卓 `HomeTab.Home`）。
 */
export function HomePage({ sidebarOpen, onToggleSidebar }: HomePageProps) {
  const [range, setRange] = useState<UsageRange>("7d");
  const workspaces = useChatStore((s) => s.workspaces);
  const sessions = useChatStore((s) => s.sessions);
  const models = useChatStore((s) => s.models);

  return (
    <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
      <PageHeader
        title="主页"
        sidebarOpen={sidebarOpen}
        onToggleSidebar={onToggleSidebar}
        actions={
          <SegmentedPill value={range} options={RANGE_OPTIONS} onChange={setRange} size="sm" />
        }
      />

      <div className="min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto flex w-full max-w-[920px] flex-col gap-5">
          {/* 顶部三联概览指标卡 */}
          <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-3">
            <EntityCard>
              <div className="flex items-center justify-between text-[12px] text-[var(--mio-text-muted)]">
                <span>工作区</span>
                <AppIcons.Workspace className="h-4 w-4 text-[var(--mio-accent)]" />
              </div>
              <div className="mt-2 text-[24px] font-semibold tracking-tight text-[var(--mio-text)]">
                {workspaces.length}
              </div>
            </EntityCard>

            <EntityCard>
              <div className="flex items-center justify-between text-[12px] text-[var(--mio-text-muted)]">
                <span>会话总数</span>
                <AppIcons.Chat className="h-4 w-4 text-[var(--mio-accent)]" />
              </div>
              <div className="mt-2 text-[24px] font-semibold tracking-tight text-[var(--mio-text)]">
                {sessions.length}
              </div>
            </EntityCard>

            <EntityCard>
              <div className="flex items-center justify-between text-[12px] text-[var(--mio-text-muted)]">
                <span>可用模型</span>
                <AppIcons.Model className="h-4 w-4 text-[var(--mio-accent)]" />
              </div>
              <div className="mt-2 text-[24px] font-semibold tracking-tight text-[var(--mio-text)]">
                {models.length}
              </div>
            </EntityCard>
          </div>

          {/* Token 消耗与模型分布卡片（接入 `/api/v1/usage` 后直出数据） */}
          <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
            <EntityCard className="flex min-h-[220px] flex-col">
              <div className="flex items-center justify-between">
                <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                  Token 消耗趋势
                </span>
                <AppIcons.Usage className="h-4 w-4 text-[var(--mio-text-muted)]" />
              </div>
              <div className="flex flex-1 items-center justify-center">
                <EmptyState />
              </div>
            </EntityCard>

            <EntityCard className="flex min-h-[220px] flex-col">
              <div className="flex items-center justify-between">
                <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                  模型用量分布
                </span>
                <AppIcons.Layers className="h-4 w-4 text-[var(--mio-text-muted)]" />
              </div>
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
