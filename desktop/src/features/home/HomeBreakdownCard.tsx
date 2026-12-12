import { useMemo, useState } from "react";
import type { AssistantUsageSummary, ModelUsageSummary } from "@/api/configTypes";
import { EntityIcon } from "@/designsystem";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";
import { useAssistantAvatarMap } from "@/shared/media/assistantAvatar";
import { useNodeStore } from "@/store/nodeStore";
import { formatCompactCount } from "./homeMetrics";

type BreakdownTab = "assistant" | "model";

const DEFAULT_VISIBLE_LIMIT = 5;

const TAB_OPTIONS: readonly SegmentedOption<BreakdownTab>[] = [
  { value: "assistant", label: "按角色卡" },
  { value: "model", label: "按模型" },
];

interface HomeBreakdownCardProps {
  models: ModelUsageSummary[];
  assistants: AssistantUsageSummary[];
}

/**
 * 首页双维度用量分布卡（1:1 对齐安卓 `HomeBreakdownCard.kt`）：
 * - 默认折叠为 Top 5，超出时提供原地「展开全部 (N)」/「收起」；
 * - 模型行严格以 `modelWireId` 为主标题、`displayName` 放副标；
 * - 角色卡行真实加载服务端头像并展示消息数；
 * - 统一展示占总用量百分比 (%) 与 Top 1 主色条区分。
 */
