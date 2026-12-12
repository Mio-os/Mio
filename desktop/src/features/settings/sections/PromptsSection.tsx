import { useEffect, useRef, useState } from "react";
import type { RegexGroupWithCount, RegexScript, TavernPreset } from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";

/** 三套系统内置预设严禁删除（1:1 对齐双核 `BUILTIN_PRESET_IDS`）。 */
export const BUILTIN_PRESET_IDS = new Set([
  "builtin_default",
  "builtin_zcode",
  "builtin_memory",
]);

interface PromptsSectionProps {
  mode: "presets" | "regex";
  createSignal: number;
}

/**
 * 提示注入子页簇：由左侧树形二级展开拆为「提示预设」与「显示正则」，统一列表 + 右上角 `+` 弹窗新建。
 */
export function PromptsSection({ mode, createSignal }: PromptsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [editingPreset, setEditingPreset] = useState<TavernPreset | null>(null);
  const [regexes, setRegexes] = useState<RegexScript[]>([]);
  const [regexGroups, setRegexGroups] = useState<RegexGroupWithCount[]>([]);
  const [newGroupName, setNewGroupName] = useState("");
  const [renamingGroup, setRenamingGroup] = useState<{ id: string; name: string } | null>(null);
  const [regexCreateOpen, setRegexCreateOpen] = useState(false);
  const [newRegexName, setNewRegexName] = useState("");
  const [newFind, setNewFind] = useState("");
  const [newReplace, setNewReplace] = useState("");
  const [deletePresetTarget, setDeletePresetTarget] = useState<TavernPreset | null>(null);
  const [deleteGroupTarget, setDeleteGroupTarget] = useState<RegexGroupWithCount | null>(null);
  const [deleteRegexTarget, setDeleteRegexTarget] = useState<RegexScript | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const [p, r, g] = await Promise.all([
      client.listPresets(),
      client.listRegexScripts(),
      client.listRegexGroups(),
    ]);
    setPresets(p);
    setRegexes(r);
    setRegexGroups(g);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      if (mode === "presets") {
        setEditingPreset({
          id: `preset-${Date.now()}`,
          name: "新预设",
          squashSystemMessages: false,
          entries: [
            {
              entryIndex: 0,
              identifier: "main",
              name: "主指令",
              enabled: true,
              role: "system",
              content: "",
              mounted: true,
            },
          ],
        });
      } else {
        setNewRegexName("");
        setNewFind("");
        setNewReplace("");
        setRegexCreateOpen(true);
      }
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, mode]);

  if (!client) return <DisconnectedCard />;

  async function handleSavePreset() {
    if (!client || !editingPreset) return;
    try {
      await client.upsertPreset(editingPreset);
      setEditingPreset(null);
      await reload();
      setNotice("预设已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleAddRegex() {
    if (!client || !newRegexName.trim() || !newFind.trim()) return;
    try {
      await client.upsertRegexScript({
        id: `rx-${Date.now()}`,
        name: newRegexName.trim(),
        scope: "GLOBAL",
        findRegex: newFind,
        replaceString: newReplace,
        trimStrings: [],
        placement: ["AI_OUTPUT"],
        disabled: false,
        sortOrder: regexes.length,
      });
      setRegexCreateOpen(false);
      await reload();
      setNotice("正则脚本已添加");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  if (mode === "presets") {
    return (
      <div className="flex flex-col gap-4">
        <StatusBanner error={error} notice={notice} />
        <CardGroup title={`提示预设（${presets.length}）`} padding="list" divided>
          {presets.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            presets.map((p) => {
              const isBuiltin = BUILTIN_PRESET_IDS.has(p.id);
              return (
                <ListRow
                  key={p.id}
                  appearance="grouped"
                  stopTrailingPropagation
                  onClick={() =>
                    setEditingPreset({ ...p, entries: p.entries.map((e) => ({ ...e })) })
                  }
                  leading={<AppIcons.Preset className="h-[18px] w-[18px] text-[var(--mio-accent)]" />}
                  title={p.name}
                  badge={
                    isBuiltin ? (
                      <span className="rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-[10px] text-[var(--mio-text-muted)]">
                        内置
                      </span>
                    ) : undefined
                  }
                  subtitle={`${p.entries.length} 条目`}
                  trailing={
                    !isBuiltin ? (
                      <IconButton
                        label="删除预设"
                        size="sm"
                        danger
                        onClick={() => setDeletePresetTarget(p)}
                      >
                        <AppIcons.Delete className="h-3.5 w-3.5" />
                      </IconButton>
                    ) : undefined
                  }
                />
              );
            })
          )}
        </CardGroup>

        <ModalDialog
          open={editingPreset !== null}
          onClose={() => setEditingPreset(null)}
          maxWidthClass="max-w-[620px]"
        >
          {editingPreset && (
            <>
              <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
                <span className="text-[15px] font-semibold text-[var(--mio-text)]">编辑提示预设</span>
                <IconButton label="关闭" size="sm" onClick={() => setEditingPreset(null)}>
                  <AppIcons.Close className="h-4 w-4" />
                </IconButton>
              </div>
              <div className="flex max-h-[70vh] flex-col gap-3.5 overflow-y-auto p-5">
                <FieldLabel label="预设名称">
                  <input
                    value={editingPreset.name}
                    onChange={(e) => setEditingPreset({ ...editingPreset, name: e.target.value })}
                    className={FIELD_CLS}
                  />
                </FieldLabel>

                <div className="flex items-center justify-between">
                  <span className="text-[12.5px] text-[var(--mio-text)]">合并连续 System 消息</span>
                  <TactileSwitch
                    checked={editingPreset.squashSystemMessages}
                    onChange={(v) => setEditingPreset({ ...editingPreset, squashSystemMessages: v })}
                    label="合并 System 消息"
                  />
                </div>

                <div className="flex flex-col gap-2">
                  {editingPreset.entries.map((entry, idx) => (
                    <div
                      key={entry.identifier}
                      className="rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/40 p-3"
                    >
                      <div className="mb-2 flex items-center justify-between gap-2">
                        <span className="text-[12.5px] font-medium text-[var(--mio-text)]">
                          {entry.name || entry.identifier}
                        </span>
                        <TactileSwitch
                          checked={entry.enabled}
                          onChange={(v) => {
                            const entries = editingPreset.entries.map((it, i) =>
                              i === idx ? { ...it, enabled: v } : it,
                            );
                            setEditingPreset({ ...editingPreset, entries });
                          }}
                          label={entry.name || entry.identifier}
                        />
                      </div>
                      {!entry.marker && (
                        <textarea
                          rows={3}
                          value={entry.content}
                          onChange={(e) => {
                            const entries = editingPreset.entries.map((it, i) =>
                              i === idx ? { ...it, content: e.target.value } : it,
                            );
                            setEditingPreset({ ...editingPreset, entries });
                          }}
                          className={`${FIELD_CLS} resize-y font-mono text-[12px]`}
                        />
                      )}
                    </div>
                  ))}
                </div>

                <div className="flex justify-end gap-2 pt-1">
                  <button type="button" onClick={() => setEditingPreset(null)} className={GHOST_BTN_CLS}>
                    取消
                  </button>
                  <button type="button" onClick={() => void handleSavePreset()} className={PRIMARY_BTN_CLS}>
                    保存预设
                  </button>
                </div>
              </div>
            </>
          )}
        </ModalDialog>

        <ConfirmDialog
          open={deletePresetTarget !== null}
          title="删除提示预设？"
          description={
            deletePresetTarget
              ? `确定删除预设「${deletePresetTarget.name}」？此操作不可撤销。`
              : undefined
          }
          confirmLabel="删除"
          danger
          onClose={() => setDeletePresetTarget(null)}
          onConfirm={async () => {
            if (!client || !deletePresetTarget) return;
            const target = deletePresetTarget;
            setDeletePresetTarget(null);
            await client.deletePreset(target.id);
            await reload();
            setNotice(`已删除预设：${target.name}`);
          }}
        />
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />
      <CardGroup
        title={`正则分组（${regexGroups.length}）`}
        bodyClassName="flex flex-col gap-2.5"
      >
        <div className="flex items-center gap-2">
          <input
            value={newGroupName}
            onChange={(e) => setNewGroupName(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && newGroupName.trim()) {
                void client
                  .createRegexGroup(newGroupName.trim())
                  .then(() => {
                    setNewGroupName("");
                    return reload();
                  })
                  .catch((err) => setError(String(err)));
              }
            }}
            placeholder="新建分组名称…"
            className={`${FIELD_CLS} flex-1`}
          />
          <button
            type="button"
            disabled={!newGroupName.trim()}
            onClick={() =>
              void client
                .createRegexGroup(newGroupName.trim())
                .then(() => {
                  setNewGroupName("");
                  return reload();
                })
                .catch((err) => setError(String(err)))
            }
            className={GHOST_BTN_CLS}
          >
            + 分组
          </button>
        </div>
        {regexGroups.length > 0 && (
          <div className="flex flex-wrap gap-1.5">
            {regexGroups.map((g) =>
              renamingGroup?.id === g.id ? (
                <input
                  key={g.id}
                  autoFocus
                  value={renamingGroup.name}
                  onChange={(e) => setRenamingGroup({ ...renamingGroup, name: e.target.value })}
                  onBlur={() => {
                    const nextName = renamingGroup.name.trim();
                    setRenamingGroup(null);
                    if (nextName && nextName !== g.name) {
                      void client.renameRegexGroup(g.id, nextName).then(() => reload());
                    }
                  }}
                  onKeyDown={(e) => {
                    if (e.key === "Enter") (e.target as HTMLInputElement).blur();
                    if (e.key === "Escape") setRenamingGroup(null);
                  }}
                  className={`${FIELD_CLS} w-[160px] py-1 text-[12px]`}
                />
              ) : (
                <div
                  key={g.id}
                  className="inline-flex items-center gap-1 rounded-full border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/60 py-1 pl-3 pr-1.5 text-[12px]"
                >
                  <span>
                    {g.name} ({g.scriptCount})
                  </span>
                  <IconButton
                    label="重命名分组"
                    size="sm"
                    onClick={() => setRenamingGroup({ id: g.id, name: g.name })}
                    className="!h-5 !w-5 rounded-full"
                  >
                    <AppIcons.Edit className="h-3 w-3" />
                  </IconButton>
                  <IconButton
                    label="删除分组"
                    size="sm"
                    danger
                    onClick={() => setDeleteGroupTarget(g)}
                    className="!h-5 !w-5 rounded-full"
                  >
                    <AppIcons.Close className="h-3 w-3" />
                  </IconButton>
                </div>
              ),
            )}
          </div>
        )}
      </CardGroup>

      <CardGroup title={`显示正则（${regexes.length}）`} padding="list" divided>
        {regexes.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          regexes.map((r) => (
            <ListRow
              key={r.id}
              appearance="grouped"
              title={r.name}
              subtitle={
                <span className="font-mono">
                  {r.findRegex} → {r.replaceString || "(空)"}
                </span>
              }
              trailing={
                <>
                  <TactileSwitch
                    checked={!r.disabled}
                    onChange={(enabled) =>
                      void client
                        .upsertRegexScript({ ...r, disabled: !enabled })
                        .then(() => reload())
                    }
                    label={r.name}
                  />
                  <IconButton
                    label="删除正则"
                    size="sm"
                    danger
                    onClick={() => setDeleteRegexTarget(r)}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </>
              }
            />
          ))
        )}
      </CardGroup>

      <ModalDialog
        open={regexCreateOpen}
        onClose={() => setRegexCreateOpen(false)}
        maxWidthClass="max-w-[440px]"
      >
        <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-[15px] font-semibold text-[var(--mio-text)]">新建显示正则</span>
          <IconButton label="关闭" size="sm" onClick={() => setRegexCreateOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex flex-col gap-3.5 p-5">
          <FieldLabel label="名称">
            <input autoFocus value={newRegexName} onChange={(e) => setNewRegexName(e.target.value)} className={FIELD_CLS} />
          </FieldLabel>
          <FieldLabel label="查找正则">
            <input
              value={newFind}
              onChange={(e) => setNewFind(e.target.value)}
              placeholder="/pattern/g"
              className={`${FIELD_CLS} font-mono`}
            />
          </FieldLabel>
          <FieldLabel label="替换为">
            <input
              value={newReplace}
              onChange={(e) => setNewReplace(e.target.value)}
              className={`${FIELD_CLS} font-mono`}
            />
          </FieldLabel>
          <div className="flex justify-end gap-2 pt-1">
            <button type="button" onClick={() => setRegexCreateOpen(false)} className={GHOST_BTN_CLS}>
              取消
            </button>
            <button
              type="button"
              disabled={!newRegexName.trim() || !newFind.trim()}
              onClick={() => void handleAddRegex()}
              className={PRIMARY_BTN_CLS}
            >
              添加脚本
            </button>
          </div>
        </div>
      </ModalDialog>

      <ConfirmDialog
        open={deleteGroupTarget !== null}
        title="删除正则分组？"
        description={
          deleteGroupTarget
            ? `确定删除正则分组「${deleteGroupTarget.name}」？`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteGroupTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteGroupTarget) return;
          const target = deleteGroupTarget;
          setDeleteGroupTarget(null);
          await client.deleteRegexGroup(target.id);
          await reload();
          setNotice(`已删除分组：${target.name}`);
        }}
      />

      <ConfirmDialog
        open={deleteRegexTarget !== null}
        title="删除显示正则？"
        description={
          deleteRegexTarget
            ? `确定删除显示正则脚本「${deleteRegexTarget.name}」？`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteRegexTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteRegexTarget) return;
          const target = deleteRegexTarget;
          setDeleteRegexTarget(null);
          await client.deleteRegexScript(target.id);
          await reload();
          setNotice(`已删除正则：${target.name}`);
        }}
      />
    </div>
  );
}
