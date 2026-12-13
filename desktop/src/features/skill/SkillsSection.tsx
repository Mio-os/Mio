import { useEffect, useRef, useState } from "react";
import type { BundledSkill, SkillSummary } from "@/api/configTypes";
import {
  CardGroup,
  ConfirmDialog,
  DANGER_BTN_CLS,
  DetailPanelHeader,
  EmptyState,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  ListRow,
  MasterDetailLayout,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "@/designsystem";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { useNodeStore } from "@/store/nodeStore";
import { SkillFilesPanel } from "./SkillFilesPanel";

type ActiveSkillSelection =
  | { kind: "custom"; skill: SkillSummary }
  | { kind: "bundled"; skill: BundledSkill; content: string }
  | { kind: "create" }
  | null;

interface SkillsSectionProps {
  createSignal: number;
}

/**
 * 功能配置 · 技能（独立模块 `features/skill`，主从双栏原位新建/查看内置/多文件编辑，零弹窗）。
 */
export function SkillsSection({ createSignal }: SkillsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [skills, setSkills] = useState<SkillSummary[]>([]);
  const [bundled, setBundled] = useState<BundledSkill[]>([]);
  const [selection, setSelection] = useState<ActiveSkillSelection>(null);
  const [newName, setNewName] = useState("");
  const [deleteTarget, setDeleteTarget] = useState<SkillSummary | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function selectBundled(b: BundledSkill) {
    if (!client) return;
    try {
      const content = await client.readBundledSkill(b.id);
      setSelection({ kind: "bundled", skill: b, content });
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function reload(preferCustomName?: string | null) {
    if (!client) return;
    const [res, bList] = await Promise.all([client.listSkills(), client.listBundledSkills()]);
    setSkills(res.summaries);
    setBundled(bList);
    if (res.errorMessage) setError(res.errorMessage);
    if (preferCustomName) {
      const hit = res.summaries.find((s) => s.name === preferCustomName);
      if (hit) {
        setSelection({ kind: "custom", skill: hit });
        return;
      }
    }
    if (res.summaries.length > 0) {
      setSelection({ kind: "custom", skill: res.summaries[0] });
    } else if (bList.length > 0) {
      await selectBundled(bList[0]);
    } else {
      setSelection(null);
    }
  }

  useEffect(() => {
    if (!client) return;
    reload(null).catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setNewName("");
      setSelection({ kind: "create" });
      setNotice(null);
      setError(null);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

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

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        listTitle={`技能（${skills.length + bundled.length}）`}
        listEmpty={skills.length === 0 && bundled.length === 0 && selection?.kind !== "create"}
        listContent={
          <div className="flex flex-col gap-2">
            {skills.length > 0 && (
              <div className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-[11px] font-medium text-[var(--mio-text-muted)]">
                  自定义技能（{skills.length}）
                </div>
                {skills.map((s) => (
                  <ListRow
                    key={s.name}
                    appearance="grouped"
                    active={selection?.kind === "custom" && selection.skill.name === s.name}
                    onClick={() => setSelection({ kind: "custom", skill: s })}
                    leading={<AppIcons.Skill className="h-4 w-4 text-[var(--mio-accent)]" />}
                    title={<span className="font-mono">{s.name}</span>}
                    subtitle={s.description || undefined}
                  />
                ))}
              </div>
            )}
            {bundled.length > 0 && (
              <div className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-[11px] font-medium text-[var(--mio-text-muted)]">
                  内置技能（{bundled.length}）
                </div>
                {bundled.map((b) => (
                  <ListRow
                    key={b.id}
                    appearance="grouped"
                    active={selection?.kind === "bundled" && selection.skill.id === b.id}
                    onClick={() => void selectBundled(b)}
                    leading={<AppIcons.Skill className="h-4 w-4 text-[var(--mio-text-muted)]" />}
                    title={b.name}
                    subtitle={b.description || undefined}
                  />
                ))}
              </div>
            )}
          </div>
        }
        detailContent={
          selection?.kind === "create" ? (
            <CardGroup bodyClassName="flex flex-col gap-4">
              <DetailPanelHeader
                leading={<AppIcons.Skill className="h-5 w-5 text-[var(--mio-accent)]" />}
                title="新建自定义技能"
                subtitle="创建后自动生成 SKILL.md 并可在右侧管理附属脚本与文档"
              />
              <FieldLabel label="技能名称（kebab-case）">
                <input
                  autoFocus
                  value={newName}
                  onChange={(e) => setNewName(e.target.value)}
                  onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
                  placeholder="如：sql-audit"
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>
              <div className="flex justify-end gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                <button
                  type="button"
                  onClick={() => void reload(null)}
                  className={GHOST_BTN_CLS}
                >
                  取消
                </button>
                <button
                  type="button"
                  disabled={!newName.trim()}
                  onClick={() => void handleCreate()}
                  className={PRIMARY_BTN_CLS}
                >
                  创建技能
                </button>
              </div>
            </CardGroup>
          ) : selection?.kind === "custom" ? (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={<AppIcons.Skill className="h-5 w-5 text-[var(--mio-accent)]" />}
                title={<span className="font-mono">{selection.skill.name}</span>}
                subtitle={selection.skill.description || "自定义技能目录"}
                actions={
                  <button
                    type="button"
                    onClick={() => setDeleteTarget(selection.skill)}
                    className={DANGER_BTN_CLS}
                  >
                    删除技能
                  </button>
                }
              />
              <SkillFilesPanel
                skillName={selection.skill.name}
                onSaved={(msg) => setNotice(msg)}
              />
            </CardGroup>
          ) : selection?.kind === "bundled" ? (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={<AppIcons.Skill className="h-5 w-5 text-[var(--mio-text-muted)]" />}
                title={`内置技能 · ${selection.skill.name}`}
                subtitle={selection.skill.description || "系统只读内置技能"}
              />
              <pre className="mio-scroll-reserved max-h-[460px] select-text whitespace-pre-wrap rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/35 p-4 font-mono text-[12px] leading-relaxed text-[var(--mio-text)]">
                {selection.content || "（空内容）"}
              </pre>
            </CardGroup>
          ) : (
            <CardGroup title="技能详情">
              <EmptyState className="py-10" />
            </CardGroup>
          )
        }
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除自定义技能？"
        description={
          deleteTarget
            ? `确定删除技能「${deleteTarget.name}」及其全部脚本与说明文件？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          const name = deleteTarget.name;
          setDeleteTarget(null);
          await client.deleteSkill(name);
          setNotice(`已删除技能：${name}`);
          await reload(null);
        }}
      />
    </div>
  );
}
