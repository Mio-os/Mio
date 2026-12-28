import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import {
  BUILTIN_PRESET_ID,
  type RegexGroupWithCount,
  type RegexScript,
  type TavernPreset,
} from "@/api/configTypes";
import {
  AppIcons,
  IconButton,
  ListRow,
  MasterDetailLayout,
  SettingsSubTabs,
  StatusBanner,
  type SegmentedOption,
} from "@/designsystem";
import {
  computeReorderedRegexScripts,
  DisconnectedCard,
  sortDisplayRegexScripts,
  UNGROUPED_REGEX_GROUP_ID,
  useClientScope,
  validateRegexPattern,
} from "@/shared";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore, useScopeRevision } from "@/store/pageCacheStore";
import { createNewPresetDraft, PresetEditorPanel } from "./PresetEditorPanel";
import { PromptsConfirmDialogs } from "./PromptsConfirmDialogs";
import { createNewRegexDraft, RegexEditorPanel } from "./RegexEditorPanel";
import { RegexGroupsCard } from "./RegexGroupsCard";

/** 三套系统内置预设严禁删除（1:1 对齐双核 `BUILTIN_PRESET_IDS`）。 */
export const BUILTIN_PRESET_IDS = new Set([
  BUILTIN_PRESET_ID,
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
  const [savingPreset, setSavingPreset] = useState(false);

  const [regexes, setRegexes] = useState<RegexScript[]>([]);
  const [regexGroups, setRegexGroups] = useState<RegexGroupWithCount[]>([]);
  const [selectedGroupId, setSelectedGroupId] = useState<string>("__ALL__");
  const [newGroupName, setNewGroupName] = useState("");
  const [creatingGroup, setCreatingGroup] = useState(false);
  const [renamingGroup, setRenamingGroup] = useState<{ id: string; name: string } | null>(null);
  const [renamingBusy, setRenamingBusy] = useState(false);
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
  const scope = useClientScope(client);
  const presetsRef = useRef(presets);
  presetsRef.current = presets;
  const editingPresetRef = useRef(editingPreset);
  editingPresetRef.current = editingPreset;
  const editingRegexRef = useRef(editingRegex);
  editingRegexRef.current = editingRegex;
  const ignoredScopeRevRef = useRef<number | null>(null);

  function bumpRegexScopeWithoutDoubleReload() {
    usePageCacheStore.getState().bumpScope("regex");
    const revs = usePageCacheStore.getState().scopeRevisions;
    ignoredScopeRevRef.current = (revs.all ?? 0) + (revs.presets ?? 0) + (revs.regex ?? 0);
  }

  useEffect(() => {
    if (!fixedMode && (initialSubTab === "presets" || initialSubTab === "regex")) {
      setInnerTab(initialSubTab);
    }
  }, [fixedMode, initialSubTab]);

  useLayoutEffect(() => {
    onCreateLabelChange?.(tab === "presets" ? "新建提示预设" : "新建显示正则");
  }, [tab, onCreateLabelChange]);

  async function reload(
    preferPresetId?: string | null,
    preferRegexId?: string | null,
    preserveDirty = false,
  ) {
    const run = scope.beginChannel("load");
    if (!run) return;
    const res = await run.awaitCurrent(
      Promise.all([
        run.client.listPresets(),
        run.client.listRegexScripts(),
        run.client.listRegexGroups(),
      ]),
    );
    if (!res.ok) return;
    const [p, r, g] = res.value;

    const curPreset = editingPresetRef.current;
    const prevSavedPreset = curPreset
      ? presetsRef.current.find((x) => x.id === curPreset.id) ?? null
      : null;
    const presetIsDirty = Boolean(
      curPreset &&
        (!prevSavedPreset || JSON.stringify(prevSavedPreset) !== JSON.stringify(curPreset)),
    );

    const curRegex = editingRegexRef.current;

    setPresets(p);
    setRegexes(r);
    setRegexGroups(g);

    const pId = preferPresetId === undefined ? curPreset?.id : preferPresetId;
    const matchedPreset = p.find((x) => x.id === pId) ?? p[0] ?? null;
    if (!(preserveDirty && presetIsDirty)) {
      setEditingPreset(
        matchedPreset
          ? { ...matchedPreset, entries: matchedPreset.entries.map((e) => ({ ...e })) }
          : null,
      );
    }

    const rId = preferRegexId === undefined ? curRegex?.script.id : preferRegexId;
    const matchedRegex = r.find((x) => x.id === rId) ?? r[0] ?? null;
    const keepRegexDraft =
      preserveDirty &&
      curRegex &&
      (curRegex.isNew || (matchedRegex && matchedRegex.id === curRegex.script.id));
    if (!keepRegexDraft) {
      setEditingRegex(matchedRegex ? { isNew: false, script: matchedRegex } : null);
    }
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    ignoredScopeRevRef.current = null;
    setPresets([]);
    setEditingPreset(null);
    setSavingPreset(false);
    setRegexes([]);
    setRegexGroups([]);
    setSelectedGroupId("__ALL__");
    setNewGroupName("");
    setCreatingGroup(false);
    setRenamingGroup(null);
    setRenamingBusy(false);
    setEditingRegex(null);
    setReorderingRegex(false);
    setDeletePresetTarget(null);
    setDeleteGroupTarget(null);
    setDeleteRegexTarget(null);
    setNotice(null);
    setError(null);
    const run = scope.begin();
    if (!run) return;
    reload(null, null).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [client]);

  useEffect(() => {
    if (scopeRev === 0) return;
    const run = scope.begin();
    if (!run) return;
    if (ignoredScopeRevRef.current === scopeRev) {
      ignoredScopeRevRef.current = null;
      return;
    }
    reload(undefined, undefined, true).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setNotice(null);
      setError(null);
      if (tab === "presets") {
        setEditingPreset(createNewPresetDraft());
      } else {
        const groupId =
          selectedGroupId !== "__ALL__" && selectedGroupId !== UNGROUPED_REGEX_GROUP_ID
            ? selectedGroupId
            : null;
        setEditingRegex({
          isNew: true,
          script: createNewRegexDraft(groupId, regexes.length),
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
    if (!editingPreset || savingPreset) return;
    const run = scope.begin();
    if (!run) return;
    const targetPreset = editingPreset;
    setSavingPreset(true);
    setError(null);
    setNotice(null);
    try {
      await run.client.upsertPreset(targetPreset);
      if (!run.isCurrent()) return;
      await reload(targetPreset.id, undefined, false);
      run.apply(() => setNotice("预设已保存"));
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setSavingPreset(false));
    }
  }

  async function handleCreateGroup() {
    const trimmed = newGroupName.trim();
    if (!trimmed || creatingGroup) return;
    const run = scope.begin();
    if (!run) return;
    setCreatingGroup(true);
    setError(null);
    setNotice(null);
    try {
      await run.client.createRegexGroup(trimmed);
      if (!run.isCurrent()) return;
      setNewGroupName("");
      await reload(undefined, undefined, true);
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setCreatingGroup(false));
    }
  }

  async function handleRenameGroup(group: RegexGroupWithCount, nextName: string) {
    if (renamingBusy) return;
    const run = scope.begin();
    if (!run) return;
    setRenamingBusy(true);
    setError(null);
    try {
      await run.client.renameRegexGroup(group.id, nextName);
      if (!run.isCurrent()) return;
      await reload(undefined, undefined, true);
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setRenamingBusy(false));
    }
  }

  async function handleSaveRegex(next: RegexScript) {
    const run = scope.begin();
    if (!run) return;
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
      await run.client.upsertRegexScript({
        ...next,
        groupId: next.groupId?.trim() ? next.groupId.trim() : null,
      });
      if (!run.isCurrent()) return;
      bumpRegexScopeWithoutDoubleReload();
      await reload(undefined, next.id, false);
      run.apply(() => setNotice(wasNew ? "正则脚本已添加" : "正则脚本已保存"));
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    }
  }

  async function handleMoveRegex(scriptId: string, delta: -1 | 1) {
    if (reorderingRegex) return;
    const run = scope.begin();
    if (!run) return;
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
      await Promise.all(plan.changed.map((script) => run.client.upsertRegexScript(script)));
      if (!run.isCurrent()) return;
      setRegexes(plan.nextAll);
      bumpRegexScopeWithoutDoubleReload();
      await reload(undefined, scriptId, true);
      run.apply(() => setNotice("正则执行顺序已更新"));
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setReorderingRegex(false));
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
                leading={<AppIcons.Preset className="h-mio-icon-md w-mio-icon-md text-[var(--mio-accent)]" />}
                title={p.name}
                badge={
                  isBuiltin ? (
                    <span className="rounded-mio-pill bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-mio-2xs text-[var(--mio-text-muted)]">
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
                saving={savingPreset}
                onChange={setEditingPreset}
                onSave={() => void handleSavePreset()}
                onRequestDelete={() => setDeletePresetTarget(editingPreset)}
              />
            )
          }
        />
      ) : (
        <div className="flex flex-col gap-3.5">
          <RegexGroupsCard
            regexGroups={regexGroups}
            totalCount={regexes.length}
            ungroupedCount={regexes.filter((r) => !r.groupId).length}
            selectedGroupId={selectedGroupId}
            newGroupName={newGroupName}
            creatingGroup={creatingGroup}
            renamingGroup={renamingGroup}
            renamingBusy={renamingBusy}
            onChangeNewGroupName={setNewGroupName}
            onCreateGroup={() => void handleCreateGroup()}
            onSelectGroup={setSelectedGroupId}
            onStartRename={(g) => setRenamingGroup({ id: g.id, name: g.name })}
            onChangeRenamingName={(name) =>
              setRenamingGroup((prev) => (prev ? { ...prev, name } : null))
            }
            onCommitRename={(g, nextName) => void handleRenameGroup(g, nextName)}
            onCancelRename={() => setRenamingGroup(null)}
            onRequestDeleteGroup={setDeleteGroupTarget}
          />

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
                    <span className="rounded-mio-pill bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-mio-2xs text-[var(--mio-text-muted)]">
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

      <PromptsConfirmDialogs
        deletePresetTarget={deletePresetTarget}
        deleteGroupTarget={deleteGroupTarget}
        deleteRegexTarget={deleteRegexTarget}
        onClosePreset={() => setDeletePresetTarget(null)}
        onCloseGroup={() => setDeleteGroupTarget(null)}
        onCloseRegex={() => setDeleteRegexTarget(null)}
        onConfirmDeletePreset={async (target) => {
          const run = scope.begin();
          if (!run) return;
          try {
            await run.client.deletePreset(target.id);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (!run.isCurrent()) return;
          setDeletePresetTarget(null);
          setError(null);
          setNotice(`已删除预设：${target.name}`);
          await reload(null, undefined, false).catch((e) => {
            run.apply(() => setError(e instanceof Error ? e.message : String(e)));
          });
        }}
        onConfirmDeleteGroup={async (target) => {
          const run = scope.begin();
          if (!run) return;
          try {
            await run.client.deleteRegexGroup(target.id);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (!run.isCurrent()) return;
          setDeleteGroupTarget(null);
          setError(null);
          if (selectedGroupId === target.id) setSelectedGroupId("__ALL__");
          setNotice(`已删除分组：${target.name}`);
          await reload(undefined, undefined, true).catch((e) => {
            run.apply(() => setError(e instanceof Error ? e.message : String(e)));
          });
        }}
        onConfirmDeleteRegex={async (target) => {
          const run = scope.begin();
          if (!run) return;
          try {
            await run.client.deleteRegexScript(target.id);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (!run.isCurrent()) return;
          setDeleteRegexTarget(null);
          setError(null);
          bumpRegexScopeWithoutDoubleReload();
          setNotice(`已删除正则脚本：${target.name}`);
          await reload(undefined, null, false).catch((e) => {
            run.apply(() => setError(e instanceof Error ? e.message : String(e)));
          });
        }}
      />
    </div>
  );
}
