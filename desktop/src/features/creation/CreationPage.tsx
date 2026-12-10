import { useState } from "react";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { PageHeader } from "@/designsystem/components/PageHeader";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";

type CreationFilter = "all" | "image" | "video";

const FILTER_OPTIONS: readonly SegmentedOption<CreationFilter>[] = [
  { value: "all", label: "全部" },
  { value: "image", label: "图片", icon: <AppIcons.Creation className="h-3.5 w-3.5" /> },
  { value: "video", label: "视频", icon: <AppIcons.Video className="h-3.5 w-3.5" /> },
];

interface CreationPageProps {
  sidebarOpen: boolean;
  onToggleSidebar: () => void;
}

/**
 * 一级页：创作库（图片与视频作品集与生成队列，对齐安卓 `HomeTab.Creation`）。
 */
export function CreationPage({ sidebarOpen, onToggleSidebar }: CreationPageProps) {
  const [filter, setFilter] = useState<CreationFilter>("all");

  return (
    <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
      <PageHeader
        title="创作库"
        sidebarOpen={sidebarOpen}
        onToggleSidebar={onToggleSidebar}
        actions={
          <SegmentedPill value={filter} options={FILTER_OPTIONS} onChange={setFilter} size="sm" />
        }
      />

      <div className="min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto flex w-full max-w-[var(--mio-page-column)] flex-col gap-4">
          <EntityCard className="flex min-h-[360px] flex-col">
            <div className="flex items-center justify-between">
              <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                {filter === "all" ? "全部作品" : filter === "image" ? "图片作品" : "视频作品"}
              </span>
              <span className="text-[12px] text-[var(--mio-text-muted)]">0 项</span>
            </div>
            <div className="flex flex-1 items-center justify-center">
              <EmptyState />
            </div>
          </EntityCard>
        </div>
      </div>
    </div>
  );
}
