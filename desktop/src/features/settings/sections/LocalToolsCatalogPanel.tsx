import { useEffect, useMemo, useState } from "react";
import type { ToolCatalogItem, ToolSettings } from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
  showToast,
} from "@/designsystem";
import { groupLocalToolCatalog, type GroupedToolSet } from "@/shared/tools/localToolMeta";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface LocalToolsCatalogPanelProps {
  catalog: ToolCatalogItem[];
}

/**
 * 设置 → 本地工具目录（严格 1:1 对齐安卓 `LocalToolSection` 10 大分区 × 25 标准工具组）：
 * - 每组带全局默认常驻开关（写入 `/api/v1/config` 的 `localTools`，新会话默认继承）；
 * - 点击进入组详情页，可自定义每件工具给模型的描述；`Vercel AI Gateway` 与 `Hanime1` 内嵌专属密钥/Cookie 配置。
 */
export function LocalToolsCatalogPanel({ catalog }: LocalToolsCatalogPanelProps) {
  const client = useNodeStore((s) => s.client);
  const globalConfig = useChatStore((s) => s.globalConfig);
  const [selectedGroupId, setSelectedGroupId] = useState<string | null>(null);
  const [overrides, setOverrides] = useState<Record<string, string>>({});
  const [toolSettings, setToolSettings] = useState<ToolSettings | null>(null);
  const [vercelKeyDraft, setVercelKeyDraft] = useState("");
  const [hanimeCookieDraft, setHanimeCookieDraft] = useState("");
  const [editingTool, setEditingTool] = useState<{ name: string; value: string } | null>(null);
  const [saving, setSaving] = useState(false);
  const [savingSecret, setSavingSecret] = useState(false);
  const [testingVercel, setTestingVercel] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const defaultEnabledGroups = globalConfig?.localTools ?? [];

  const sections = useMemo(
    () => groupLocalToolCatalog(catalog, { includeAllCanonical: true }),
    [catalog],
  );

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
    let cancelled = false;
    Promise.all([client.getToolDescriptions(), client.getToolSettings()])
      .then(([map, settings]) => {
        if (cancelled) return;
        setOverrides(map);
        setToolSettings(settings);
        setVercelKeyDraft(settings.vercelGatewayApiKey ?? "");
        setHanimeCookieDraft(settings.hanimeCookie ?? "");
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [client]);

  async function handleToggleDefaultGroup(groupId: string, enabled: boolean) {
    if (!client) return;
    setError(null);
    const cur = useChatStore.getState().globalConfig ?? {};
    const prev = cur.localTools ?? [];
    const next = enabled
      ? Array.from(new Set([...prev, groupId]))
      : prev.filter((id) => id !== groupId);
    const optimistic = { ...cur, localTools: next };
    useChatStore.setState({ globalConfig: optimistic });
    try {
      const updated = await client.updateGlobalConfig(optimistic);
      useChatStore.setState({ globalConfig: updated });
    } catch (e) {
      useChatStore.setState({ globalConfig: cur });
      setError(e instanceof Error ? e.message : String(e));
    }
  }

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

  async function handleSaveGroupSecret(kind: "vercel" | "hanime") {
    if (!client) return;
    setSavingSecret(true);
    setError(null);
    setNotice(null);
    try {
      if (kind === "vercel") {
        await client.setVercelGatewayKey(vercelKeyDraft.trim());
        showToast(vercelKeyDraft.trim() ? "Gateway API Key 已保存" : "Gateway API Key 已清空", "success");
      } else {
        await client.setHanimeCookie(hanimeCookieDraft.trim());
        showToast(hanimeCookieDraft.trim() ? "Hanime1 Cookie 已保存" : "Hanime1 Cookie 已清空", "success");
      }
      const latest = await client.getToolSettings();
      setToolSettings(latest);
      setVercelKeyDraft(latest.vercelGatewayApiKey ?? "");
      setHanimeCookieDraft(latest.hanimeCookie ?? "");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSavingSecret(false);
    }
  }

  async function handleTestVercel(kind: "search" | "fetch") {
    if (!client || testingVercel) return;
    setTestingVercel(true);
    setError(null);
    setNotice(null);
    try {
      const res =
        kind === "search"
          ? await client.testVercelSearch("Model Context Protocol")
          : await client.testVercelFetch("https://example.com");
      if (res.ok) {
        setNotice(
          kind === "search"
            ? `Vercel 搜索测试成功（返回 ${res.sourceUrls.length} 个来源）`
            : `Vercel 抓取测试成功（${res.text.slice(0, 80)}…）`,
        );
      } else {
        setError(res.failure || "Vercel Gateway 连通测试失败");
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setTestingVercel(false);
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
    const groupEnabled = defaultEnabledGroups.includes(activeGroup.meta.id);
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
            <div className="flex shrink-0 items-center gap-2">
              <span className="text-[11.5px] text-[var(--mio-text-muted)]">新会话默认开启</span>
              <TactileSwitch
                checked={groupEnabled}
                onChange={(v) => void handleToggleDefaultGroup(activeGroup.meta.id, v)}
                label={`默认开启 ${activeGroup.meta.name}`}
              />
            </div>
          </div>

          {activeGroup.meta.id === "vercel_gateway" && (
            <div className="flex flex-col gap-2 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3.5">
              <FieldLabel label="Vercel Gateway API Key">
                <input
                  type="password"
                  value={vercelKeyDraft}
                  onChange={(e) => setVercelKeyDraft(e.target.value)}
                  placeholder="粘贴 Vercel AI Gateway API Key（留空保存即清空）"
                  className={FIELD_CLS}
                />
              </FieldLabel>
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="text-[11.5px] text-[var(--mio-text-muted)]">
                  {toolSettings?.vercelGatewayApiKey ? "已配置密钥" : "尚未配置密钥"}
                </span>
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    disabled={testingVercel || !toolSettings?.vercelGatewayApiKey}
                    onClick={() => void handleTestVercel("search")}
                    className={GHOST_BTN_CLS}
                  >
                    {testingVercel ? "测试中…" : "测搜索"}
                  </button>
                  <button
                    type="button"
                    disabled={testingVercel || !toolSettings?.vercelGatewayApiKey}
                    onClick={() => void handleTestVercel("fetch")}
                    className={GHOST_BTN_CLS}
                  >
                    测抓取
                  </button>
                  <button
                    type="button"
                    disabled={savingSecret}
                    onClick={() => void handleSaveGroupSecret("vercel")}
                    className={PRIMARY_BTN_CLS}
                  >
                    {savingSecret ? "保存中…" : "保存密钥"}
                  </button>
                </div>
              </div>
            </div>
          )}

          {activeGroup.meta.id === "hanime" && (
            <div className="flex flex-col gap-2 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3.5">
              <FieldLabel label="Hanime1 Cookie（可选，被 Cloudflare 拦截时填写）">
                <textarea
                  rows={2}
                  value={hanimeCookieDraft}
                  onChange={(e) => setHanimeCookieDraft(e.target.value)}
                  placeholder="粘贴浏览器完整 Cookie 串（含 cf_clearance），留空保存即清除"
                  className={`${FIELD_CLS} resize-y font-mono text-[11.5px]`}
                />
              </FieldLabel>
              <div className="flex items-center justify-between gap-2">
                <span className="text-[11.5px] text-[var(--mio-text-muted)]">
                  {toolSettings?.hanimeCookie ? "已配置 Cookie" : "未配置 Cookie"}
                </span>
                <button
                  type="button"
                  disabled={savingSecret}
                  onClick={() => void handleSaveGroupSecret("hanime")}
                  className={PRIMARY_BTN_CLS}
                >
                  {savingSecret ? "保存中…" : "保存 Cookie"}
                </button>
              </div>
            </div>
          )}

          {activeGroup.tools.length === 0 ? (
            <EmptyState label="当前节点未注册此组工具（例如未检测到本机浏览器或尚未配置搜索服务）" className="py-8" />
          ) : (
            <div className="flex flex-col gap-2.5">
              {activeGroup.tools.map((tool) => {
                const customDesc = overrides[tool.name];
                const shownDesc =
                  customDesc !== undefined && customDesc.length > 0 ? customDesc : tool.description;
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
          )}
        </EntityCard>
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />
      <div className="flex items-center justify-between px-1 text-[12px] text-[var(--mio-text-muted)]">
        <span>开关控制新会话默认常驻的工具组；点击行可查看工具明细与编辑描述</span>
        <span className="shrink-0 font-medium text-[var(--mio-accent)]">
          默认开启 {defaultEnabledGroups.length} 组
        </span>
      </div>
      {sections.map((sec) => (
        <CardGroup key={sec.id} title={sec.title} padding="list" divided>
          {sec.groups.map(({ meta, tools }) => {
            const GroupIcon = AppIcons[meta.icon];
            const checked = defaultEnabledGroups.includes(meta.id);
            return (
              <ListRow
                key={meta.id}
                appearance="grouped"
                stopTrailingPropagation
                onClick={() => setSelectedGroupId(meta.id)}
                leading={
                  <span className="flex h-8 w-8 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                    <GroupIcon className="h-[18px] w-[18px]" />
                  </span>
                }
                title={meta.name}
                badge={
                  <span className="rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-[10px] text-[var(--mio-text-muted)]">
                    {tools.length > 0 ? `${tools.length} 项` : "未就绪"}
                  </span>
                }
                subtitle={meta.subtitle}
                trailing={
                  <div className="flex items-center gap-2">
                    <TactileSwitch
                      checked={checked}
                      onChange={(v) => void handleToggleDefaultGroup(meta.id, v)}
                      label={meta.name}
                    />
                    <AppIcons.ChevronRight className="h-4 w-4 text-[var(--mio-text-muted)]" />
                  </div>
                }
              />
            );
          })}
        </CardGroup>
      ))}
    </div>
  );
}
