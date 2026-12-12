import { useEffect, useState } from "react";
import type { MemoryCategory, MemoryFile, TavernPreset } from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "@/designsystem";
import { resolveEffectiveSessionConfig, useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

const CAT_OPTS: readonly SegmentedOption<MemoryCategory>[] = [
  { value: "PROFILE", label: "工作区画像" },
  { value: "COMPREHENSIVE", label: "工作区综合记忆" },
];

interface SessionMemoryTabProps {
  workspaceId: string;
  workspaceName: string;
  onStatus: (notice: string | null, error?: string | null) => void;
}

/**
 * 会话配置盒 → 当前工作区记忆页：
 * 严格隔离在当前工作区（`WORKSPACE`），不与全局设置中的全局记忆混淆。
 */
export function SessionMemoryTab({
  workspaceId,
  workspaceName,
  onStatus,
}: SessionMemoryTabProps) {
  const client = useNodeStore((s) => s.client);
  const chat = useChatStore();
  const effectiveCfg = resolveEffectiveSessionConfig(chat);

  const [category, setCategory] = useState<MemoryCategory>("PROFILE");
  const [files, setFiles] = useState<MemoryFile[]>([]);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [creating, setCreating] = useState(false);
  const [newName, setNewName] = useState("");
  const [editing, setEditing] = useState<{ name: string; content: string } | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<MemoryFile | null>(null);
  const [deleting, setDeleting] = useState(false);

  const effectiveWorkspaceId = workspaceId || "default";
  const scope = { type: "WORKSPACE" as const, id: effectiveWorkspaceId };
  const chatModels = chat.models.filter((m) => m.type === "CHAT");

  async function reload() {
    if (!client) return;
    const all = await client.listMemoryFiles(scope);
    setFiles(all.filter((f) => f.category === category));
  }

  useEffect(() => {
    reload().catch((e) => onStatus(null, e instanceof Error ? e.message : String(e)));
  }, [client, effectiveWorkspaceId, category]);

  useEffect(() => {
    if (!client) return;
    let cancelled = false;
    client
      .listPresets()
      .then((list) => !cancelled && setPresets(list))
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [client]);

  async function handleCreate() {
    if (!client || !newName.trim()) return;
    const name = newName.trim();
    await client.writeMemoryFile(scope, category, name, "");
    setNewName("");
    setCreating(false);
    await reload();
    onStatus(`已新建工作区记忆：${name}`);
  }

  async function handleSaveEdit() {
    if (!client || !editing) return;
    await client.writeMemoryFile(scope, category, editing.name, editing.content);
    setEditing(null);
    await reload();
    onStatus("工作区记忆已保存");
  }

  async function handleConfirmDelete() {
    if (!client || !deleteTarget) return;
    setDeleting(true);
    try {
      await client.deleteMemoryFile(scope, category, deleteTarget.name);
      setDeleteTarget(null);
      await reload();
      onStatus("记忆文件已删除");
    } catch (e) {
      onStatus(null, e instanceof Error ? e.message : String(e));
    } finally {
      setDeleting(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <CardGroup title="提取策略" variant="inset" bodyClassName="flex flex-col gap-3">
        <div className="flex items-center justify-between gap-3">
          <div className="min-w-0">
            <div className="text-[13px] font-medium text-[var(--mio-text)]">本会话每轮自动提取记忆</div>
            <div className="text-[11.5px] text-[var(--mio-text-muted)]">
              归属工作区：{workspaceName || "默认工作区"}
            </div>
          </div>
          <TactileSwitch
            checked={effectiveCfg.memoryAutoExtract ?? false}
            onChange={(v) => void chat.updateSessionConfig(client, { memoryAutoExtract: v })}
            label="每轮自动提取记忆"
          />
        </div>
        <div className="grid grid-cols-2 gap-3">
          <FieldLabel label="提取模型">
            <select
              value={effectiveCfg.memoryExtractModelId ?? ""}
              onChange={(e) => {
                onStatus(null, null);
                void chat.updateSessionConfig(client, { memoryExtractModelId: e.target.value });
              }}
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
          <FieldLabel label="提取预设">
            <select
              value={effectiveCfg.memoryExtractPresetId ?? ""}
              onChange={(e) => {
                onStatus(null, null);
                void chat.updateSessionConfig(client, { memoryExtractPresetId: e.target.value });
              }}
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

      <div className="flex flex-wrap items-center justify-between gap-2">
        <SegmentedPill value={category} options={CAT_OPTS} onChange={setCategory} size="sm" />
        <button
          type="button"
          onClick={() => setCreating((v) => !v)}
          className={PRIMARY_BTN_CLS}
        >
          <AppIcons.Add className="h-3.5 w-3.5" />
          <span>新建记忆</span>
        </button>
      </div>

      {creating && (
        <CardGroup variant="inset" bodyClassName="flex items-end gap-2">
          <div className="flex-1">
            <FieldLabel label="记忆文件名">
              <input
                autoFocus
                value={newName}
                onChange={(e) => setNewName(e.target.value)}
                onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
                placeholder="如：project-notes.md"
                className={FIELD_CLS}
              />
            </FieldLabel>
          </div>
          <button type="button" onClick={() => setCreating(false)} className={GHOST_BTN_CLS}>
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
        </CardGroup>
      )}

      {editing ? (
        <CardGroup
          title={editing.name}
          variant="inset"
          titleAction={
            <button type="button" onClick={() => setEditing(null)} className={GHOST_BTN_CLS}>
              返回列表
            </button>
          }
          bodyClassName="flex flex-col gap-3"
        >
          <textarea
            rows={10}
            value={editing.content}
            onChange={(e) => setEditing({ ...editing, content: e.target.value })}
            className={`${FIELD_CLS} resize-y font-mono`}
          />
          <div className="flex justify-end gap-2">
            <button type="button" onClick={() => setEditing(null)} className={GHOST_BTN_CLS}>
              取消
            </button>
            <button type="button" onClick={() => void handleSaveEdit()} className={PRIMARY_BTN_CLS}>
              保存
            </button>
          </div>
        </CardGroup>
      ) : (
        <CardGroup
          title={`记忆文件（${files.length}）`}
          variant="inset"
          padding="list"
          divided
        >
          {files.length === 0 ? (
            <EmptyState className="py-7" />
          ) : (
            files.map((f) => (
              <ListRow
                key={f.name}
                appearance="grouped"
                stopTrailingPropagation
                onClick={() => setEditing({ name: f.name, content: f.content })}
                leading={<AppIcons.Memory className="h-4 w-4 text-[var(--mio-accent)]" />}
                title={f.name}
                subtitle={f.content || undefined}
                trailing={
                  <>
                    <IconButton
                      label={f.pinned ? "取消常驻" : "设为常驻"}
                      size="sm"
                      onClick={() =>
                        client &&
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
                      onClick={() => setDeleteTarget(f)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </>
                }
              />
            ))
          )}
        </CardGroup>
      )}

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除工作区记忆？"
        description={
          deleteTarget
            ? `确定删除记忆文件「${deleteTarget.name}」？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        busy={deleting}
        onClose={() => setDeleteTarget(null)}
        onConfirm={() => void handleConfirmDelete()}
      />
    </div>
  );
}
