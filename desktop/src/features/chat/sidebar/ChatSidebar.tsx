import { useMemo, useState } from "react";
import type { Assistant, ChatSession } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";

interface ChatSidebarProps {
  assistants: Assistant[];
  sessions: ChatSession[];
  selectedAssistantId: string | null;
  activeSessionId: string | null;
  generatingSessions: Record<string, boolean>;
  searchQuery: string;
  connected: boolean;
  nodeLabel: string;
  previewMode: boolean;
  onSearchChange: (q: string) => void;
  onNewChat: () => void;
  onSelectAssistant: (id: string | null) => void;
  onSelectSession: (id: string) => void;
  onRenameSession: (id: string, title: string) => void;
  onTogglePin: (id: string, pinned: boolean) => void;
  onDeleteSession: (id: string) => void;
  onOpenNodePanel: () => void;
}

export function ChatSidebar({
  assistants,
  sessions,
  selectedAssistantId,
  activeSessionId,
  generatingSessions,
  searchQuery,
  connected,
  nodeLabel,
  previewMode,
  onSearchChange,
  onNewChat,
  onSelectAssistant,
  onSelectSession,
  onRenameSession,
  onTogglePin,
  onDeleteSession,
  onOpenNodePanel,
}: ChatSidebarProps) {
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingTitle, setEditingTitle] = useState("");

  const filteredSessions = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    if (!q) return sessions;
    return sessions.filter((s) => (s.title || "").toLowerCase().includes(q));
  }, [sessions, searchQuery]);

  const pinnedList = useMemo(
    () => filteredSessions.filter((s) => s.pinned),
    [filteredSessions],
  );
  const regularList = useMemo(
    () => filteredSessions.filter((s) => !s.pinned),
    [filteredSessions],
  );

  function startRename(s: ChatSession) {
    setEditingId(s.id);
    setEditingTitle(s.title);
  }

  function commitRename(id: string) {
    const trimmed = editingTitle.trim();
    if (trimmed) onRenameSession(id, trimmed);
    setEditingId(null);
  }

  function renderSessionRow(s: ChatSession) {
    const active = s.id === activeSessionId;
    const running = Boolean(generatingSessions[s.id]);
    return (
      <li key={s.id} className="group relative">
        {editingId === s.id ? (
          <input
            autoFocus
            value={editingTitle}
            onChange={(e) => setEditingTitle(e.target.value)}
            onBlur={() => commitRename(s.id)}
            onKeyDown={(e) => {
              if (e.key === "Enter") commitRename(s.id);
              if (e.key === "Escape") setEditingId(null);
            }}
            className="w-full rounded-[12px] border border-[var(--mio-accent)] bg-[var(--mio-surface)] px-3 py-2 text-[13px] text-[var(--mio-text)] outline-none"
          />
        ) : (
          <div
            onClick={() => onSelectSession(s.id)}
            className={`mio-tactile relative flex cursor-pointer items-center justify-between gap-1.5 rounded-[12px] px-3 py-2 text-[13px] transition-colors ${
              active
                ? "bg-[var(--mio-accent-soft)]/75 font-medium text-[var(--mio-accent-soft-fg)] shadow-[var(--mio-highlight-top)]"
                : "text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]/75"
            }`}
          >
            {active && (
              <span className="absolute left-1 top-2.5 bottom-2.5 w-[3px] rounded-full bg-[var(--mio-accent)]" />
            )}
            <span className="flex min-w-0 items-center gap-2 pl-1">
              {running ? (
                <AppIcons.Loading className="h-3.5 w-3.5 shrink-0 animate-spin text-[var(--mio-accent)]" />
              ) : s.pinned ? (
                <AppIcons.Pin className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
              ) : (
                <AppIcons.Chat className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
              )}
              <span className="truncate">{s.title || "未命名会话"}</span>
            </span>

            <div
              className="flex shrink-0 items-center opacity-0 transition-opacity duration-150 group-hover:opacity-100"
              onClick={(e) => e.stopPropagation()}
            >
              <IconButton
                label={s.pinned ? "取消置顶" : "置顶"}
                size="sm"
                onClick={() => onTogglePin(s.id, !s.pinned)}
              >
                {s.pinned ? (
                  <AppIcons.Unpin className="h-3 w-3" />
                ) : (
                  <AppIcons.Pin className="h-3 w-3" />
                )}
              </IconButton>
              <IconButton label="重命名" size="sm" onClick={() => startRename(s)}>
                <AppIcons.Edit className="h-3 w-3" />
              </IconButton>
              <IconButton label="删除会话" size="sm" danger onClick={() => onDeleteSession(s.id)}>
                <AppIcons.Delete className="h-3 w-3" />
              </IconButton>
            </div>
          </div>
        )}
      </li>
    );
  }

  return (
    <aside className="relative z-10 flex h-full w-[274px] shrink-0 select-none flex-col border-r border-[var(--mio-border)]/75 bg-[var(--mio-surface-low)]/92 backdrop-blur-xl">
      <div className="flex items-center justify-between px-4 pb-2 pt-3.5">
        <div className="flex items-center gap-2">
          <span
            style={{
              boxShadow:
                "inset 0 1px 0 rgba(255,255,255,0.35), 0 3px 10px -2px color-mix(in srgb, var(--mio-accent) 45%, transparent)",
            }}
            className="inline-flex h-7 w-7 items-center justify-center rounded-[10px] bg-[var(--mio-accent)] text-[13px] font-bold text-[var(--mio-accent-fg)]"
          >
            M
          </span>
          <span className="text-[14.5px] font-semibold tracking-tight text-[var(--mio-text)]">
            Mio
          </span>
        </div>

        <button
          type="button"
          disabled={!connected}
          onClick={onNewChat}
          title="新建对话"
          className="mio-tactile inline-flex h-8 cursor-pointer items-center gap-1 rounded-full border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 text-[12px] font-medium text-[var(--mio-text)] shadow-[var(--mio-highlight-top),0_1px_3px_rgba(0,0,0,0.05)] hover:bg-[var(--mio-surface-hover)] disabled:cursor-default disabled:opacity-40"
        >
          <AppIcons.NewChat className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
          <span>新建</span>
        </button>
      </div>

      {/* 凹槽物理搜索栏 */}
      <div className="px-3.5 py-2">
        <div
          style={{ boxShadow: "var(--mio-shadow-inset)" }}
          className="flex items-center gap-2 rounded-[12px] bg-[var(--mio-surface-container)]/85 px-3 py-1.5"
        >
          <AppIcons.Search className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
          <input
            value={searchQuery}
            onChange={(e) => onSearchChange(e.target.value)}
            placeholder="搜索会话"
            className="w-full border-0 bg-transparent text-[12.5px] text-[var(--mio-text)] outline-none placeholder:text-[var(--mio-text-muted)]/75"
          />
          {searchQuery && (
            <button
              type="button"
              onClick={() => onSearchChange("")}
              className="cursor-pointer text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
              aria-label="清空搜索"
            >
              <AppIcons.Close className="h-3.5 w-3.5" />
            </button>
          )}
        </div>
      </div>

      {assistants.length > 0 && (
        <div className="flex items-center gap-1.5 overflow-x-auto px-3.5 pb-2.5">
          <button
            type="button"
            onClick={() => onSelectAssistant(null)}
            className={`mio-tactile shrink-0 cursor-pointer rounded-full px-2.5 py-1 text-[11.5px] transition-colors ${
              selectedAssistantId === null
                ? "bg-[var(--mio-accent)] font-medium text-[var(--mio-accent-fg)] shadow-[0_2px_6px_-1px_rgba(0,0,0,0.18)]"
                : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
            }`}
          >
            全部
          </button>
          {assistants.map((a) => (
            <button
              key={a.id}
              type="button"
              onClick={() => onSelectAssistant(a.id)}
              className={`mio-tactile shrink-0 cursor-pointer rounded-full px-2.5 py-1 text-[11.5px] transition-colors ${
                selectedAssistantId === a.id
                  ? "bg-[var(--mio-accent)] font-medium text-[var(--mio-accent-fg)] shadow-[0_2px_6px_-1px_rgba(0,0,0,0.18)]"
                  : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
              }`}
            >
              {a.name || a.id}
            </button>
          ))}
        </div>
      )}

      <div className="min-h-0 flex-1 overflow-y-auto px-2.5 pb-3">
        {filteredSessions.length === 0 ? (
          <EmptyState className="px-2 py-4" />
        ) : (
          <div className="flex flex-col gap-3">
            {pinnedList.length > 0 && (
              <div>
                <div className="px-2.5 pb-1 text-[11px] font-medium text-[var(--mio-text-muted)]/80">
                  置顶
                </div>
                <ul className="m-0 flex list-none flex-col gap-0.5 p-0">
                  {pinnedList.map(renderSessionRow)}
                </ul>
              </div>
            )}
            {regularList.length > 0 && (
              <div>
                {pinnedList.length > 0 && (
                  <div className="px-2.5 pb-1 text-[11px] font-medium text-[var(--mio-text-muted)]/80">
                    最近
                  </div>
                )}
                <ul className="m-0 flex list-none flex-col gap-0.5 p-0">
                  {regularList.map(renderSessionRow)}
                </ul>
              </div>
            )}
          </div>
        )}
      </div>

      {/* 底部节点状态底条（仿安卓抽屉底部工作区栏） */}
      <div className="border-t border-[var(--mio-border)]/70 p-2.5">
        <button
          type="button"
          onClick={onOpenNodePanel}
          className="mio-tactile flex w-full cursor-pointer items-center justify-between gap-2 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface)] px-3 py-2 text-left shadow-[var(--mio-highlight-top),0_1px_3px_rgba(0,0,0,0.04)] hover:bg-[var(--mio-surface-hover)]"
        >
          <span className="flex min-w-0 items-center gap-2">
            <span
              className={`h-2 w-2 shrink-0 rounded-full ${
                previewMode
                  ? "bg-[var(--mio-accent)]"
                  : connected
                    ? "bg-[var(--mio-success)]"
                    : "bg-[var(--mio-outline)]"
              }`}
            />
            <span className="truncate text-[12.5px] font-medium text-[var(--mio-text)]">
              {nodeLabel}
            </span>
          </span>
          <AppIcons.Server className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
        </button>
      </div>
    </aside>
  );
}
