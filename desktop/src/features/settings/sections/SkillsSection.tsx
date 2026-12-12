import { useEffect, useRef, useState } from "react";
import type { BundledSkill, SkillSummary } from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { SkillFilesModal } from "./SkillFilesModal";

interface SkillsSectionProps {
  createSignal: number;
}

/**
 * 设置分区：技能（清爽单列列表 + 右上角 `+` 弹窗新建 + 点击项弹窗编辑 `SKILL.md`）。
 */
export function SkillsSection({ createSignal }: SkillsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [skills, setSkills] = useState<SkillSummary[]>([]);
  const [bundled, setBundled] = useState<BundledSkill[]>([]);
  const [createOpen, setCreateOpen] = useState(false);
  const [newName, setNewName] = useState("");
  const [editingSkill, setEditingSkill] = useState<string | null>(null);
  const [bundledPreview, setBundledPreview] = useState<{ name: string; content: string } | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<SkillSummary | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const [res, bList] = await Promise.all([client.listSkills(), client.listBundledSkills()]);
    setSkills(res.summaries);
    setBundled(bList);
    if (res.errorMessage) setError(res.errorMessage);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setNewName("");
      setCreateOpen(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  function openEditor(name: string) {
    setEditingSkill(name);
  }

  async function handleCreate() {
    if (!client || !newName.trim()) return;
    const name = newName.trim();
    const ok = await client.createSkill(name);
    if (!ok) {
      setError("创建失败（名称可能重复或格式非法）");
      return;
    }
    setCreateOpen(false);
    setNewName("");
    await reload();
    setNotice(`已新建技能：${name}`);
  }

  return (
    <div className="flex flex-col gap-5">
      <StatusBanner error={error} notice={notice} />

      <CardGroup title={`自定义技能（${skills.length}）`} padding="list" divided>
        {skills.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          skills.map((s) => (
            <ListRow
              key={s.name}
              appearance="grouped"
              stopTrailingPropagation
              onClick={() => void openEditor(s.name)}
              leading={<AppIcons.Skill className="h-[18px] w-[18px] text-[var(--mio-accent)]" />}
              title={<span className="font-mono">{s.name}</span>}
              subtitle={s.description || undefined}
              trailing={
                <>
                  <IconButton label="编辑技能" size="sm" onClick={() => void openEditor(s.name)}>
                    <AppIcons.Edit className="h-3.5 w-3.5" />
                  </IconButton>
                  <IconButton
                    label="删除技能"
                    size="sm"
                    danger
                    onClick={() => setDeleteTarget(s)}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </>
              }
            />
          ))
        )}
      </CardGroup>

      {bundled.length > 0 && (
        <CardGroup title={`内置技能（${bundled.length}）`} padding="list" divided>
          {bundled.map((b) => (
            <ListRow
              key={b.id}
              appearance="grouped"
              onClick={() =>
                void client
                  .readBundledSkill(b.id)
                  .then((content) => setBundledPreview({ name: b.name, content }))
                  .catch((e) => setError(e instanceof Error ? e.message : String(e)))
              }
              leading={<AppIcons.Skill className="h-[18px] w-[18px] text-[var(--mio-text-muted)]" />}
              title={b.name}
              subtitle={b.description || undefined}
              trailing={<AppIcons.ChevronRight className="h-4 w-4 text-[var(--mio-text-muted)]" />}
            />
          ))}
        </CardGroup>
      )}

      {/* 右上角 + 呼出：新建技能 */}
      <ModalDialog open={createOpen} onClose={() => setCreateOpen(false)} maxWidthClass="max-w-[400px]">
        <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-[15px] font-semibold text-[var(--mio-text)]">新建技能</span>
          <IconButton label="关闭" size="sm" onClick={() => setCreateOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex flex-col gap-4 p-5">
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
          <div className="flex justify-end gap-2">
            <button type="button" onClick={() => setCreateOpen(false)} className={GHOST_BTN_CLS}>
              取消
            </button>
            <button
              type="button"
              disabled={!newName.trim()}
              onClick={() => void handleCreate()}
              className={PRIMARY_BTN_CLS}
            >
              创建
            </button>
          </div>
        </div>
      </ModalDialog>

      {/* 点击列表项呼出：技能多文件目录树与编辑器 */}
      <SkillFilesModal
        skillName={editingSkill}
        onClose={() => setEditingSkill(null)}
        onSaved={(msg) => setNotice(msg)}
      />

      <ModalDialog
        open={bundledPreview !== null}
        onClose={() => setBundledPreview(null)}
        maxWidthClass="max-w-[600px]"
      >
        {bundledPreview && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-[15px] font-semibold text-[var(--mio-text)]">
                内置技能 · {bundledPreview.name}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setBundledPreview(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <pre className="mio-scroll-reserved max-h-[70vh] select-text whitespace-pre-wrap p-5 font-mono text-[12px] leading-relaxed text-[var(--mio-text)]">
              {bundledPreview.content || "（空内容）"}
            </pre>
          </>
        )}
      </ModalDialog>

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
          await reload();
        }}
      />
    </div>
  );
}
