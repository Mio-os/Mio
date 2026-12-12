import { useEffect, useState } from "react";
import type { MemoryCategory, MemoryFile } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
} from "@/features/settings/sections/SocketGuard";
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
  const [creating, setCreating] = useState(false);
  const [newName, setNewName] = useState("");
  const [editing, setEditing] = useState<{ name: string; content: string } | null>(null);

  const scope = { type: "WORKSPACE" as const, id: workspaceId };

  async function reload() {
    if (!client || !workspaceId) return;
    const all = await client.listMemoryFiles(scope);
    setFiles(all.filter((f) => f.category === category));
  }

  useEffect(() => {
    reload().catch((e) => onStatus(null, e instanceof Error ? e.message : String(e)));
  }, [client, workspaceId, category]);

  async function handleCreate() {
    if (!client || !workspaceId || !newName.trim()) return;
    const name = newName.trim();
    await client.writeMemoryFile(scope, category, name, "");
    setNewName("");
    setCreating(false);
    await reload();
    onStatus(`已新建工作区记忆：${name}`);
  }

  async function handleSaveEdit() {
    if (!client || !workspaceId || !editing) return;
    await client.writeMemoryFile(scope, category, editing.name, editing.content);
    setEditing(null);
    await reload();
    onStatus("工作区记忆已保存");
  }

  return (
    <div className="flex flex-col gap-3.5">
      <EntityCard className="flex items-center justify-between gap-3">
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
      </EntityCard>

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
        <EntityCard className="flex items-end gap-2">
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
        </EntityCard>
      )}

      {editing ? (
        <EntityCard className="flex flex-col gap-3">
          <div className="flex items-center justify-between">
            <span className="font-mono text-[13px] font-semibold text-[var(--mio-text)]">
              {editing.name}
            </span>
            <button type="button" onClick={() => setEditing(null)} className={GHOST_BTN_CLS}>
              返回列表
            </button>
          </div>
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
        </EntityCard>
      ) : (
        <EntityCard className="flex flex-col gap-2">
          <div className="text-[12.5px] font-semibold text-[var(--mio-accent)]">
            记忆文件（{files.length}）
          </div>
          {files.length === 0 ? (
            <EmptyState className="py-7" />
          ) : (
            <div className="flex flex-col gap-1.5">
              {files.map((f) => (
                <div
                  key={f.name}
                  onClick={() => setEditing({ name: f.name, content: f.content })}
                  className="mio-tactile flex cursor-pointer items-center justify-between gap-2 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3 py-2.5"
                >
                  <div className="flex min-w-0 items-center gap-2.5">
                    <AppIcons.Memory className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                    <div className="min-w-0">
                      <div className="truncate text-[12.5px] font-medium text-[var(--mio-text)]">
                        {f.name}
                      </div>
                      {f.content && (
                        <div className="truncate text-[11px] text-[var(--mio-text-muted)]">
                          {f.content}
                        </div>
                      )}
                    </div>
                  </div>
                  <div
                    className="flex shrink-0 items-center gap-1"
                    onClick={(e) => e.stopPropagation()}
                  >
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
                      onClick={() =>
                        client &&
                        void client.deleteMemoryFile(scope, category, f.name).then(() => reload())
                      }
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </div>
                </div>
              ))}
            </div>
          )}
        </EntityCard>
      )}
    </div>
  );
}
