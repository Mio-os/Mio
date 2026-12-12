import { useEffect, useMemo, useState } from "react";
import type { ToolCatalogItem } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { groupLocalToolCatalog, type GroupedToolSet } from "@/features/tools/localToolMeta";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "./SocketGuard";

interface LocalToolsCatalogPanelProps {
  catalog: ToolCatalogItem[];
}

/**
 * 设置 → 本地工具目录（1:1 还原安卓 `LocalToolsContent.kt` + `LocalToolsDetailScreen.kt`）：
 * 按安卓 `LocalToolSection` 分区呈现、每组带原版圆形主色图标与副标题，点击进入组内工具描述自定义页。
 */
export function LocalToolsCatalogPanel({ catalog }: LocalToolsCatalogPanelProps) {
  const client = useNodeStore((s) => s.client);
  const [selectedGroupId, setSelectedGroupId] = useState<string | null>(null);
  const [overrides, setOverrides] = useState<Record<string, string>>({});
  const [editingTool, setEditingTool] = useState<{ name: string; value: string } | null>(null);
  const [saving, setSaving] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const sections = useMemo(() => groupLocalToolCatalog(catalog), [catalog]);

  const activeGroup: GroupedToolSet | null = useMemo(() => {
    if (!selectedGroupId) return null;
    for (const sec of sections) {
      const hit = sec.groups.find((g) => g.meta.id === selectedGroupId);
      if (hit) return hit;
    }
    return null;
  }, [sections, selectedGroupId]);

  useEffect(() => {
    if (!client) return;
    client
      .getToolDescriptions()
      .then((map) => setOverrides(map))
      .catch(() => undefined);
  }, [client]);

  async function handleSaveDesc() {
    if (!client || !editingTool) return;
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      await client.setToolDescription(editingTool.name, editingTool.value.trim());
      const next = await client.getToolDescriptions();
      setOverrides(next);
      setEditingTool(null);
      setNotice(`已更新工具「${editingTool.name}」的描述`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  }

  if (sections.length === 0) {
    return (
      <EntityCard>
        <EmptyState className="py-10" />
      </EntityCard>
    );
  }

  if (activeGroup) {
    const GroupIcon = AppIcons[activeGroup.meta.icon];
    return (
      <div className="flex flex-col gap-3.5">
        <StatusBanner error={error} notice={notice} />
        <EntityCard className="flex flex-col gap-3.5">
          <div className="flex items-center justify-between gap-2 border-b border-[var(--mio-border)]/65 pb-3">
            <div className="flex min-w-0 items-center gap-2.5">
              <IconButton
                label="返回本地工具分组"
                size="sm"
                onClick={() => {
                  setSelectedGroupId(null);
                  setEditingTool(null);
                }}
              >
                <AppIcons.ChevronLeft className="h-4 w-4" />
              </IconButton>
              <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                <GroupIcon className="h-[18px] w-[18px]" />
              </span>
              <div className="min-w-0">
                <div className="truncate text-[14px] font-semibold text-[var(--mio-text)]">
                  {activeGroup.meta.name}（{activeGroup.tools.length}）
                </div>
                <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">
                  {activeGroup.meta.subtitle}
                </div>
              </div>
            </div>
          </div>

          <div className="flex flex-col gap-2.5">
            {activeGroup.tools.map((tool) => {
              const customDesc = overrides[tool.name];
              const shownDesc = customDesc !== undefined && customDesc.length > 0 ? customDesc : tool.description;
              const isEditing = editingTool?.name === tool.name;
              return (
                <div
                  key={tool.name}
                  className="flex flex-col gap-2 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/30 px-3.5 py-3"
                >
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex min-w-0 items-center gap-2">
                      <span className="truncate font-mono text-[12.5px] font-semibold text-[var(--mio-text)]">
                        {tool.name}
                      </span>
                      {customDesc && (
                        <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[10px] font-medium text-[var(--mio-accent-soft-fg)]">
                          已自定义
                        </span>
                      )}
                    </div>
                    {!isEditing && (
                      <IconButton
                        label="编辑工具描述"
                        size="sm"
                        onClick={() => setEditingTool({ name: tool.name, value: shownDesc })}
                      >
                        <AppIcons.Edit className="h-3.5 w-3.5" />
                      </IconButton>
                    )}
                  </div>

                  {isEditing ? (
                    <div className="flex flex-col gap-2">
                      <textarea
                        rows={3}
                        value={editingTool.value}
                        onChange={(e) => setEditingTool({ ...editingTool, value: e.target.value })}
                        placeholder="留空保存可恢复默认描述"
                        className={`${FIELD_CLS} resize-y`}
                      />
                      <div className="flex justify-end gap-2">
                        <button
                          type="button"
                          onClick={() => setEditingTool(null)}
                          className={GHOST_BTN_CLS}
                        >
                          取消
                        </button>
                        <button
                          type="button"
                          disabled={saving}
                          onClick={() => void handleSaveDesc()}
                          className={PRIMARY_BTN_CLS}
                        >
                          {saving ? "保存中…" : "保存描述"}
                        </button>
                      </div>
                    </div>
                  ) : (
                    <div className="text-[12px] leading-relaxed text-[var(--mio-text-muted)]">
                      {shownDesc || "无描述"}
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </EntityCard>
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} />
      {sections.map((sec) => (
        <EntityCard key={sec.id} className="flex flex-col gap-2">
          <div className="text-[12.5px] font-semibold text-[var(--mio-accent)]">{sec.title}</div>
          <div className="divide-y divide-[var(--mio-border)]/60">
            {sec.groups.map(({ meta, tools }) => {
              const GroupIcon = AppIcons[meta.icon];
              return (
                <button
                  key={meta.id}
                  type="button"
                  onClick={() => setSelectedGroupId(meta.id)}
                  className="mio-tactile flex w-full cursor-pointer items-center justify-between gap-3 py-2.5 text-left first:pt-1 last:pb-0.5"
                >
                  <div className="flex min-w-0 items-center gap-3">
                    <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                      <GroupIcon className="h-[18px] w-[18px]" />
                    </span>
                    <div className="min-w-0">
                      <div className="flex items-center gap-2">
                        <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                          {meta.name}
                        </span>
                        <span className="rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-[10px] text-[var(--mio-text-muted)]">
                          {tools.length} 项
                        </span>
                      </div>
                      <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">
                        {meta.subtitle}
                      </div>
                    </div>
                  </div>
                  <AppIcons.ChevronRight className="h-4 w-4 shrink-0 text-[var(--mio-text-muted)]" />
                </button>
              );
            })}
          </div>
        </EntityCard>
      ))}
    </div>
  );
}
