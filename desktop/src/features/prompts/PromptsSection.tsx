import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import type { RegexGroupWithCount, RegexScript, TavernPreset } from "@/api/configTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  IconButton,
  ListRow,
  MasterDetailLayout,
  SettingsSubTabs,
  StatusBanner,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";
import {
  computeReorderedRegexScripts,
  DisconnectedCard,
  sortDisplayRegexScripts,
  UNGROUPED_REGEX_GROUP_ID,
  validateRegexPattern,
} from "@/shared";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore, useScopeRevision } from "@/store/pageCacheStore";
import { createNewPresetDraft, PresetEditorPanel } from "./PresetEditorPanel";
import { RegexEditorPanel } from "./RegexEditorPanel";

/** 三套系统内置预设严禁删除（1:1 对齐双核 `BUILTIN_PRESET_IDS`）。 */
export const BUILTIN_PRESET_IDS = new Set([
  "builtin_default",
  "builtin_zcode",
  "builtin_memory",
]);

export type PromptsTab = "presets" | "regex";

const PROMPT_TABS: readonly SegmentedOption<PromptsTab>[] = [
  { value: "presets", label: "提示预设", icon: <AppIcons.Preset className="h-3.5 w-3.5" /> },
  { value: "regex", label: "显示正则", icon: <AppIcons.Layers className="h-3.5 w-3.5" /> },
];

interface PromptsSectionProps {
  /** 可选锁定初始/受控页签（供单测直达）；缺省时由顶部 `SettingsSubTabs` 自由切换。 */
  mode?: PromptsTab;
  createSignal: number;
  onCreateLabelChange?: (label: string | null) => void;
}

/**
 * 服务配置 · 提示注入（独立模块 `features/prompts`，主从双栏无弹窗）：
 * 顶部分段切换「提示预设 / 显示正则」，左小栏展示列表、右主区直接原位编辑。
 */
