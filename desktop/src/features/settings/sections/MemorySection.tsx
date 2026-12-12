import { useEffect, useRef, useState } from "react";
import type { MemoryCategory, MemoryFile, MemoryScope, TavernPreset } from "@/api/configTypes";
import type { ModelInfo, SessionConfig } from "@/api/types";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";

const CAT_OPTS: readonly SegmentedOption<MemoryCategory>[] = [
  { value: "PROFILE", label: "用户画像" },
  { value: "COMPREHENSIVE", label: "综合记忆" },
];

const GLOBAL_MEMORY_SCOPE: MemoryScope = { type: "GLOBAL", id: "" };

interface MemorySectionProps {
  createSignal: number;
}

/**
 * 设置分区：记忆管理（支持全局记忆 + 所有非全局工作区作用域巡检/清理 + 上下排序 + 常驻置顶）。
 */
export function MemorySection({ createSignal }: MemorySectionProps) {
  const client = useNodeStore((s) => s.client);
  const workspaces = useChatStore((s) => s.workspaces);
  const [scope, setScope] = useState<MemoryScope>(GLOBAL_MEMORY_SCOPE);
  const [extraScopes, setExtraScopes] = useState<MemoryScope[]>([]);
  const [category, setCategory] = useState<MemoryCategory>("PROFILE");
  const [files, setFiles] = useState<MemoryFile[]>([]);
  const [createOpen, setCreateOpen] = useState(false);
  const [newName, setNewName] = useState("");
  const [editing, setEditing] = useState<{ name: string; content: string } | null>(null);
  const [confirmClearScope, setConfirmClearScope] = useState(false);
  const [deleteFileTarget, setDeleteFileTarget] = useState<MemoryFile | null>(null);
  const [globalCfg, setGlobalCfg] = useState<SessionConfig>({});
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  function scopeLabel(s: MemoryScope): string {
    if (s.type === "GLOBAL") return "全局记忆";
    const ws = workspaces.find((w) => w.id === s.id);
    return ws ? `工作区 · ${ws.name}` : `工作区 · ${s.id.slice(0, 8)}`;
  }

  async function reload(targetScope = scope) {
    if (!client) return;
    const [all, nonGlobal] = await Promise.all([
      client.listMemoryFiles(targetScope),
      client.listNonGlobalMemoryScopes(),
    ]);
    setFiles(all.filter((f) => f.category === category));
    setExtraScopes(nonGlobal);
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
    reload().catch((e) => setError(String(e)));
  }, [client, category, scope.type, scope.id]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setNewName("");
      setCreateOpen(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  async function handleCreate() {
    if (!client || !newName.trim()) return;
    const name = newName.trim();
    await client.writeMemoryFile(scope, category, name, "");
    setCreateOpen(false);
    await reload();
    setNotice(`已新建记忆：${name}`);
  }

  async function handleSave() {
    if (!client || !editing) return;
    await client.writeMemoryFile(scope, category, editing.name, editing.content);
    setEditing(null);
    await reload();
    setNotice("记忆已保存");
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
      await reload();
    }
  }

  async function handleDeleteCurrentScope() {
    if (!client || scope.type === "GLOBAL") return;
    try {
      await client.deleteMemoryScope(scope);
      setScope(GLOBAL_MEMORY_SCOPE);
      await reload(GLOBAL_MEMORY_SCOPE);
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
              <select
                value={globalCfg.memoryExtractModelId ?? ""}
                onChange={(e) => void patchExtractCfg({ memoryExtractModelId: e.target.value })}
                className={FIELD_CLS}
              >
                <option value="">跟随当前聊天模型</option>
                {chatModels.map((m) => (
                  <option key={m.id} value={m.id}>
                    {m.name || m.wireId}
                  </option>
                ))}
              </select>
            </FieldLabel>
            <FieldLabel label="记忆提取预设">
              <select
                value={globalCfg.memoryExtractPresetId ?? ""}
                onChange={(e) => void patchExtractCfg({ memoryExtractPresetId: e.target.value })}
                className={FIELD_CLS}
              >
                <option value="">跟随默认提取预设</option>
                {presets.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.name || p.id}
                  </option>
                ))}
              </select>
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

      <CardGroup title={`${scopeLabel(scope)}（${files.length}）`} padding="list" divided>
        {files.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          files.map((f, idx) => (
            <ListRow
              key={f.name}
              appearance="grouped"
              stopTrailingPropagation
              onClick={() => setEditing({ name: f.name, content: f.content })}
              leading={<AppIcons.Memory className="h-[18px] w-[18px] text-[var(--mio-accent)]" />}
              title={f.name}
              subtitle={f.content || undefined}
              trailing={
                <>
                  {idx > 0 && (
                    <IconButton label="上移" size="sm" onClick={() => void handleMove(idx, -1)}>
                      <AppIcons.Promote className="h-3.5 w-3.5" />
                    </IconButton>
                  )}
                  {idx < files.length - 1 && (
                    <IconButton label="下移" size="sm" onClick={() => void handleMove(idx, 1)}>
                      <AppIcons.Demote className="h-3.5 w-3.5" />
                    </IconButton>
                  )}
                  <IconButton
                    label={f.pinned ? "取消常驻注入" : "设为常驻注入"}
                    size="sm"
                    onClick={() =>
                      void client
                        .setMemoryPinned(scope, category, f.name, !f.pinned)
                        .then(() => reload())
                    }
                  >
                    {f.pinned ? (
                      <AppIcons.Pin className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
                    ) : (
                      <AppIcons.Unpin className="h-3.5 w-3.5" />
                    )}
                  </IconButton>
                  <IconButton
                    label="删除记忆"
                    size="sm"
                    danger
                    onClick={() => setDeleteFileTarget(f)}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </>
              }
            />
          ))
        )}
      </CardGroup>

      <ModalDialog open={createOpen} onClose={() => setCreateOpen(false)} maxWidthClass="max-w-[400px]">
        <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-[15px] font-semibold text-[var(--mio-text)]">新建记忆</span>
          <IconButton label="关闭" size="sm" onClick={() => setCreateOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex flex-col gap-4 p-5">
          <FieldLabel label="记忆文件名">
            <input
              autoFocus
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
              placeholder="如：coding-style.md"
              className={FIELD_CLS}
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

      <ModalDialog
        open={editing !== null}
        onClose={() => setEditing(null)}
        maxWidthClass="max-w-[560px]"
      >
        {editing && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-[15px] font-semibold text-[var(--mio-text)]">
                {editing.name}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setEditing(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-4 p-5">
              <textarea
                rows={12}
                value={editing.content}
                onChange={(e) => setEditing({ ...editing, content: e.target.value })}
                className={`${FIELD_CLS} resize-y text-[13px] leading-relaxed`}
              />
              <div className="flex justify-end gap-2">
                <button type="button" onClick={() => setEditing(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button type="button" onClick={() => void handleSave()} className={PRIMARY_BTN_CLS}>
                  保存
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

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
          await client.deleteMemoryFile(scope, category, name);
          await reload();
          setNotice(`已删除记忆：${name}`);
        }}
      />
    </div>
  );
}
