import { useState } from "react";
import type { AssistantUsageSummary, ModelUsageSummary } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";

type BreakdownTab = "model" | "assistant";

const TAB_OPTIONS: readonly SegmentedOption<BreakdownTab>[] = [
  { value: "model", label: "按模型" },
  { value: "assistant", label: "按角色卡" },
];

interface HomeBreakdownCardProps {
  models: ModelUsageSummary[];
  assistants: AssistantUsageSummary[];
}

function formatCompact(n: number): string {
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
  if (n >= 10_000) return `${(n / 1_000).toFixed(1)}K`;
  return n.toLocaleString();
}

/**
 * 首页双维度用量分布卡（模型 / 角色卡，随顶部时间窗口同步联动）。
 */
export function HomeBreakdownCard({ models, assistants }: HomeBreakdownCardProps) {
  const [tab, setTab] = useState<BreakdownTab>("model");

  const sortedModels = [...models].sort(
    (a, b) => b.promptTokens + b.completionTokens - (a.promptTokens + a.completionTokens),
  );
  const sortedAssistants = [...assistants].sort(
    (a, b) => b.promptTokens + b.completionTokens - (a.promptTokens + a.completionTokens),
  );

  const maxModelTok = Math.max(
    ...sortedModels.map((m) => m.promptTokens + m.completionTokens),
    1,
  );
  const maxAsstTok = Math.max(
    ...sortedAssistants.map((a) => a.promptTokens + a.completionTokens),
    1,
  );

  return (
    <div
      style={{ boxShadow: "var(--mio-shadow-card)" }}
      className="flex flex-col gap-3.5 rounded-[20px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface)] p-5"
    >
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <AppIcons.Layers className="h-[18px] w-[18px] text-[var(--mio-accent)]" />
          <span className="text-[14px] font-semibold text-[var(--mio-text)]">用量分布</span>
        </div>
        <SegmentedPill value={tab} options={TAB_OPTIONS} onChange={setTab} size="sm" />
      </div>

      {tab === "model" ? (
        sortedModels.length === 0 ? (
          <div className="flex min-h-[200px] flex-1 items-center justify-center">
            <EmptyState />
          </div>
        ) : (
          <div className="flex flex-col gap-3">
            {sortedModels.map((m) => {
              const total = m.promptTokens + m.completionTokens;
              const pct = Math.max(4, Math.round((total / maxModelTok) * 100));
              return (
                <div key={m.modelWireId} className="flex flex-col gap-1.5">
                  <div className="flex items-center justify-between gap-2 text-[12.5px]">
                    <span className="flex min-w-0 items-center gap-2">
                      <ModelBrandIcon
                        wireId={m.modelWireId}
                        name={m.displayName}
                        className="h-4 w-4 shrink-0"
                      />
                      <span className="truncate font-medium text-[var(--mio-text)]">
                        {m.displayName || m.modelWireId}
                      </span>
                    </span>
                    <span className="shrink-0 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                      {formatCompact(total)} tok · {m.requestCount} 次
                    </span>
                  </div>
                  <div className="h-1.5 w-full overflow-hidden rounded-full bg-[var(--mio-surface-container)]">
                    <div
                      style={{ width: `${pct}%` }}
                      className="h-full rounded-full bg-[var(--mio-accent)] transition-[width] duration-300"
                    />
                  </div>
                </div>
              );
            })}
          </div>
        )
      ) : sortedAssistants.length === 0 ? (
        <div className="flex min-h-[200px] flex-1 items-center justify-center">
          <EmptyState />
        </div>
      ) : (
        <div className="flex flex-col gap-3">
          {sortedAssistants.map((a) => {
            const total = a.promptTokens + a.completionTokens;
            const pct = Math.max(4, Math.round((total / maxAsstTok) * 100));
            return (
              <div key={a.assistantId} className="flex flex-col gap-1.5">
                <div className="flex items-center justify-between gap-2 text-[12.5px]">
                  <span className="flex min-w-0 items-center gap-2">
                    <AppIcons.Assistant className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                    <span className="truncate font-medium text-[var(--mio-text)]">
                      {a.name || a.assistantId}
                    </span>
                  </span>
                  <span className="shrink-0 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                    {formatCompact(total)} tok · {a.requestCount} 次
                  </span>
                </div>
                <div className="h-1.5 w-full overflow-hidden rounded-full bg-[var(--mio-surface-container)]">
                  <div
                    style={{ width: `${pct}%` }}
                    className="h-full rounded-full bg-[var(--mio-accent)] transition-[width] duration-300"
                  />
                </div>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