export function PromptsSection({
  mode: fixedMode,
  createSignal,
  onCreateLabelChange,
}: PromptsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("presets", "regex");
  const initialSubTab = useNavStore((s) => s.settingsSubTab);
  const setSettingsSection = useNavStore((s) => s.setSettingsSection);
  const [innerTab, setInnerTab] = useState<PromptsTab>(() =>
    fixedMode ?? (initialSubTab === "regex" ? "regex" : "presets"),
  );
  const tab: PromptsTab = fixedMode ?? innerTab;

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
  const [reorderingRegex, setReorderingRegex] = useState(false);

  const [deletePresetTarget, setDeletePresetTarget] = useState<TavernPreset | null>(null);
  const [deleteGroupTarget, setDeleteGroupTarget] = useState<RegexGroupWithCount | null>(null);
  const [deleteRegexTarget, setDeleteRegexTarget] = useState<RegexScript | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  useEffect(() => {
    if (!fixedMode && (initialSubTab === "presets" || initialSubTab === "regex")) {
      setInnerTab(initialSubTab);
    }
  }, [fixedMode, initialSubTab]);

  useLayoutEffect(() => {
    onCreateLabelChange?.(tab === "presets" ? "新建提示预设" : "新建显示正则");
  }, [tab, onCreateLabelChange]);

  async function reload(preferPresetId?: string | null, preferRegexId?: string | null) {
    if (!client) return;
    const [p, r, g] = await Promise.all([
      client.listPresets(),
      client.listRegexScripts(),
      client.listRegexGroups(),
    ]);
    setPresets(p);
    setRegexes(r);
    setRegexGroups(g);

    const pId = preferPresetId === undefined ? editingPreset?.id : preferPresetId;
    const matchedPreset = p.find((x) => x.id === pId) ?? p[0] ?? null;
    setEditingPreset(
      matchedPreset ? { ...matchedPreset, entries: matchedPreset.entries.map((e) => ({ ...e })) } : null,
    );

    const rId = preferRegexId === undefined ? editingRegex?.script.id : preferRegexId;
    const matchedRegex = r.find((x) => x.id === rId) ?? r[0] ?? null;
    setEditingRegex(matchedRegex ? { isNew: false, script: matchedRegex } : null);
  }

  useEffect(() => {
    if (!client) return;
    reload(null, null).catch((e) => setError(e instanceof Error ? e.message : String(e)));
  }, [client]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    reload().catch((e) => setError(e instanceof Error ? e.message : String(e)));
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setNotice(null);
      setError(null);
      if (tab === "presets") {
        setEditingPreset(createNewPresetDraft());
      } else {
        setEditingRegex({
          isNew: true,
          script: {
            id: `rx-${Date.now()}`,
            name: "",
            groupId:
              selectedGroupId !== "__ALL__" && selectedGroupId !== UNGROUPED_REGEX_GROUP_ID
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
  }, [createSignal, tab, selectedGroupId, regexes.length]);

  const sortedRegexes = useMemo(() => sortDisplayRegexScripts(regexes), [regexes]);

  const filteredRegexes = useMemo(() => {
    if (selectedGroupId === "__ALL__") return sortedRegexes;
    if (selectedGroupId === UNGROUPED_REGEX_GROUP_ID) {
      return sortedRegexes.filter((r) => !r.groupId);
    }
    return sortedRegexes.filter((r) => r.groupId === selectedGroupId);
  }, [sortedRegexes, selectedGroupId]);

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
      await reload(editingPreset.id);
      setNotice("预设已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleSaveRegex(next: RegexScript) {
    if (!client) return;
    const patternErr = validateRegexPattern(next.findRegex);
    if (patternErr) {
      setError(patternErr);
      setNotice(null);
      return;
    }
    setError(null);
    setNotice(null);
    try {
      const wasNew = editingRegex?.isNew ?? false;
      await client.upsertRegexScript({
        ...next,
        groupId: next.groupId?.trim() ? next.groupId.trim() : null,
      });
      usePageCacheStore.getState().bumpScope("regex");
      await reload(undefined, next.id);
      setNotice(wasNew ? "正则脚本已添加" : "正则脚本已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleMoveRegex(scriptId: string, delta: -1 | 1) {
    if (!client || reorderingRegex) return;
    const plan = computeReorderedRegexScripts(
      sortedRegexes,
      filteredRegexes.map((item) => item.id),
      scriptId,
      delta,
    );
    if (!plan || plan.changed.length === 0) return;
    setReorderingRegex(true);
    setError(null);
    setNotice(null);
    try {
      await Promise.all(plan.changed.map((script) => client.upsertRegexScript(script)));
      setRegexes(plan.nextAll);
      usePageCacheStore.getState().bumpScope("regex");
      await reload(undefined, scriptId);
      setNotice("正则执行顺序已更新");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setReorderingRegex(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      {!fixedMode && (
        <SettingsSubTabs
          value={tab}
          options={PROMPT_TABS}
          onChange={(next) => {
            setInnerTab(next);
            setSettingsSection("prompts", next);
          }}
        />
      )}
      <StatusBanner
        error={error}
        notice={notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      {tab === "presets" ? (
        <MasterDetailLayout
          listTitle={`提示预设（${presets.length}）`}
          emptyIcon="Preset"
          listEmpty={presets.length === 0}
          listContent={presets.map((p) => {
            const isBuiltin = BUILTIN_PRESET_IDS.has(p.id);
            return (
              <ListRow
                key={p.id}
                appearance="grouped"
                active={editingPreset?.id === p.id}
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
              />
            );
          })}
          detailContent={
            !editingPreset ? null : (
              <PresetEditorPanel
                preset={editingPreset}
                isBuiltin={BUILTIN_PRESET_IDS.has(editingPreset.id)}
                isSaved={presets.some((x) => x.id === editingPreset.id)}
                onChange={setEditingPreset}
                onSave={() => void handleSavePreset()}
                onRequestDelete={() => setDeletePresetTarget(editingPreset)}
              />
            )
          }
        />
      ) : (
        <div className="flex flex-col gap-3.5">
          <CardGroup title={`正则分组（${regexGroups.length}）`} bodyClassName="flex flex-col gap-2.5">
            <div className="flex items-center gap-2">
              <TextInput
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
                className="flex-1"
              />
              <Button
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
                variant="secondary"
              >
                + 分组
              </Button>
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
                onClick={() => setSelectedGroupId(UNGROUPED_REGEX_GROUP_ID)}
                className={`mio-tactile cursor-pointer rounded-full border px-3 py-1 text-[12px] ${
                  selectedGroupId === UNGROUPED_REGEX_GROUP_ID
                    ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                    : "border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/50 text-[var(--mio-text-muted)]"
                }`}
              >
                未分组 ({regexes.filter((r) => !r.groupId).length})
              </button>
              {regexGroups.map((g) =>
                renamingGroup?.id === g.id ? (
                  <TextInput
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
                    className="w-[160px] py-1 text-[12px]"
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

          <MasterDetailLayout
            listTitle={`显示正则（${filteredRegexes.length}）`}
            emptyIcon="Preset"
            listEmpty={filteredRegexes.length === 0}
            listContent={filteredRegexes.map((r, idx) => (
              <ListRow
                key={r.id}
                appearance="grouped"
                active={editingRegex?.script.id === r.id}
                dimmed={r.disabled}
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
                subtitle={<span className="font-mono">{r.findRegex}</span>}
                trailing={
                  filteredRegexes.length > 1 ? (
                    <div className="flex items-center gap-0.5">
                      {idx > 0 && (
                        <IconButton
                          label="上移正则"
                          size="sm"
                          disabled={reorderingRegex}
                          onClick={() => void handleMoveRegex(r.id, -1)}
                        >
                          <AppIcons.Promote className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                      {idx < filteredRegexes.length - 1 && (
                        <IconButton
                          label="下移正则"
                          size="sm"
                          disabled={reorderingRegex}
                          onClick={() => void handleMoveRegex(r.id, 1)}
                        >
                          <AppIcons.Demote className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                    </div>
                  ) : undefined
                }
              />
            ))}
            detailContent={
              !editingRegex ? null : (
                <RegexEditorPanel
                  script={editingRegex.script}
                  isNew={editingRegex.isNew}
                  groups={regexGroups}
                  onSave={handleSaveRegex}
                  onError={(msg) => {
                    setError(msg);
                    if (msg) setNotice(null);
                  }}
                  onCancel={() => {
                    setError(null);
                    setNotice(null);
                    const fallback = filteredRegexes[0] ?? regexes[0] ?? null;
                    setEditingRegex(fallback ? { isNew: false, script: fallback } : null);
                  }}
                  onRequestDelete={() => setDeleteRegexTarget(editingRegex.script)}
                />
              )
            }
          />
        </div>
      )}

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
          await reload(null);
          setNotice(`已删除预设：${target.name}`);
        }}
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
          usePageCacheStore.getState().bumpScope("regex");
          await reload(undefined, null);
          setNotice(`已删除正则脚本：${target.name}`);
        }}
      />
    </div>
  );
}
