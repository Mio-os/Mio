import { useEffect, useMemo, useRef, useState } from "react";
import type { RegexGroupWithCount, RegexScript, TavernPreset } from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { FIELD_CLS, GHOST_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { useNodeStore } from "@/store/nodeStore";
import { PresetEditorModal } from "./PresetEditorModal";
import { RegexEditorModal } from "./RegexEditorModal";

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
 * 提示注入子页簇：由左侧树形二级展开拆为「提示预设」与「显示正则」。
 * - 预设：内置防删 + 条目增删改排；
 * - 正则：分组点击联动筛选 + 点击任意脚本完整编辑全部字段。
 */
export function PromptsSection({ mode, createSignal }: PromptsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [editingPreset, setEditingPreset] = useState<TavernPreset | null>(null);

  const [regexes, setRegexes] = useState<RegexScript[]>([]);
  const [regexGroups, setRegexGroups] = useState<RegexGroupWithCount[]>([]);
  const [selectedGroupId, setSelectedGroupId] = useState<string>("__ALL__");
  const [newGroupName, setNewGroupName] = useState("");
  const [renamingGroup, setRenamingGroup] = useState<{ id: string; name: string } | null>(null);
  const [editingRegex, setEditingRegex] = useState<{ script: RegexScript; isNew: boolean } | null>(
    null,
  );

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
        setEditingRegex({
          isNew: true,
          script: {
            id: `rx-${Date.now()}`,
            name: "",
            groupId:
              selectedGroupId !== "__ALL__" && selectedGroupId !== "__UNGROUPED__"
                ? selectedGroupId
                : null,
            scope: "GLOBAL",
            findRegex: "",
            replaceString: "",
            trimStrings: [],
            placement: ["AI_OUTPUT"],
            disabled: false,
            minDepth: null,
            maxDepth: null,
            sortOrder: regexes.length,
          },
        });
      }
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, mode, selectedGroupId, regexes.length]);

  const filteredRegexes = useMemo(() => {
    if (selectedGroupId === "__ALL__") return regexes;
    if (selectedGroupId === "__UNGROUPED__") return regexes.filter((r) => !r.groupId);
    return regexes.filter((r) => r.groupId === selectedGroupId);
  }, [regexes, selectedGroupId]);

  const groupNameMap = useMemo(() => {
    const map = new Map<string, string>();
    for (const g of regexGroups) map.set(g.id, g.name);
    return map;
  }, [regexGroups]);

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

  async function handleSaveRegex(next: RegexScript) {
    if (!client) return;
    try {
      await client.upsertRegexScript(next);
      setEditingRegex(null);
      await reload();
      setNotice(editingRegex?.isNew ? "正则脚本已添加" : "正则脚本已保存");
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

        <PresetEditorModal
          preset={editingPreset}
          onChange={setEditingPreset}
          onSave={() => void handleSavePreset()}
        />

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
      <CardGroup title={`正则分组（${regexGroups.length}）`} bodyClassName="flex flex-col gap-2.5">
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

        <div className="flex flex-wrap gap-1.5">
          <button
            type="button"
            onClick={() => setSelectedGroupId("__ALL__")}
            className={`mio-tactile cursor-pointer rounded-full border px-3 py-1 text-[12px] ${
              selectedGroupId === "__ALL__"
                ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                : "border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/50 text-[var(--mio-text-muted)]"
            }`}
          >
            全部 ({regexes.length})
          </button>
          <button
            type="button"
            onClick={() => setSelectedGroupId("__UNGROUPED__")}
            className={`mio-tactile cursor-pointer rounded-full border px-3 py-1 text-[12px] ${
              selectedGroupId === "__UNGROUPED__"
                ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                : "border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/50 text-[var(--mio-text-muted)]"
            }`}
          >
            未分组 ({regexes.filter((r) => !r.groupId).length})
          </button>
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
                className={`inline-flex items-center gap-1 rounded-full border py-1 pl-3 pr-1.5 text-[12px] ${
                  selectedGroupId === g.id
                    ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                    : "border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/60 text-[var(--mio-text)]"
                }`}
              >
                <button
                  type="button"
                  onClick={() => setSelectedGroupId(g.id)}
                  className="cursor-pointer"
                >
                  {g.name} ({g.scriptCount})
                </button>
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
      </CardGroup>

      <CardGroup title={`显示正则（${filteredRegexes.length}）`} padding="list" divided>
        {filteredRegexes.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          filteredRegexes.map((r) => (
            <ListRow
              key={r.id}
              appearance="grouped"
              stopTrailingPropagation
              onClick={() => setEditingRegex({ isNew: false, script: r })}
              title={r.name}
              badge={
                r.groupId && groupNameMap.has(r.groupId) ? (
                  <span className="rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-[10px] text-[var(--mio-text-muted)]">
                    {groupNameMap.get(r.groupId)}
                  </span>
                ) : undefined
              }
              subtitle={
                <span className="font-mono">
                  {r.findRegex} → {r.replaceString || "(空)"}
                </span>
              }
              trailing={
                <>
                  <IconButton
                    label="编辑正则"
                    size="sm"
                    onClick={() => setEditingRegex({ isNew: false, script: r })}
                  >
                    <AppIcons.Edit className="h-3.5 w-3.5" />
                  </IconButton>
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

      <RegexEditorModal
        script={editingRegex?.script ?? null}
        isNew={editingRegex?.isNew ?? false}
        groups={regexGroups}
        onClose={() => setEditingRegex(null)}
        onSave={handleSaveRegex}
      />

      <ConfirmDialog
        open={deleteGroupTarget !== null}
        title="删除正则分组？"
        description={
          deleteGroupTarget ? `确定删除正则分组「${deleteGroupTarget.name}」？` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteGroupTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteGroupTarget) return;
          const target = deleteGroupTarget;
          setDeleteGroupTarget(null);
          await client.deleteRegexGroup(target.id);
          if (selectedGroupId === target.id) setSelectedGroupId("__ALL__");
          await reload();
          setNotice(`已删除分组：${target.name}`);
        }}
      />

      <ConfirmDialog
        open={deleteRegexTarget !== null}
        title="删除显示正则？"
        description={
          deleteRegexTarget ? `确定删除显示正则脚本「${deleteRegexTarget.name}」？` : undefined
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
