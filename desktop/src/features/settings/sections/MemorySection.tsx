import { useEffect, useRef, useState } from "react";
import type { MemoryCategory, MemoryFile, MemoryScopeType } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

const SCOPE_OPTS: readonly SegmentedOption<MemoryScopeType>[] = [
  { value: "GLOBAL", label: "全局记忆" },
  { value: "WORKSPACE", label: "当前工作区" },
];

const CAT_OPTS: readonly SegmentedOption<MemoryCategory>[] = [
  { value: "PROFILE", label: "用户画像" },
  { value: "COMPREHENSIVE", label: "综合记忆" },
];

interface MemorySectionProps {
  createSignal: number;
}

/**
 * 设置分区：记忆（清爽列表 + 右上角 `+` 弹窗新建 + 点击项弹窗编辑）。
 */
export function MemorySection({ createSignal }: MemorySectionProps) {
  const client = useNodeStore((s) => s.client);
  const activeWorkspaceId = useChatStore((s) => s.activeWorkspaceId);
  const [scopeType, setScopeType] = useState<MemoryScopeType>("GLOBAL");
  const [category, setCategory] = useState<MemoryCategory>("PROFILE");
  const [files, setFiles] = useState<MemoryFile[]>([]);
  const [createOpen, setCreateOpen] = useState(false);
  const [newName, setNewName] = useState("");
  const [editing, setEditing] = useState<{ name: string; content: string } | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  const scope = { type: scopeType, id: scopeType === "WORKSPACE" ? activeWorkspaceId ?? "" : "" };

  async function reload() {
    if (!client) return;
    const all = await client.listMemoryFiles(scope);
    setFiles(all.filter((f) => f.category === category));
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client, scopeType, category, activeWorkspaceId]);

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

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center gap-2.5">
        <SegmentedPill value={scopeType} options={SCOPE_OPTS} onChange={setScopeType} size="sm" />
        <SegmentedPill value={category} options={CAT_OPTS} onChange={setCategory} size="sm" />
      </div>
      <StatusBanner error={error} notice={notice} />

      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          记忆条目（{files.length}）
        </div>
        {files.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {files.map((f) => (
              <div
                key={f.name}
                onClick={() => setEditing({ name: f.name, content: f.content })}
                className="mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
              >
                <div className="flex min-w-0 items-center gap-3">
                  <AppIcons.Memory className="h-[18px] w-[18px] shrink-0 text-[var(--mio-accent)]" />
                  <div className="min-w-0">
                    <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                      {f.name}
                    </div>
                    {f.content && (
                      <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">
                        {f.content}
                      </div>
                    )}
                  </div>
                </div>
                <div className="flex shrink-0 items-center gap-1" onClick={(e) => e.stopPropagation()}>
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
                    onClick={() =>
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
    </div>
  );
}
