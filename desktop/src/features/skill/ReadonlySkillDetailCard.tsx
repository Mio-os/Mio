import type { BundledSkill } from "@/api/configTypes";
import type { UnifiedSkillItem } from "@/api/runtimeTypes";
import { AppIcons, Badge, Button, CardGroup, DetailPanelHeader } from "@/designsystem";

const SOURCE_LABELS: Record<string, { label: string; tone: "accent" | "success" | "neutral" }> = {
  plugin: { label: "插件附带技能", tone: "accent" },
  mcp: { label: "MCP 远端技能", tone: "success" },
};

interface BundledSkillDetailCardProps {
  skill: BundledSkill;
  content: string;
  status: "loading" | "ready" | "error";
  loadError?: string;
  onRetry: () => void;
}

/** 只读内置技能详情卡。 */
export function BundledSkillDetailCard({
  skill,
  content,
  status,
  loadError,
  onRetry,
}: BundledSkillDetailCardProps) {
  return (
    <CardGroup bodyClassName="flex flex-col gap-3.5">
      <DetailPanelHeader
        leading={<AppIcons.Skill className="h-5 w-5 text-[var(--mio-text-muted)]" />}
        title={`内置技能 · ${skill.name}`}
        subtitle={skill.description || "系统只读内置技能"}
      />
      {status === "loading" ? (
        <div className="flex min-h-[160px] items-center justify-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
          <AppIcons.Loading className="h-4 w-4 animate-spin text-[var(--mio-accent)]" />
          <span>加载内置技能内容中…</span>
        </div>
      ) : status === "error" ? (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/30 bg-[var(--mio-danger-soft)]/70 px-3.5 py-3 text-mio-sm text-[var(--mio-danger)]">
          <span className="min-w-0 flex-1 break-words">{loadError || "加载内置技能失败"}</span>
          <Button size="sm" variant="secondary" onClick={onRetry}>
            重试
          </Button>
        </div>
      ) : (
        <pre className="mio-scroll-reserved max-h-[56dvh] select-text whitespace-pre-wrap rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/35 p-4 font-mono text-mio-sm leading-relaxed text-[var(--mio-text)]">
          {content || "暂无"}
        </pre>
      )}
    </CardGroup>
  );
}

/** 统一目录中的插件附带 / MCP 远端技能详情卡。 */
export function CatalogSkillDetailCard({ item }: { item: UnifiedSkillItem }) {
  return (
    <CardGroup bodyClassName="flex flex-col gap-3.5">
      <DetailPanelHeader
        leading={<AppIcons.Skill className="h-5 w-5 text-[var(--mio-accent)]" />}
        title={<span className="font-mono">{item.name}</span>}
        subtitle={<span className="font-mono">{item.uri}</span>}
        actions={
          <Badge tone={SOURCE_LABELS[item.source]?.tone ?? "neutral"} size="sm">
            {SOURCE_LABELS[item.source]?.label ?? item.source}
          </Badge>
        }
      />
      {item.description && (
        <div className="text-mio-base leading-relaxed text-[var(--mio-text)]">
          {item.description}
        </div>
      )}
      {item.groupOrServer && (
        <div className="flex items-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
          <span>归属来源：</span>
          <Badge tone="neutral" mono>
            {item.groupOrServer}
          </Badge>
        </div>
      )}
      {(item.toolNames?.length ?? 0) > 0 && (
        <div className="flex flex-col gap-1.5">
          <span className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
            按需揭示工具清单（{item.toolNames!.length}）
          </span>
          <div className="flex flex-wrap gap-1.5">
            {item.toolNames!.map((tool) => (
              <Badge key={tool} tone="outline" mono>
                {tool}
              </Badge>
            ))}
          </div>
        </div>
      )}
      <div className="rounded-mio-sm border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5 py-2.5 text-mio-sm text-[var(--mio-text-muted)]">
        模型在对话中可通过 <span className="font-mono text-[var(--mio-text)]">skill</span> 工具按 URI{" "}
        <span className="font-mono text-[var(--mio-text)]">{item.uri}</span>{" "}
        渐进式加载完整正文并自动揭示关联工具，避免平时占用上下文 Token。
      </div>
    </CardGroup>
  );
}
