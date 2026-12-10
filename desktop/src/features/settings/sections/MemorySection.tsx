import { useEffect, useState } from "react";
import type { MemoryCategory, MemoryFile, MemoryScopeType } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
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

/**
 * 设置分区：记忆（直连总插座 `/api/v1/memory/*`，按 全局/工作区 × 画像/综合 管理）。
 */
export function MemorySection() {
  const client = useNodeStore((s) => s.client);
  const activeWorkspaceId = useChatStore((s) => s.activeWorkspaceId);
  const [scopeType, setScopeType] = useState<MemoryScopeType>("GLOBAL");
  const [category, setCategory] = useState<MemoryCategory>("PROFILE");
  const [files, setFiles] = useState<MemoryFile[]>([]);
  const [selectedName, setSelectedName] = useState<string | null>(null);
  const [content, setContent] = useState("");
  const [newName, setNewName] = useState("");
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const scope = { type: scopeType, id: scopeType === "WORKSPACE" ? activeWorkspaceId ?? "" : "" };

  async function reload(keepName?: string | null) {
    if (!client) return;
    const all = await client.listMemoryFiles(scope);
    const filtered = all.filter((f) => f.category === category);
    setFiles(filtered);
    const target = filtered.find((f) => f.name === (keepName ?? selectedName)) ?? filtered[0] ?? null;
    setSelectedName(target?.name ?? null);
    setContent(target?.content ?? "");
  }

  useEffect(() => {
    if (!client) return;
    reload(null).catch((e) => setError(String(e)));
  }, [client, scopeType, category, activeWorkspaceId]);

  if (!client) return <DisconnectedCard />;

  async function handleCreate() {
    if (!client || !newName.trim()) return;
    const name = newName.trim();
    await client.writeMemoryFile(scope, category, name, "");
    setNewName("");
    await reload(name);
    setNotice(`已新建记忆：${name}`);
  }

  async function handleSave() {
    if (!client || !selectedName) return;
    await client.writeMemoryFile(scope, category, selectedName, content);
    await reload(selectedName);
    setNotice("记忆已保存");
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center gap-2.5">
        <SegmentedPill value={scopeType} options={SCOPE_OPTS} onChange={setScopeType} size="sm" />
        <SegmentedPill value={category} options={CAT_OPTS} onChange={setCategory} size="sm" />
      </div>
      <StatusBanner error={error} notice={notice} />

      <EntityCard className="flex items-center gap-2.5">
        <input
          value={newName}
          onChange={(e) => setNewName(e.target.value)}
          onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
          placeholder="新建记忆文件名"
          className={FIELD_CLS}
        />
        <button
          type="button"
          disabled={!newName.trim()}
          onClick={() => void handleCreate()}
          className={PRIMARY_BTN_CLS}
        >
          新建
        </button>
      </EntityCard>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[220px_1fr]">
        <EntityCard padding="sm" className="flex flex-col gap-1">
          {files.length === 0 ? (
            <EmptyState className="py-6" />
          ) : (
            files.map((f) => (
              <div
                key={f.name}
                onClick={() => {
                  setSelectedName(f.name);
                  setContent(f.content);
                }}
                className={`flex cursor-pointer items-center justify-between gap-1 rounded-[10px] px-2.5 py-2 text-[12.5px] ${
                  f.name === selectedName
                    ? "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                    : "text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
                }`}
              >
                <span className="truncate">{f.name}</span>
                <div className="flex shrink-0 items-center" onClick={(e) => e.stopPropagation()}>
                  <IconButton
                    label={f.pinned ? "取消常驻注入" : "设为常驻注入"}
                    size="sm"
                    onClick={() =>
                      void client
                        .setMemoryPinned(scope, category, f.name, !f.pinned)
                        .then(() => reload(selectedName))
                    }
                  >
                    {f.pinned ? (
                      <AppIcons.Pin className="h-3 w-3 text-[var(--mio-accent)]" />
                    ) : (
                      <AppIcons.Unpin className="h-3 w-3" />
                    )}
                  </IconButton>
                  <IconButton
                    label="删除记忆"
                    size="sm"
                    danger
                    onClick={() =>
                      void client
                        .deleteMemoryFile(scope, category, f.name)
                        .then(() => reload(null))
                    }
                  >
                    <AppIcons.Delete className="h-3 w-3" />
                  </IconButton>
                </div>
              </div>
            ))
          )}
        </EntityCard>

        {selectedName ? (
          <EntityCard className="flex flex-col gap-3">
            <div className="flex items-center justify-between">
              <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">{selectedName}</span>
              <button type="button" onClick={() => void handleSave()} className={PRIMARY_BTN_CLS}>
                保存
              </button>
            </div>
            <textarea
              rows={12}
              value={content}
              onChange={(e) => setContent(e.target.value)}
              className={`${FIELD_CLS} resize-y text-[13px] leading-relaxed`}
            />
          </EntityCard>
        ) : (
          <EntityCard className="flex items-center justify-center py-12">
            <EmptyState />
          </EntityCard>
        )}
      </div>
    </div>
  );
}
