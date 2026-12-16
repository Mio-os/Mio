import { useEffect, useRef, useState } from "react";
import type { MemoryCategory, MemoryFile, MemoryScope, TavernPreset } from "@/api/configTypes";
import type { ModelInfo, SessionConfig } from "@/api/types";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  FieldLabel,
  IconButton,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  Select,
  StatusBanner,
  TactileSwitch,
  TextArea,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";
import { DisconnectedCard, validateMemoryFileName } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

const CAT_OPTS: readonly SegmentedOption<MemoryCategory>[] = [
  { value: "PROFILE", label: "用户画像" },
  { value: "COMPREHENSIVE", label: "综合记忆" },
];

const GLOBAL_MEMORY_SCOPE: MemoryScope = { type: "GLOBAL", id: "" };

interface MemorySectionProps {
  createSignal: number;
}

/**
 * 功能配置 · 记忆（独立模块 `features/memory`，主从双栏原位新建/阅读/编辑/置顶/排序，零弹窗）。
 */
export function MemorySection({ createSignal }: MemorySectionProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("memory");
  const workspaces = useChatStore((s) => s.workspaces);
  const [scope, setScope] = useState<MemoryScope>(GLOBAL_MEMORY_SCOPE);
  const [extraScopes, setExtraScopes] = useState<MemoryScope[]>([]);
  const [category, setCategory] = useState<MemoryCategory>("PROFILE");
  const [files, setFiles] = useState<MemoryFile[]>([]);
  const [draft, setDraft] = useState<{ name: string; content: string; isNew: boolean } | null>(
    null,
  );
  const [nameError, setNameError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [confirmClearScope, setConfirmClearScope] = useState(false);
  const [deleteFileTarget, setDeleteFileTarget] = useState<MemoryFile | null>(null);
  const [globalCfg, setGlobalCfg] = useState<SessionConfig>({});
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const prevFileNameRef = useRef<string | null>(null);
  const draftRef = useRef(draft);
  draftRef.current = draft;
  const filesRef = useRef(files);
  filesRef.current = files;

  function scopeLabel(s: MemoryScope): string {
    if (s.type === "GLOBAL") return "全局记忆";
    const ws = workspaces.find((w) => w.id === s.id);
    return ws ? `工作区 · ${ws.name}` : `工作区 · ${s.id.slice(0, 8)}`;
  }

  async function reload(targetScope = scope, preferName?: string | null, preserveDirty = false) {
    if (!client) return;
    const [all, nonGlobal] = await Promise.all([
      client.listMemoryFiles(targetScope),
      client.listNonGlobalMemoryScopes(),
    ]);
    const list = all.filter((f) => f.category === category);
    const curDraft = draftRef.current;
    const prevFile =
      curDraft && !curDraft.isNew ? filesRef.current.find((f) => f.name === curDraft.name) : null;
    const isDirty = Boolean(
      curDraft && (curDraft.isNew || (prevFile && curDraft.content !== prevFile.content)),
    );
    setFiles(list);
    setExtraScopes(nonGlobal);
    if (preserveDirty && isDirty) return;
    const targetName = preferName === undefined ? curDraft?.name : preferName;
    const matched = list.find((f) => f.name === targetName) ?? list[0] ?? null;
    setDraft(matched ? { name: matched.name, content: matched.content, isNew: false } : null);
  }

  useEffect(() => {
    if (!client) return;
    Promise.all([
      client.getGlobalConfig().catch(() => ({} as SessionConfig)),
      client.listModels().catch(() => [] as ModelInfo[]),
      client.listPresets().catch(() => [] as TavernPreset[]),
    ]).then(([c, m, p]) => {
      setGlobalCfg(c);
      setModels(m);
      setPresets(p);
    });
  }, [client]);

  useEffect(() => {
    if (!client) return;
    reload(scope, null).catch((e) => setError(e instanceof Error ? e.message : String(e)));
  }, [client, category, scope.type, scope.id]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    reload(scope, undefined, true).catch((e) =>
      setError(e instanceof Error ? e.message : String(e)),
    );
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      prevFileNameRef.current =
        draftRef.current && !draftRef.current.isNew ? draftRef.current.name : null;
      setDraft({ name: "", content: "", isNew: true });
      setNameError(null);
      setNotice(null);
      setError(null);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  const activeFile = draft && !draft.isNew ? files.find((f) => f.name === draft.name) ?? null : null;
  const activeIdx = activeFile ? files.findIndex((f) => f.name === activeFile.name) : -1;

  function handleCancelNew() {
    setNameError(null);
    setError(null);
    setNotice(null);
    const prev =
      (prevFileNameRef.current && files.find((f) => f.name === prevFileNameRef.current)) ||
      files[0] ||
      null;
    setDraft(prev ? { name: prev.name, content: prev.content, isNew: false } : null);
  }

  async function handleSave() {
    if (!client || !draft || saving) return;
    const validationErr = validateMemoryFileName(draft.name);
    if (validationErr) {
      setNameError(validationErr);
      setError(validationErr);
      setNotice(null);
      return;
    }
    const name = draft.name.trim();
    const isNew = draft.isNew;
    setSaving(true);
    setNameError(null);
    setError(null);
    setNotice(null);
    try {
      await client.writeMemoryFile(scope, category, name, draft.content);
      await reload(scope, name);
      setNotice(isNew ? `已新建记忆：${name}` : "记忆已保存");
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      setError(msg);
      if (isNew) setNameError(msg);
    } finally {
      setSaving(false);
    }
  }

  async function handleMove(index: number, delta: -1 | 1) {
    if (!client) return;
    const nextIdx = index + delta;
    if (nextIdx < 0 || nextIdx >= files.length) return;
    const ordered = [...files];
    const [picked] = ordered.splice(index, 1);
    ordered.splice(nextIdx, 0, picked);
    setFiles(ordered);
    try {
      await client.reorderMemoryFiles(
        scope,
        category,
        ordered.map((f) => f.name),
      );
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
      await reload(scope, picked.name);
    }
  }

  async function handleDeleteCurrentScope() {
    if (!client || scope.type === "GLOBAL") return;
    try {
      await client.deleteMemoryScope(scope);
      setScope(GLOBAL_MEMORY_SCOPE);
      await reload(GLOBAL_MEMORY_SCOPE, null);
      setNotice("已删除该作用域全部记忆");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function patchExtractCfg(patch: Partial<SessionConfig>) {
    if (!client) return;
    const merged = { ...globalCfg, ...patch };
    setGlobalCfg(merged);
    try {
      const saved = await client.updateGlobalConfig(merged);
      setGlobalCfg(saved);
      useChatStore.setState({ globalConfig: saved });
      setNotice("全局记忆提取配置已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  const allScopes: MemoryScope[] = [GLOBAL_MEMORY_SCOPE, ...extraScopes];
  const chatModels = models.filter((m) => m.type === "CHAT");

  return (
    <div className="flex flex-col gap-4">
      {scope.type === "GLOBAL" && (
        <CardGroup title="全局记忆提取策略" bodyClassName="flex flex-col gap-3">
          <div className="flex items-center justify-between gap-3">
            <span className="text-[13px] text-[var(--mio-text)]">每轮对话后自动提取记忆</span>
            <TactileSwitch
              checked={globalCfg.memoryAutoExtract ?? false}
              onChange={(v) => void patchExtractCfg({ memoryAutoExtract: v })}
              label="每轮对话后自动提取记忆"
            />
          </div>
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <FieldLabel label="记忆提取模型">
              <Select
                value={globalCfg.memoryExtractModelId ?? ""}
                onChange={(e) => void patchExtractCfg({ memoryExtractModelId: e.target.value })}
              >
                <option value="">跟随当前聊天模型</option>
                {chatModels.map((m) => (
                  <option key={m.id} value={m.id}>
                    {m.name || m.wireId}
                  </option>
                ))}
              </Select>
            </FieldLabel>
            <FieldLabel label="记忆提取预设">
              <Select
                value={globalCfg.memoryExtractPresetId ?? ""}
                onChange={(e) => void patchExtractCfg({ memoryExtractPresetId: e.target.value })}
              >
                <option value="">跟随默认提取预设</option>
                {presets.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.name || p.id}
                  </option>
                ))}
              </Select>
            </FieldLabel>
          </div>
        </CardGroup>
      )}

      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <div className="flex flex-wrap items-center gap-2">
          <SegmentedPill value={category} options={CAT_OPTS} onChange={setCategory} size="sm" />
          {allScopes.length > 1 && (
            <div className="flex flex-wrap items-center gap-1">
              {allScopes.map((sc) => {
                const active = sc.type === scope.type && sc.id === scope.id;
                return (
                  <button
                    key={`${sc.type}:${sc.id}`}
                    type="button"
                    onClick={() => setScope(sc)}
                    className={`mio-tactile cursor-pointer rounded-full px-2.5 py-1 text-[11.5px] ${
                      active
                        ? "bg-[var(--mio-accent-soft)]/80 font-medium text-[var(--mio-accent-soft-fg)]"
                        : "bg-[var(--mio-surface-container)]/70 text-[var(--mio-text-muted)]"
                    }`}
                  >
                    {scopeLabel(sc)}
                  </button>
                );
              })}
            </div>
          )}
        </div>

        {scope.type !== "GLOBAL" && (
          <button
            type="button"
            onClick={() => setConfirmClearScope(true)}
            className="mio-tactile cursor-pointer rounded-full bg-[var(--mio-danger-soft)] px-3 py-1 text-[11.5px] font-medium text-[var(--mio-danger)]"
          >
            清空此作用域
          </button>
        )}
      </div>

      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        listTitle={`${scopeLabel(scope)}（${files.length}）`}
        emptyIcon="Memory"
        listEmpty={files.length === 0}
        listContent={files.map((f) => (
          <ListRow
            key={f.name}
            appearance="grouped"
            active={!draft?.isNew && draft?.name === f.name}
            onClick={() => {
              setNameError(null);
              setError(null);
              setDraft({ name: f.name, content: f.content, isNew: false });
            }}
            leading={<AppIcons.Memory className="h-4 w-4 text-[var(--mio-accent)]" />}
            title={f.name}
            badge={
              f.pinned ? (
                <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-1.5 py-0.5 text-[10px] font-medium text-[var(--mio-accent-soft-fg)]">
                  常驻
                </span>
              ) : undefined
            }
            subtitle={f.content || undefined}
          />
        ))}
        detailContent={
          !draft ? null : (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={<AppIcons.Memory className="h-5 w-5 text-[var(--mio-accent)]" />}
                title={draft.isNew ? "新建记忆" : draft.name}
                subtitle={`${scopeLabel(scope)} · ${category === "PROFILE" ? "用户画像" : "综合记忆"}`}
                actions={
                  activeFile ? (
                    <div className="flex items-center gap-1">
                      {activeIdx > 0 && (
                        <IconButton
                          label="上移"
                          size="sm"
                          onClick={() => void handleMove(activeIdx, -1)}
                        >
                          <AppIcons.Promote className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                      {activeIdx >= 0 && activeIdx < files.length - 1 && (
                        <IconButton
                          label="下移"
                          size="sm"
                          onClick={() => void handleMove(activeIdx, 1)}
                        >
                          <AppIcons.Demote className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                      <IconButton
                        label={activeFile.pinned ? "取消常驻注入" : "设为常驻注入"}
                        size="sm"
                        onClick={() =>
                          void client
                            .setMemoryPinned(scope, category, activeFile.name, !activeFile.pinned)
                            .then(() => reload(scope, activeFile.name))
                            .catch((e) => setError(e instanceof Error ? e.message : String(e)))
                        }
                      >
                        {activeFile.pinned ? (
                          <AppIcons.Pin className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
                        ) : (
                          <AppIcons.Unpin className="h-3.5 w-3.5" />
                        )}
                      </IconButton>
                    </div>
                  ) : undefined
                }
              />

              {draft.isNew && (
                <FieldLabel label="记忆文件名" error={nameError}>
                  <TextInput
                    autoFocus
                    value={draft.name}
                    invalid={Boolean(nameError)}
                    onChange={(e) => {
                      setDraft({ ...draft, name: e.target.value });
                      if (nameError) setNameError(null);
                    }}
                    placeholder="如：coding-style.md"
                  />
                </FieldLabel>
              )}

              <FieldLabel label="正文内容">
                <TextArea
                  rows={12}
                  value={draft.content}
                  onChange={(e) => setDraft({ ...draft, content: e.target.value })}
                  className="text-[13px] leading-relaxed"
                />
              </FieldLabel>

              <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                <div>
                  {activeFile && (
                    <Button
                      onClick={() => setDeleteFileTarget(activeFile)}
                      variant="danger"
                    >
                      删除记忆
                    </Button>
                  )}
                </div>
                <div className="flex items-center gap-2">
                  {draft.isNew && (
                    <Button onClick={handleCancelNew} variant="secondary">
                      取消
                    </Button>
                  )}
                  <Button
                    disabled={saving || !draft.name.trim()}
                    onClick={() => void handleSave()}
                    variant="primary"
                  >
                    {saving ? "保存中…" : draft.isNew ? "创建并保存" : "保存记忆"}
                  </Button>
                </div>
              </div>
            </CardGroup>
          )
        }
      />

      <ConfirmDialog
        open={confirmClearScope}
        title="清空整个作用域记忆？"
        description={`确定删除「${scopeLabel(scope)}」下的全部画像与综合记忆？此操作不可撤销。`}
        confirmLabel="确认清空"
        danger
        onClose={() => setConfirmClearScope(false)}
        onConfirm={() => {
          setConfirmClearScope(false);
          void handleDeleteCurrentScope();
        }}
      />

      <ConfirmDialog
        open={deleteFileTarget !== null}
        title="删除记忆文件？"
        description={
          deleteFileTarget
            ? `确定删除「${deleteFileTarget.name}」？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteFileTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteFileTarget) return;
          const name = deleteFileTarget.name;
          setDeleteFileTarget(null);
          setError(null);
          try {
            await client.deleteMemoryFile(scope, category, name);
            await reload(scope, null);
            setNotice(`已删除记忆：${name}`);
          } catch (e) {
            setError(e instanceof Error ? e.message : String(e));
          }
        }}
      />
    </div>
  );
}
