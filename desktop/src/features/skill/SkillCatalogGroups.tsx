import type { ReactNode } from "react";
import type { BundledSkill, SkillSummary } from "@/api/configTypes";
import type { UnifiedSkillItem } from "@/api/runtimeTypes";
import { AppIcons, Badge, ListRow } from "@/designsystem";

interface SkillCatalogGroupsProps {
  customSkills: SkillSummary[];
  pluginSkills: UnifiedSkillItem[];
  mcpSkills: UnifiedSkillItem[];
  bundledSkills: BundledSkill[];
  activeCustomName: string | null;
  activeCatalogUri: string | null;
  activeBundledId: string | null;
  onSelectCustom: (skill: SkillSummary) => void;
  onSelectCatalog: (item: UnifiedSkillItem) => void;
  onSelectBundled: (skill: BundledSkill) => void;
  projectGroupSlot: ReactNode;
}

/** 统一技能目录左侧分组列表（自定义 / 项目 / 插件附带 / MCP 远端 / 内置）。 */
export function SkillCatalogGroups({
  customSkills,
  pluginSkills,
  mcpSkills,
  bundledSkills,
  activeCustomName,
  activeCatalogUri,
  activeBundledId,
  onSelectCustom,
  onSelectCatalog,
  onSelectBundled,
  projectGroupSlot,
}: SkillCatalogGroupsProps) {
  return (
    <div className="flex flex-col gap-2">
      {customSkills.length > 0 && (
        <div className="flex flex-col gap-0.5">
          <div className="px-2.5 pb-0.5 pt-1 text-mio-xs font-medium text-[var(--mio-text-muted)]">
            自定义技能（{customSkills.length}）
          </div>
          {customSkills.map((s) => (
            <ListRow
              key={s.name}
              appearance="grouped"
              active={activeCustomName === s.name}
              onClick={() => onSelectCustom(s)}
              leading={<AppIcons.Skill className="h-4 w-4 text-[var(--mio-accent)]" />}
              title={<span className="font-mono">{s.name}</span>}
              subtitle={s.description || undefined}
            />
          ))}
        </div>
      )}
      {projectGroupSlot}
      {pluginSkills.length > 0 && (
        <div className="flex flex-col gap-0.5">
          <div className="px-2.5 pb-0.5 pt-1 text-mio-xs font-medium text-[var(--mio-text-muted)]">
            插件附带技能（{pluginSkills.length}）
          </div>
          {pluginSkills.map((item) => (
            <ListRow
              key={item.uri}
              appearance="grouped"
              active={activeCatalogUri === item.uri}
              onClick={() => onSelectCatalog(item)}
              leading={<AppIcons.Layers className="h-4 w-4 text-[var(--mio-accent)]" />}
              title={<span className="font-mono">{item.name}</span>}
              badge={item.groupOrServer ? <Badge tone="accent">{item.groupOrServer}</Badge> : undefined}
              subtitle={item.description || undefined}
            />
          ))}
        </div>
      )}
      {mcpSkills.length > 0 && (
        <div className="flex flex-col gap-0.5">
          <div className="px-2.5 pb-0.5 pt-1 text-mio-xs font-medium text-[var(--mio-text-muted)]">
            MCP 远端技能（{mcpSkills.length}）
          </div>
          {mcpSkills.map((item) => (
            <ListRow
              key={item.uri}
              appearance="grouped"
              active={activeCatalogUri === item.uri}
              onClick={() => onSelectCatalog(item)}
              leading={<AppIcons.Plugin className="h-4 w-4 text-[var(--mio-success)]" />}
              title={<span className="font-mono">{item.name}</span>}
              badge={item.groupOrServer ? <Badge tone="success">{item.groupOrServer}</Badge> : undefined}
              subtitle={item.description || undefined}
            />
          ))}
        </div>
      )}
      {bundledSkills.length > 0 && (
        <div className="flex flex-col gap-0.5">
          <div className="px-2.5 pb-0.5 pt-1 text-mio-xs font-medium text-[var(--mio-text-muted)]">
            内置技能（{bundledSkills.length}）
          </div>
          {bundledSkills.map((b) => (
            <ListRow
              key={b.id}
              appearance="grouped"
              active={activeBundledId === b.id}
              onClick={() => onSelectBundled(b)}
              leading={<AppIcons.Skill className="h-4 w-4 text-[var(--mio-text-muted)]" />}
              title={b.name}
              subtitle={b.description || undefined}
            />
          ))}
        </div>
      )}
    </div>
  );
}
