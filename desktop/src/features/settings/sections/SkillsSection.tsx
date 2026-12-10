import { useEffect, useState } from "react";
import type { BundledSkill, SkillSummary } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

/**
 * 设置分区：技能（直连总插座 `/api/v1/skills/*`，支持新建/删除与内联编辑 `SKILL.md`）。
 */
export function SkillsSection() {
  const client = useNodeStore((s) => s.client);
  const [skills, setSkills] = useState<SkillSummary[]>([]);
  const [bundled, setBundled] = useState<BundledSkill[]>([]);
  const [selectedName, setSelectedName] = useState<string | null>(null);
  const [content, setContent] = useState("");
  const [newName, setNewName] = useState("");
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload(keepName?: string | null) {
    if (!client) return;
    const [res, bList] = await Promise.all([client.listSkills(), client.listBundledSkills()]);
    setSkills(res.summaries);
    setBundled(bList);
    if (res.errorMessage) setError(res.errorMessage);
    const target = res.summaries.find((s) => s.name === (keepName ?? selectedName)) ?? res.summaries[0] ?? null;
    setSelectedName(target?.name ?? null);
    if (target) {
      setContent(await client.readSkillText(target.name, "SKILL.md").catch(() => ""));
    } else {
      setContent("");
    }
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  if (!client) return <DisconnectedCard />;

  async function handleCreate() {
    if (!client || !newName.trim()) return;
    const name = newName.trim();
    const ok = await client.createSkill(name);
    if (!ok) {
      setError("创建失败（名称可能重复或格式非法）");
      return;
    }
    setNewName("");
    await reload(name);
    setNotice(`已新建技能：${name}`);
  }

  async function handleSave() {
    if (!client || !selectedName) return;
    await client.writeSkillText(selectedName, "SKILL.md", content);
    setNotice("SKILL.md 已保存");
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <EntityCard className="flex items-center gap-2.5">
        <input
          value={newName}
          onChange={(e) => setNewName(e.target.value)}
          onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
          placeholder="新建技能名（kebab-case，如 sql-audit）"
          className={FIELD_CLS}
        />
        <button
          type="button"
          disabled={!newName.trim()}
          onClick={() => void handleCreate()}
          className={PRIMARY_BTN_CLS}
        >
          新建
        </button>
      </EntityCard>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[220px_1fr]">
        <EntityCard padding="sm" className="flex flex-col gap-2">
          <div className="px-1 text-[12px] font-semibold text-[var(--mio-text-muted)]">
            自定义技能（{skills.length}）
          </div>
          {skills.length === 0 ? (
            <EmptyState className="py-4" />
          ) : (
            skills.map((s) => (
              <div
                key={s.name}
                onClick={() => void reload(s.name)}
                className={`flex cursor-pointer items-center justify-between gap-1 rounded-[10px] px-2.5 py-2 text-[12.5px] ${
                  s.name === selectedName
                    ? "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                    : "text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
                }`}
              >
                <span className="truncate font-mono">{s.name}</span>
                <IconButton
                  label="删除技能"
                  size="sm"
                  danger
                  onClick={(e) => {
                    e.stopPropagation();
                    void client.deleteSkill(s.name).then(() => reload(null));
                  }}
                >
                  <AppIcons.Delete className="h-3 w-3" />
                </IconButton>
              </div>
            ))
          )}

          {bundled.length > 0 && (
            <>
              <div className="mt-2 border-t border-[var(--mio-border)]/60 pt-2 px-1 text-[12px] font-semibold text-[var(--mio-text-muted)]">
                内置技能（{bundled.length}）
              </div>
              {bundled.map((b) => (
                <div key={b.id} className="truncate px-2.5 py-1 text-[12px] text-[var(--mio-text-muted)]">
                  {b.name}
                </div>
              ))}
            </>
          )}
        </EntityCard>

        {selectedName ? (
          <EntityCard className="flex flex-col gap-3">
            <div className="flex items-center justify-between">
              <span className="font-mono text-[13px] font-semibold text-[var(--mio-text)]">
                {selectedName}/SKILL.md
              </span>
              <button type="button" onClick={() => void handleSave()} className={PRIMARY_BTN_CLS}>
                保存
              </button>
            </div>
            <textarea
              rows={14}
              value={content}
              onChange={(e) => setContent(e.target.value)}
              className={`${FIELD_CLS} resize-y font-mono text-[12.5px] leading-relaxed`}
            />
          </EntityCard>
        ) : (
          <EntityCard className="flex items-center justify-center py-12">
            <EmptyState />
          </EntityCard>
        )}
      </div>
    </div>
  );
}
