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
  onSearchChange: (q: string) => void;
  onNewChat: () => void;
  onSelectAssistant: (id: string | null) => void;
  onSelectSession: (id: string) => void;
  onRenameSession: (id: string, title: string) => void;
  onTogglePin: (id: string, pinned: boolean) => void;
  onDeleteSession: (id: string) => void;
}

export function ChatSidebar({
  assistants,
  sessions,
  selectedAssistantId,
  activeSessionId,
  generatingSessions,
  searchQuery,
  connected,
  onSearchChange,
  onNewChat,
  onSelectAssistant,
  onSelectSession,
  onRenameSession,
  onTogglePin,
  onDeleteSession,
}: ChatSidebarProps) {
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingTitle, setEditingTitle] = useState("");

  const filteredSessions = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    if (!q) return sessions;
    return sessions.filter((s) => (s.title || "").toLowerCase().includes(q));
  }, [sessions, searchQuery]);

  function startRename(s: ChatSession) {
    setEditingId(s.id);
    setEditingTitle(s.title);
  }

  function commitRename(id: string) {
    const trimmed = editingTitle.trim();
    if (trimmed) onRenameSession(id, trimmed);
    setEditingId(null);
  }

  return (
    <aside className="flex h-full w-[268px] shrink-0 select-none flex-col border-r border-[var(--mio-border)] bg-[var(--mio-surface)]">
      <div className="flex items-center gap-2 p-3">
        <button
          type="button"
          disabled={!connected}
          onClick={onNewChat}
          className="inline-flex h-9 flex-1 cursor-pointer items-center justify-center gap-1.5 rounded-[var(--mio-radius-sm)] bg-[var(--mio-accent)] px-3 text-[13px] font-medium text-[var(--mio-accent-fg)] transition-opacity hover:opacity-90 disabled:cursor-default disabled:opacity-45"
        >
          <AppIcons.NewChat className="h-4 w-4" />
          <span>新建对话</span>
        </button>
      </div>

      <div className="px-3 pb-2">
        <div className="flex items-center gap-1.5 rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-[var(--mio-bg)] px-2.5 py-1.5">
          <AppIcons.Search className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
          <input
            value={searchQuery}
            onChange={(e) => onSearchChange(e.target.value)}
            placeholder="搜索会话"
            className="w-full border-0 bg-transparent text-[12.5px] text-[var(--mio-text)] outline-none placeholder:text-[var(--mio-text-muted)]"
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
        <div className="flex items-center gap-1 overflow-x-auto px-3 pb-2">
          <button
            type="button"
            onClick={() => onSelectAssistant(null)}
            className={`shrink-0 cursor-pointer rounded-full px-2.5 py-1 text-[11.5px] transition-colors ${
              selectedAssistantId === null
                ? "bg-[var(--mio-accent-soft)] font-medium text-[var(--mio-accent)]"
                : "bg-[var(--mio-surface-elevated)] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
            }`}
          >
            全部
          </button>
          {assistants.map((a) => (
            <button
              key={a.id}
              type="button"
              onClick={() => onSelectAssistant(a.id)}
              className={`shrink-0 cursor-pointer rounded-full px-2.5 py-1 text-[11.5px] transition-colors ${
                selectedAssistantId === a.id
                  ? "bg-[var(--mio-accent-soft)] font-medium text-[var(--mio-accent)]"
                  : "bg-[var(--mio-surface-elevated)] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
              }`}
            >
              {a.name || a.id}
            </button>
          ))}
        </div>
      )}

      <div className="min-h-0 flex-1 overflow-y-auto px-2 pb-3">
        {filteredSessions.length === 0 ? (
          <EmptyState className="px-2 py-4" />
        ) : (
          <ul className="m-0 flex list-none flex-col gap-0.5 p-0">
            {filteredSessions.map((s) => {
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
                      className="w-full rounded-[var(--mio-radius-sm)] border border-[var(--mio-accent)] bg-[var(--mio-bg)] px-2.5 py-1.5 text-[13px] text-[var(--mio-text)] outline-none"
                    />
                  ) : (
                    <div
                      onClick={() => onSelectSession(s.id)}
                      className={`flex cursor-pointer items-center justify-between gap-1.5 rounded-[var(--mio-radius-sm)] px-2.5 py-2 text-[13px] transition-colors ${
                        active
                          ? "bg-[var(--mio-accent-soft)] font-medium text-[var(--mio-accent)]"
                          : "text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
                      }`}
                    >
                      <span className="flex min-w-0 items-center gap-2">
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
                        className="flex shrink-0 items-center opacity-0 transition-opacity group-hover:opacity-100"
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
                        <IconButton
                          label="重命名"
                          size="sm"
                          onClick={() => startRename(s)}
                        >
                          <AppIcons.Edit className="h-3 w-3" />
                        </IconButton>
                        <IconButton
                          label="删除会话"
                          size="sm"
                          danger
                          onClick={() => onDeleteSession(s.id)}
                        >
                          <AppIcons.Delete className="h-3 w-3" />
                        </IconButton>
                      </div>
                    </div>
                  )}
                </li>
              );
            })}
          </ul>
        )}
      </div>
    </aside>
  );
}