export function HomeBreakdownCard({ models, assistants }: HomeBreakdownCardProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const [tab, setTab] = useState<BreakdownTab>("model");
  const [expanded, setExpanded] = useState(false);

  const sortedModels = useMemo(
    () =>
      [...models].sort(
        (a, b) => b.promptTokens + b.completionTokens - (a.promptTokens + a.completionTokens),
      ),
    [models],
  );
  const sortedAssistants = useMemo(
    () =>
      [...assistants].sort(
        (a, b) => b.promptTokens + b.completionTokens - (a.promptTokens + a.completionTokens),
      ),
    [assistants],
  );

  const avatarRefs = useMemo(
    () => sortedAssistants.map((a) => ({ id: a.assistantId, avatar: a.avatar })),
    [sortedAssistants],
  );
  const avatarMap = useAssistantAvatarMap(client, activeNodeId, avatarRefs);

  const sumModelTok = useMemo(
    () => sortedModels.reduce((acc, m) => acc + m.promptTokens + m.completionTokens, 0),
    [sortedModels],
  );
  const sumAsstTok = useMemo(
    () => sortedAssistants.reduce((acc, a) => acc + a.promptTokens + a.completionTokens, 0),
    [sortedAssistants],
  );

  const maxModelTok = Math.max(
    ...sortedModels.map((m) => m.promptTokens + m.completionTokens),
    1,
  );
  const maxAsstTok = Math.max(
    ...sortedAssistants.map((a) => a.promptTokens + a.completionTokens),
    1,
  );

  const visibleModels = expanded ? sortedModels : sortedModels.slice(0, DEFAULT_VISIBLE_LIMIT);
  const visibleAssistants = expanded
    ? sortedAssistants
    : sortedAssistants.slice(0, DEFAULT_VISIBLE_LIMIT);
  const totalCount = tab === "model" ? sortedModels.length : sortedAssistants.length;
  const hasMore = totalCount > DEFAULT_VISIBLE_LIMIT;

  return (
    <div className="mio-slot-card flex flex-col gap-3.5 rounded-[20px] p-5">
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <AppIcons.Layers className="h-[18px] w-[18px] text-[var(--mio-accent)]" />
          <span className="text-[14px] font-semibold text-[var(--mio-text)]">用量分布</span>
        </div>
        <SegmentedPill
          value={tab}
          options={TAB_OPTIONS}
          onChange={(next) => {
            setTab(next);
            setExpanded(false);
          }}
          size="sm"
        />
      </div>

      {tab === "model" ? (
        sortedModels.length === 0 ? (
          <div className="flex min-h-[200px] flex-1 items-center justify-center">
            <EmptyState />
          </div>
        ) : (
          <div className="flex flex-col gap-3">
            {visibleModels.map((m, idx) => {
              const total = m.promptTokens + m.completionTokens;
              const barPct = Math.max(4, Math.round((total / maxModelTok) * 100));
              const sharePct = sumModelTok > 0 ? Math.round((total / sumModelTok) * 100) : 0;
              const subParts = [
                m.displayName && m.displayName !== m.modelWireId ? m.displayName : null,
                `${m.requestCount} 次请求`,
              ].filter(Boolean);
              return (
                <div key={m.modelWireId} className="flex flex-col gap-1.5">
                  <div className="flex items-center justify-between gap-2 text-[12.5px]">
                    <span className="flex min-w-0 items-center gap-2">
                      <span className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-[var(--mio-surface-container)]">
                        <ModelBrandIcon
                          wireId={m.modelWireId}
                          name={m.displayName}
                          className="h-3.5 w-3.5"
                        />
                      </span>
                      <span className="min-w-0">
                        <span className="block truncate font-mono text-[12.5px] font-medium text-[var(--mio-text)]">
                          {m.modelWireId}
                        </span>
                        <span className="block truncate text-[11px] text-[var(--mio-text-muted)]">
                          {subParts.join(" · ")}
                        </span>
                      </span>
                    </span>
                    <span className="shrink-0 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                      {formatCompactCount(total)} · {sharePct}%
                    </span>
                  </div>
                  <div className="h-1.5 w-full overflow-hidden rounded-full bg-[var(--mio-surface-container)]">
                    <div
                      style={{ width: `${barPct}%` }}
                      className={`h-full rounded-full transition-[width] duration-300 ${
                        idx === 0 ? "bg-[var(--mio-accent)]" : "bg-[var(--mio-accent)]/55"
                      }`}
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
          {visibleAssistants.map((a, idx) => {
            const total = a.promptTokens + a.completionTokens;
            const barPct = Math.max(4, Math.round((total / maxAsstTok) * 100));
            const sharePct = sumAsstTok > 0 ? Math.round((total / sumAsstTok) * 100) : 0;
            const msgCount = a.userMessages + a.assistantMessages;
            return (
              <div key={a.assistantId} className="flex flex-col gap-1.5">
                <div className="flex items-center justify-between gap-2 text-[12.5px]">
                  <span className="flex min-w-0 items-center gap-2">
                    <EntityIcon
                      name={a.name || a.assistantId}
                      image={avatarMap[a.assistantId]}
                      size={24}
                      shape="circle"
                    />
                    <span className="min-w-0">
                      <span className="block truncate font-medium text-[var(--mio-text)]">
                        {a.name || a.assistantId}
                      </span>
                      <span className="block truncate text-[11px] text-[var(--mio-text-muted)]">
                        {msgCount} 条消息 · {a.requestCount} 次请求
                      </span>
                    </span>
                  </span>
                  <span className="shrink-0 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                    {formatCompactCount(total)} · {sharePct}%
                  </span>
                </div>
                <div className="h-1.5 w-full overflow-hidden rounded-full bg-[var(--mio-surface-container)]">
                  <div
                    style={{ width: `${barPct}%` }}
                    className={`h-full rounded-full transition-[width] duration-300 ${
                      idx === 0 ? "bg-[var(--mio-accent)]" : "bg-[var(--mio-accent)]/55"
                    }`}
                  />
                </div>
              </div>
            );
          })}
        </div>
      )}

      {hasMore && (
        <button
          type="button"
          onClick={() => setExpanded((v) => !v)}
          className="mio-tactile mt-1 flex w-full cursor-pointer items-center justify-center gap-1 rounded-[10px] border border-[var(--mio-border)]/70 py-1.5 text-[12px] text-[var(--mio-text-muted)]"
        >
          <span>{expanded ? "收起" : `展开全部 (${totalCount})`}</span>
        </button>
      )}
    </div>
  );
}
